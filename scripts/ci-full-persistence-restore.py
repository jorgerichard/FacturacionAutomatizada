#!/usr/bin/env python3
"""Cold recovery rehearsal: MySQL, H2 mail history, RabbitMQ and Kafka, synthetic only."""
import hashlib
import json
import os
from pathlib import Path
from decimal import Decimal
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo
import re
import subprocess as sp
import sys
import tempfile
import time

CANDIDATE = "4c41a758b70bac1c0b86211997c5b218cd9800d6"
SCHEMAS = ("businessflow", "auth_db", "customer_db", "billing_db", "receipt_db")
HOSTED_REPO = "jorgerichard/FacturacionAutomatizada"
BRANCH = "refs/heads/feature/payment-receipt-flow"
SKU = "BF-QA_FULL_RESTORE-EXACT"
BASE_API = "http://127.0.0.1:8090/api"
ROOT_PASSWORD = os.environ["MYSQL_ROOT_PASSWORD"]
RUN = os.environ["GITHUB_RUN_ID"]
ATTEMPT = os.environ["GITHUB_RUN_ATTEMPT"]

def require(condition, message):
    if not condition:
        raise RuntimeError(message)

require(os.environ["GITHUB_ACTIONS"] == "true" and os.environ["GITHUB_REPOSITORY"] == HOSTED_REPO
        and os.environ["GITHUB_REF"] == BRANCH and os.environ["RUNNER_ENVIRONMENT"] == "github-hosted",
        "Refusing outside the dedicated GitHub-hosted QA branch")
require(RUN.isdecimal() and ATTEMPT.isdecimal(), "Invalid CI run ID")
require(ROOT_PASSWORD.startswith("qafullrestore-only-") and
        os.environ["BUSINESSFLOW_SEED_ADMIN_USERNAME"].endswith("@example.test"),
        "Expected synthetic-only connection settings")

def execute(cmd, **kwargs):
    return sp.run(cmd, check=True, **kwargs)

def capture(cmd, **kwargs):
    return execute(cmd, stdout=sp.PIPE, stderr=sp.PIPE, text=True, **kwargs).stdout.strip()

require("DOCKER_HOST" not in os.environ and "DOCKER_CONTEXT" not in os.environ
        and capture(["docker", "context", "show"]) == "default", "Refusing non-default Docker context")

def wait_for(label, action, seconds=180):
    end = time.monotonic() + seconds
    last = "pending"
    while time.monotonic() < end:
        try:
            result = action()
            if result:
                return result
        except (sp.SubprocessError, OSError, ValueError, RuntimeError, KeyError) as exc:
            last = type(exc).__name__
        time.sleep(2)
    raise RuntimeError(f"{label}: {last}")

class Lab:
    def __init__(self, root, cid, phase, temp):
        self.name = f"bfqafullrestore-{RUN}-{ATTEMPT}-{phase}"
        self.phase = phase
        self.env = dict(os.environ, COMPOSE_PROJECT_NAME=self.name)
        compose = ["docker", "compose", "--env-file", "/dev/null", "--project-name", self.name]
        require(capture(["git", "-C", root, "rev-parse", "HEAD"]) == cid, "Checkout does not match pin")
        source = json.loads(capture(compose + ["-f", str(Path(root) / "docker-compose.yml"),
                                               "-f", str(Path(root) / "docker-compose.kafka.yml"),
                                               "config", "--format", "json"], env=self.env))
        safely_allowed = {"mysql", "mysql-init", "rabbitmq", "redis", "eureka-server",
                          "auth-service", "customer-service", "billing-service",
                          "receipt-service", "gateway-service", "backend", "bff-service", "kafka", "kafka-init"}
        full = source["services"]
        keep = set()
        def include(name):
            require(name in safely_allowed, f"Unexpected runtime service: {name}")
            if name in keep:
                return
            keep.add(name)
            for child in full[name].get("depends_on", {}):
                include(child)
        include("bff-service")
        require(keep == safely_allowed, "Expected the complete core service dependency graph")
        services = {k: dict(full[k]) for k in keep}
        services["auth-service"].setdefault("depends_on", {})["mysql-init"] = {
            "condition": "service_completed_successfully"}
        allowed_volumes = {"mysql_data", "rabbitmq_data", "document_mail_history", "kafka_lab_data"}
        volumes = set()
        for name, service in services.items():
            for key in ("container_name", "ports"):
                service.pop(key, None)
            require(not any(service.get(k) for k in ("network_mode", "privileged", "devices",
                        "extra_hosts", "cap_add", "links", "volumes_from", "secrets", "configs",
                        "external_links", "env_file")), f"Unsafe compose service option: {name}")
            service["networks"] = {"default": None}
            service.pop("restart", None)
            for entry in service.get("volumes", []):
                require(entry.get("type") == "volume" and entry.get("source") in allowed_volumes,
                        "Only new QA named volumes are allowed; no bind or external mounts")
                volumes.add(entry["source"])
            if "build" in service:
                require(Path(service["build"]["context"]).is_relative_to(Path(root).resolve()),
                        "Build context cannot leave pinned checkout")
                service["image"] = f"businessflow-qafullrestore:{RUN}-{ATTEMPT}-{cid[:8]}-{name}"
            for env_key in tuple(service.get("environment", {})):
                if env_key.startswith(("SMTP_", "BUSINESSFLOW_DOCUMENT_MAIL_", "RESEND_")):
                    service["environment"].pop(env_key)
        require(services["backend"]["environment"]["BUSINESSFLOW_KAFKA_SALES_ENABLED"] == "true", "Kafka lab must be active")
        services["rabbitmq"]["hostname"] = "rabbitmq"
        services["rabbitmq"]["environment"]["RABBITMQ_NODENAME"] = "rabbit@rabbitmq"
        services["bff-service"]["environment"].update({
            "BUSINESSFLOW_DOCUMENT_MAIL_ENABLED": "true",
            "BUSINESSFLOW_DOCUMENT_MAIL_HISTORY_URL": "jdbc:h2:file:/var/lib/businessflow/document-mail-history",
            "BUSINESSFLOW_DOCUMENT_MAIL_HOST": "127.0.0.1",
            "BUSINESSFLOW_DOCUMENT_MAIL_PORT": "1025",
            "BUSINESSFLOW_DOCUMENT_MAIL_FROM": "restore-fixture@example.test",
            "BUSINESSFLOW_DOCUMENT_MAIL_USERNAME": "",
            "BUSINESSFLOW_DOCUMENT_MAIL_PASSWORD": "",
            "BUSINESSFLOW_DOCUMENT_MAIL_REQUIRE_STARTTLS": "false",
            "BUSINESSFLOW_DOCUMENT_MAIL_REQUIRED_TEST_RECIPIENT": MAILBOX,
        })
        services["mailpit"] = {"image": "axllent/mailpit:v1.35.1",
                               "network_mode":"service:bff-service", "environment":{"MP_MAX_MESSAGES":"10"},
                               "depends_on":{"bff-service":{"condition":"service_started"}}}
        require(volumes == allowed_volumes, "Expected exactly four persistent named volumes")
        services["receipt-service"]["environment"]["RECEIPT_MAIL_LEGACY_AUTO_ENABLED"] = "false"
        self.spec = Path(temp) / (self.name + ".json")
        self.spec.write_text(json.dumps({"name": self.name, "services": services,
            "volumes": {v: {} for v in volumes}, "networks": {"default": {"internal": True}}}))
        self.compose = compose + ["-f", str(self.spec)]
        self.token = None
        # Labels are also checked before DB writes and cleanup. An existing or externally
        # owned matching name is a hard stop rather than something the test may delete.
        for typ in ("container", "volume", "network"):
            args = ["ps", "-aq"] if typ == "container" else [typ, "ls", "-q"]
            require(not capture(["docker", *args, "--filter", f"label=com.docker.compose.project={self.name}"]),
                    "QA project labels already exist; refusing to reuse")
        self.created = False

    def run(self, *args, **kwargs):
        return execute(self.compose + list(args), env=self.env, **kwargs)

    def read(self, *args, **kwargs):
        return capture(self.compose + list(args), env=self.env, **kwargs)

    def verify_db(self):
        container = self.read("ps", "-q", "mysql")
        require(re.fullmatch("[0-9a-f]{12,64}", container) is not None, "QA MySQL not identified")
        labels = json.loads(capture(["docker", "inspect", "-f", "{{json .Config.Labels}}", container]))
        require(labels.get("com.docker.compose.project") == self.name and
                labels.get("com.docker.compose.service") == "mysql", "QA database label mismatch")
        net = json.loads(capture(["docker", "network", "inspect", self.name + "_default"]))[0]
        require(net.get("Internal") is True and
                net.get("Labels", {}).get("com.docker.compose.project") == self.name,
                "QA Docker network is not internal or belongs to a different project")
        mounts = json.loads(capture(["docker", "inspect", "-f", "{{json .Mounts}}", container]))
        require(any(m.get("Type") == "volume" and m.get("Name") == self.name + "_mysql_data"
                    and m.get("Destination") == "/var/lib/mysql" for m in mounts),
                "QA MySQL volume mismatch")
        require(not capture(["docker", "port", container]), "QA MySQL publishes a network port")

    def sql_prefix(self, program="mysql"):
        return ["exec", "-T", "-e", "MYSQL_PWD=" + ROOT_PASSWORD, "mysql",
                program, "--default-character-set=utf8mb4", "-h", "127.0.0.1", "-uroot"]

    def sql(self, statement):
        return self.read(*self.sql_prefix(), "-sN", "-e", statement)

    def mysql(self):
        self.created = True
        self.run("up", "-d", "--no-build", "mysql")
        wait_for(f"{self.phase} MySQL", lambda: self.sql("SELECT 1") == "1")
        self.verify_db()

    def restore(self, snap, digest):
        self.verify_db()
        require(hashlib.file_digest(snap, "sha256").hexdigest() == digest, "Snapshot checksum mismatch")
        snap.seek(0)
        self.run(*self.sql_prefix(), stdin=snap)
        snap.seek(0)

    def start(self, build):
        if build:
            self.run("--parallel", "2", "build")
        self.run("up", "-d", "--no-build", "bff-service", "mailpit")
        self.token = wait_for(f"{self.phase} BFF login", lambda: self.api("/auth/login", "POST", {
            "username": os.environ["BUSINESSFLOW_SEED_ADMIN_USERNAME"],
            "password": os.environ["BUSINESSFLOW_SEED_ADMIN_PASSWORD"],
        })["token"])
        for path in ("/sales-orders", "/inventory", "/invoices", "/receipts", "/customers", "/products", "/quotations"):
            wait_for(f"{self.phase} route {path}", lambda: isinstance(self.api(path), list))
        require(self.api("/document-emails/availability").get("enabled") is True, "Isolated Mailpit not enabled")
        require(not capture(["docker", "port", self.read("ps", "-q", "bff-service")]), "QA BFF publishes a port")

    def api(self, path, method="GET", body=None, allowed=(200, 201)):
        args = ["exec", "-T", "bff-service", "curl", "-sS", "--max-time", "12",
                "-w", "\n%{http_code}", "-X", method, BASE_API + path]
        if self.token:
            args += ["-H", "Authorization: Bearer " + self.token]
        if body is not None:
            args += ["-H", "Content-Type: application/json", "--data-binary", "@-"]
        result = self.read(*args, input=json.dumps(body) if body is not None else None)
        payload, code = result.rsplit("\n", 1)
        require(int(code) in allowed, f"Unexpected API status {method} {path}: {code}")
        return json.loads(payload, parse_float=Decimal) if payload else None

    def version(self):
        return int(self.sql("SELECT MAX(CAST(version AS UNSIGNED)) FROM businessflow.flyway_schema_history WHERE success=1"))

    def stock(self):
        rows = [x for x in self.api("/inventory") if x["sku"] == SKU]
        require(len(rows) == 1, "Expected one exact synthetic stock row")
        return rows[0]["stock"]

    def sale(self, id):
        matches = [x for x in self.api("/sales-orders") if int(x["id"]) == id]
        require(len(matches) == 1, "Expected one order by ID")
        return matches[0]

    def close(self):
        if self.created:
            # Compose was sanitized and uniquely labelled; re-check ownership before removal.
            # If startup failed before the network existed, the inspect failure stops cleanup
            # and the hosted runner discards it rather than risking privileged Docker access.
            name = self.name + "_default"
            match = capture(["docker", "network", "ls", "-q", "--filter", f"name=^{name}$"])
            if match:
                net = json.loads(capture(["docker", "network", "inspect", name]))[0]
                require(net.get("Labels", {}).get("com.docker.compose.project") == self.name
                        and net.get("Internal") is True, "Refusing cleanup for network not owned by QA")
                self.run("down", "-v")

def close_upon_failure(lab):
    if sys.exc_info()[0] is not None and lab.created:
        sp.run(lab.compose + ["ps", "-a"], env=lab.env, check=False)
        sp.run(lab.compose + ["logs", "--tail=25", "bff-service", "rabbitmq", "kafka", "receipt-service"], env=lab.env, check=False)
    try:
        lab.close()
    except (sp.SubprocessError, RuntimeError):
        print(f"QA_FULL_RESTORE cleanup deferred to isolated hosted runner for {lab.phase}", flush=True)


MONEY_COLUMNS = {
    ("businessflow","product_entity","price"),
    ("businessflow","inventory_item_entity","price"),
    ("businessflow","quotation_entity","total"),
    ("billing_db","billing_invoices","total"),
    ("billing_db","billing_payment_receipt_outbox","total"),
    ("receipt_db","receipt_entity","amount"),
}
OLD = (14, 1, 2, 6, 1)
NEW = (15, 1, 2, 7, 2)
MAX = "999999999999999.9999"
WRITERS = ("bff-service", "gateway-service", "backend", "auth-service", "customer-service",
           "billing-service", "receipt-service")

def ident(value):
    require(re.fullmatch(r"[a-zA-Z0-9_]+", value) is not None, "Unexpected SQL identifier")
    return "`" + value + "`"

def versions(lab):
    return tuple(int(lab.sql(f"SELECT MAX(CAST(version AS UNSIGNED)) FROM {ident(schema)}.flyway_schema_history WHERE success=1"))
                 for schema in SCHEMAS)

def money_types(lab, expected):
    for schema, table, column in sorted(MONEY_COLUMNS):
        q = ("SELECT DATA_TYPE,NUMERIC_PRECISION,IFNULL(NUMERIC_SCALE,-1) FROM information_schema.columns "
             f"WHERE table_schema='{schema}' AND table_name='{table}' AND column_name='{column}'")
        parts = lab.sql(q).split("\t")
        require(parts[0] == expected, f"Unexpected type: {schema}.{table}.{column}")
        if expected == "decimal":
            require(parts[1:] == ["19","4"], "Wrong decimal precision/scale")
    return len(MONEY_COLUMNS)

def fingerprint(lab):
    """Every application table (excluding Flyway ledger) in all five schemas.
    Normalize only the six known migrated money columns, never infer identity or dates.
    Store hashes/counts, not rows or authentication data, in memory.
    """
    result = {}
    for schema in SCHEMAS:
        tables = lab.sql(f"SELECT table_name FROM information_schema.tables WHERE table_schema='{schema}' "
                         "AND table_type='BASE TABLE' AND table_name<>'flyway_schema_history' ORDER BY table_name").splitlines()
        require(tables, "Missing application schema")
        for table in tables:
            names = lab.sql(f"SELECT column_name FROM information_schema.columns WHERE table_schema='{schema}' "
                            f"AND table_name='{table}' ORDER BY ordinal_position").splitlines()
            require(names, "Missing columns")
            columns = [f"CAST({ident(col)} AS DECIMAL(19,4))"
                       if (schema,table,col) in MONEY_COLUMNS else ident(col) for col in names]
            fq = ident(schema) + "." + ident(table)
            count = int(lab.sql("SELECT COUNT(*) FROM " + fq))
            encoded = [f"IFNULL(HEX(CAST({column} AS BINARY)),\'NULL\')" for column in columns]
            data = lab.sql("SELECT " + ",".join(encoded) + " FROM " + fq)
            # Hex-encode every value (including accents, binary, whitespace); distinguish NULL from empty.
            # Sort rows to avoid dependence on query order.
            digest = hashlib.sha256("\n".join(sorted(data.splitlines())).encode()).hexdigest()
            result[f"{schema}.{table}"] = (tuple(names),count,digest)
    return result

def equal_fingerprint(actual, expected, label):
    require(actual.keys() == expected.keys(), f"{label}: table set differs")
    different = [name for name in expected if actual[name] != expected[name]]
    require(not different, f"{label}: different table fingerprints: {','.join(different)}")

def snapshot(lab, file):
    # The only active database is the verified, disposable QA project; stop every writer.
    lab.run("stop", *WRITERS)
    lab.verify_db()
    running = set(lab.read("ps","--services","--filter","status=running").splitlines())
    require(not running.intersection(WRITERS), "An application writer is still running")
    before = fingerprint(lab)
    lab.run(*lab.sql_prefix("mysqldump"), "--single-transaction","--no-tablespaces",
            "--set-gtid-purged=OFF","--databases",*SCHEMAS,stdout=file)
    require(file.tell() > 0, "Snapshot was empty")
    file.seek(0)
    checksum = hashlib.file_digest(file,"sha256").hexdigest()
    file.seek(0)
    equal_fingerprint(fingerprint(lab), before, "Snapshot source")
    return checksum,before

def find(lab, route, identifier):
    rows = [x for x in lab.api(route) if str(x["id"]) == str(identifier)]
    require(len(rows)==1, f"Expected one record in {route}")
    return rows[0]

def money(value):
    return Decimal(str(value))

def receipt_for(lab, invoice_id):
    matches = [x for x in lab.api("/receipts") if str(x["invoiceId"]) == str(invoice_id)]
    require(len(matches)<=1, "Duplicate receipt")
    return matches[0] if matches else None

def settled(lab, invoice_id):
    row = wait_for("Automatic receipt",lambda: receipt_for(lab,invoice_id),120)
    wait_for("Durable payment publication",lambda: lab.sql(
        f"SELECT COUNT(*) FROM billing_db.billing_payment_receipt_outbox WHERE invoice_id={int(invoice_id)} AND published_at IS NOT NULL")=="1")
    return row


MAILBOX = "restore-fixture@example.test"
ARCHIVE_IMAGE = "alpine:3.22"
VOLUMES = ("document_mail_history","rabbitmq_data","kafka_lab_data")
TOPICS = {"businessflow.ventas.v1":3,"businessflow.facturas.v1":3,
          "businessflow.boletas.v1":3,"businessflow.anulaciones.v1":1}
TOPIC = "businessflow.ventas.v1"
QUEUE = "receipt.invoice.paid.queue"

def check_volume(lab,key):
    require(key in VOLUMES,"Refusing unknown volume")
    name=lab.name+"_"+key
    v=json.loads(capture(["docker","volume","inspect",name]))[0]
    labels=v.get("Labels") or {}
    require(v["Name"]==name and v["Driver"]=="local" and labels.get("com.docker.compose.project")==lab.name
            and labels.get("com.docker.compose.volume")==key and not v.get("Options"),
            "Volume ownership or driver mismatch")
    require(not capture(["docker","ps","-q","--filter","volume="+name]),"Volume still mounted by running container")
    return name

def cold_backup(lab,key,file):
    name=check_volume(lab,key)
    execute(["docker","run","--rm","--network","none","--mount",
             f"type=volume,src={name},dst=/data,readonly,volume-nocopy",ARCHIVE_IMAGE,
             "tar","-C","/data","-czf","-","."],stdout=file)
    require(file.tell()>0,"Empty archive")
    file.seek(0); sha=hashlib.file_digest(file,"sha256").hexdigest(); file.seek(0)
    return sha

def cold_restore(lab,key,file,sha):
    name=lab.name+"_"+key
    require(not capture(["docker","volume","ls","-q","--filter",f"name=^{name}$"]),"Restore target already exists")
    execute(["docker","volume","create","--label",f"com.docker.compose.project={lab.name}",
             "--label",f"com.docker.compose.volume={key}",name],stdout=sp.DEVNULL)
    require(check_volume(lab,key)==name,"Target ownership mismatch")
    require(hashlib.file_digest(file,"sha256").hexdigest()==sha,"Archive checksum mismatch")
    file.seek(0)
    execute(["docker","run","--rm","-i","--network","none","--mount",
             f"type=volume,src={name},dst=/data,volume-nocopy",ARCHIVE_IMAGE,
             "sh","-ec",'test -z "$(ls -A /data)" && tar -C /data -xzpf -'],stdin=file)
    file.seek(0)

def kafka(lab,tool,*args):
    return lab.read("exec","-T","kafka",f"/opt/kafka/bin/{tool}.sh","--bootstrap-server","kafka:9092",*args)

def kafka_state(lab):
    names=set(kafka(lab,"kafka-topics","--list").splitlines())
    require(set(TOPICS).issubset(names),"Missing Kafka business topics")
    result={}
    for topic,partitions in TOPICS.items():
        d=kafka(lab,"kafka-topics","--describe","--topic",topic)
        require(re.search(r"PartitionCount:\s*"+str(partitions)+r"\b",d) is not None,"Wrong topic partition count")
        require(re.search(r"ReplicationFactor:\s*1\b",d) is not None,"Wrong lab replication factor")
        offsets={}
        for row in kafka(lab,"kafka-get-offsets","--topic",topic,"--time","-1").splitlines():
            name,pid,end=row.split(":")
            require(name==topic,"Unexpected offset topic")
            offsets[int(pid)]=int(end)
        require(set(offsets)==set(range(partitions)),"Missing partition offsets")
        result[topic]=offsets
    return result

def sales_records(lab,state):
    records=[]
    for partition,end in state[TOPIC].items():
        for offset in range(end):
            value=kafka(lab,"kafka-console-consumer","--topic",TOPIC,"--partition",str(partition),
                        "--offset",str(offset),"--max-messages","1","--timeout-ms","10000",
                        "--property","print.key=true","--property","key.separator=|")
            key,payload=value.split("|",1)
            event=json.loads(payload)
            require(key==str(event["ventaId"]) and event["eventType"]=="VentaConfirmada","Invalid Kafka record")
            records.append((partition,offset,key,event))
    return records

def queue_state(lab):
    rows=lab.read("exec","-T","rabbitmq","rabbitmqctl","-q","list_queues","name","durable",
                  "messages_ready","messages_unacknowledged").splitlines()
    target=[row.split() for row in rows if row.split() and row.split()[0]==QUEUE]
    require(len(target)==1 and target[0][1]=="true","Durable payment queue missing")
    return (int(target[0][2]),int(target[0][3]))

def inbox(lab):
    payload=lab.read("exec","-T","bff-service","curl","-fsS","--max-time","10","http://127.0.0.1:8025/api/v1/messages")
    return json.loads(payload).get("messages") or []

def send_to_sink(lab,kind,identifier):
    path=f"/document-emails/{kind}/{identifier}"
    preview=lab.api(path+"/preview","POST")
    require(preview["recipient"]==MAILBOX,"Recipient not the isolated fixture")
    result=lab.api("/document-emails/send","POST",{"previewId":preview["previewId"]},allowed=(202,))
    require(result["status"]=="SMTP_ACCEPTED","Mailpit did not accept the message")
    history=lab.api(path+"/history")
    require(len(history)==1 and history[0]["state"]=="SMTP_ACCEPTED","History not persisted")
    return history

def send_without_smtp(lab,kind,identifier,prior_history):
    path=f"/document-emails/{kind}/{identifier}"
    preview=lab.api(path+"/preview","POST")
    require(preview["recipient"]==MAILBOX,"Recipient not the isolated fixture")
    body={"previewId":preview["previewId"]}
    error=lab.api("/document-emails/send","POST",body,allowed=(502,))
    require(error.get("message")=="SMTP no confirmó el envío","Unexpected SMTP failure response")
    history=lab.api(path+"/history")
    require(len(history)==2 and history[0]["state"]=="SMTP_UNCONFIRMED"
            and history[0]["startedAt"] and history[0]["finishedAt"]
            and history[1:]==prior_history,"SMTP uncertainty or prior history not persisted")
    lab.api("/document-emails/send","POST",body,allowed=(409,))
    require(lab.api(path+"/history")==history,"Duplicate confirmation created another attempt")
    return history,preview["previewId"]

def main():
    require(len(sys.argv)==2,"Supply the pinned candidate checkout")
    root=str(Path(sys.argv[1]).resolve())
    execute(["docker","pull",ARCHIVE_IMAGE],stdout=sp.DEVNULL)
    with tempfile.TemporaryDirectory(prefix="qafullrestore-",dir=os.environ["RUNNER_TEMP"]) as td:
        import contextlib
        with contextlib.ExitStack() as stack:
            files={k:stack.enter_context(tempfile.TemporaryFile(mode="w+b",dir=os.environ["RUNNER_TEMP"]))
                   for k in ("mysql",*VOLUMES)}
            source=Lab(root,CANDIDATE,"source",td)
            try:
                source.mysql(); source.start(build=True)
                require(versions(source)==NEW and money_types(source,"decimal")==6,"Wrong candidate schema")
                wait_for("Empty isolated Mailpit",lambda: inbox(source)==[])
                source.sql(f"INSERT INTO businessflow.product_entity(name,sku,price) VALUES ('QA recuperación','{SKU}',24.5678);"
                           f"INSERT INTO businessflow.inventory_item_entity(name,sku,stock,price) VALUES ('QA recuperación','{SKU}',10,24.5678);")
                pid=int(source.sql(f"SELECT id FROM businessflow.product_entity WHERE sku='{SKU}'"))
                cid=int(source.api("/customers","POST",{"name":"Cliente QA recuperación","rut":"1-9","email":MAILBOX})["id"])
                sales=[]
                for quantity in (2,3):
                    sale=source.api("/sales-orders","POST",{"customerId":cid,"productId":pid,"quantity":quantity,"status":"Borrador"})
                    sid=int(sale["id"]); source.api(f"/sales-orders/{sid}/confirm","POST")
                    sales.append(sid)
                require(source.stock()==5,"Stock inaccurate")
                wait_for("Kafka outbox fully published",lambda: source.sql(
                    "SELECT COUNT(*) FROM businessflow.sales_confirmed_outbox WHERE sent_at IS NOT NULL")=="2")
                state=kafka_state(source)
                require(sum(state[TOPIC].values())==2 and all(sum(state[t].values())==0 for t in TOPICS if t!=TOPIC),"Expected two sale records only")
                records=sales_records(source,state)
                require({int(r[2]) for r in records}==set(sales),"Kafka sale keys mismatch")
                event_ids=set(source.sql("SELECT event_id FROM businessflow.sales_confirmed_outbox ORDER BY event_id").splitlines())
                require({r[3]["eventId"] for r in records}==event_ids,"Kafka/outbox mismatch")
                first=source.api(f"/invoices/from-sale/{sales[0]}","POST",{"customerId":cid})
                iid=int(first["id"])
                source.api(f"/invoices/{iid}/payment-status","PUT",{"paymentStatus":"Pagada"})
                receipt=settled(source,iid)
                require(money(receipt["amount"])==Decimal("49.1356"),"Receipt inaccurate")
                rid=str(receipt["id"])
                histories={"invoice":send_to_sink(source,"factura",iid),"receipt":send_to_sink(source,"boleta",rid)}
                wait_for("Two messages in isolated Mailpit",lambda: len(inbox(source))==2)
                source.run("stop","mailpit")
                require("mailpit" not in source.read("ps","--services","--filter","status=running").splitlines(),
                        "SMTP fixture still running")
                histories["invoice"],failed_invoice_preview=send_without_smtp(source,"factura",iid,histories["invoice"])
                histories["receipt"],failed_receipt_preview=send_without_smtp(source,"boleta",rid,histories["receipt"])
                failed_previews=(failed_invoice_preview,failed_receipt_preview)
                print("QA_FULL_RESTORE SMTP_UNCONFIRMED_SOURCE PASS invoice_and_receipt_502=true attempts=2 prior_accepted_preserved=true replay_409=true",flush=True)
                preview=source.api(f"/document-emails/factura/{iid}/preview","POST")
                require(preview["recipient"]==MAILBOX,"Unexpected preview recipient")
                old_preview=preview["previewId"]
                print("QA_FULL_RESTORE MAIL_HISTORY_SOURCE PASS two_manual_messages_to_mailpit=2 history_records=4 unused_preview=true",flush=True)
                source.run("stop","receipt-service")
                second=source.api(f"/invoices/from-sale/{sales[1]}","POST",{"customerId":cid})
                second_id=int(second["id"])
                source.api(f"/invoices/{second_id}/payment-status","PUT",{"paymentStatus":"Pagada"})
                wait_for("Durable payment published",lambda: source.sql(
                    f"SELECT COUNT(*) FROM billing_db.billing_payment_receipt_outbox WHERE invoice_id={second_id} AND published_at IS NOT NULL")=="1")
                wait_for("Exactly one queued, unconsumed payment",lambda: queue_state(source)==(1,0))
                require(source.sql(f"SELECT COUNT(*) FROM receipt_db.receipt_entity WHERE invoice_id='{second_id}'")=="0","Payment consumed before snapshot")
                sql_sha,db_fingerprint=snapshot(source,files["mysql"])
                source.run("stop","rabbitmq","kafka","mailpit")
                require(not set(source.read("ps","--services","--filter","status=running").splitlines()).intersection(
                    set(WRITERS)|{"rabbitmq","kafka","mailpit"}),"Cold snapshot writers still running")
                checksums={key:cold_backup(source,key,files[key]) for key in VOLUMES}
                print(f"QA_FULL_RESTORE COLD_BACKUP PASS schemas=5 tables={len(db_fingerprint)} volumes=3 rabbit_pending=1 kafka_records=2 checksums=4",flush=True)
            finally:
                close_upon_failure(source)
            restored=Lab(root,CANDIDATE,"restored",td)
            try:
                for key in VOLUMES:
                    cold_restore(restored,key,files[key],checksums[key])
                restored.mysql(); restored.restore(files["mysql"],sql_sha)
                equal_fingerprint(fingerprint(restored),db_fingerprint,"MySQL cold restore")
                require(versions(restored)==NEW and money_types(restored,"decimal")==6,"Wrong restored schema")
                restored.run("up","-d","--no-build","rabbitmq","kafka")
                wait_for("Recovered Rabbit durable queue",lambda: queue_state(restored)==(1,0),180)
                wait_for("Recovered Kafka metadata",lambda: kafka_state(restored)==state,180)
                require(sales_records(restored,state)==records,"Kafka records or keys changed on cold restore")
                require(restored.sql(f"SELECT COUNT(*) FROM receipt_db.receipt_entity WHERE invoice_id='{second_id}'")=="0","Restored pending payment already consumed")
                print("QA_FULL_RESTORE BROKERS_RESTORED PASS durable_queue=1 kafka_topics=4 partitions=3/3/3/1 offsets_and_records_identical=true",flush=True)
                restored.start(build=False)
                require(restored.stock()==5,"Restoration changed inventory")
                first_receipt=receipt_for(restored,iid)
                require(first_receipt and str(first_receipt["id"])==rid,"First receipt identity changed")
                recovered=settled(restored,second_id)
                require(money(recovered["amount"])==Decimal("73.7034"),"Recovered pending receipt amount inaccurate")
                wait_for("Durable queue drained",lambda: queue_state(restored)==(0,0))
                for _ in range(2):
                    restored.api(f"/invoices/{second_id}/payment-status","PUT",{"paymentStatus":"Pagada"})
                    restored.api(f"/sales-orders/{sales[1]}/confirm","POST")
                time.sleep(4)
                require(restored.stock()==5 and str(receipt_for(restored,second_id)["id"])==str(recovered["id"]) and queue_state(restored)==(0,0),"Duplicate business effect")
                require(len(restored.api("/receipts"))==2,"Wrong total receipt count")
                require(kafka_state(restored)==state and sales_records(restored,state)==records,"Kafka duplicate sale after restart")
                require(restored.api(f"/document-emails/factura/{iid}/history")==histories["invoice"],"Invoice H2 mail history changed")
                require(restored.api(f"/document-emails/boleta/{rid}/history")==histories["receipt"],"Receipt H2 mail history changed")
                for preview_id in (old_preview,*failed_previews):
                    restored.api("/document-emails/send","POST",{"previewId":preview_id},allowed=(409,))
                wait_for("No automatic emails after restore",lambda: inbox(restored)==[])
                time.sleep(5)
                require(inbox(restored)==[]
                        and restored.api(f"/document-emails/factura/{iid}/history")==histories["invoice"]
                        and restored.api(f"/document-emails/boleta/{rid}/history")==histories["receipt"],
                        "Restore sent or changed mail")
                print("QA_FULL_RESTORE H2_HISTORY PASS four_exact_records_restored=true old_preview_rejected=true zero_new_mail=true",flush=True)
                print("QA_FULL_RESTORE SMTP_UNCONFIRMED_RESTORED PASS two_uncertain_attempts_preserved=true failed_previews_rejected=true zero_automatic_retry=true",flush=True)
                print("QA_FULL_RESTORE END_TO_END PASS MySQL_exact=true rabbit_pending_recovered_once=true kafka_no_duplicate=true stock=5 receipt_count=2",flush=True)
            finally:
                close_upon_failure(restored)

if __name__=="__main__":
    main()
