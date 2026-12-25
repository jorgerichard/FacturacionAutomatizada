#!/usr/bin/env python3
"""QA decimal recovery: baseline -> fresh candidate restore -> fresh baseline rollback, synthetic only."""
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

BASELINE = "1d1f72ea86f133f2380f466ac694696a9516f747"
CANDIDATE = "a708ec7bea35855bfe6913c1b779f8a2b6077c2a"
SCHEMAS = ("businessflow", "auth_db", "customer_db", "billing_db", "receipt_db")
HOSTED_REPO = "jorgerichard/FacturacionAutomatizada"
BRANCH = "refs/heads/feature/payment-receipt-flow"
SKU = "BF-QA_DECIMAL_RESTORE-EXACT"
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
require(ROOT_PASSWORD.startswith("qadecimal-only-") and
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
        self.name = f"bfqadecimal-{RUN}-{ATTEMPT}-{phase}"
        self.phase = phase
        self.env = dict(os.environ, COMPOSE_PROJECT_NAME=self.name)
        compose = ["docker", "compose", "--env-file", "/dev/null", "--project-name", self.name]
        require(capture(["git", "-C", root, "rev-parse", "HEAD"]) == cid, "Checkout does not match pin")
        source = json.loads(capture(compose + ["-f", str(Path(root) / "docker-compose.yml"),
                                               "config", "--format", "json"], env=self.env))
        safely_allowed = {"mysql", "mysql-init", "rabbitmq", "redis", "eureka-server",
                          "auth-service", "customer-service", "billing-service",
                          "receipt-service", "gateway-service", "backend", "bff-service"}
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
        allowed_volumes = {"mysql_data", "rabbitmq_data", "document_mail_history"}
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
                service["image"] = f"businessflow-qadecimal:{RUN}-{ATTEMPT}-{cid[:8]}-{name}"
            for env_key in tuple(service.get("environment", {})):
                if env_key.startswith(("SMTP_", "BUSINESSFLOW_DOCUMENT_MAIL_", "RESEND_")):
                    service["environment"].pop(env_key)
        services["backend"]["environment"]["BUSINESSFLOW_KAFKA_SALES_ENABLED"] = "false"
        services["bff-service"]["environment"]["BUSINESSFLOW_DOCUMENT_MAIL_ENABLED"] = "false"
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
                program, "-h", "127.0.0.1", "-uroot"]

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
        self.run("up", "-d", "--no-build", "bff-service")
        self.token = wait_for(f"{self.phase} BFF login", lambda: self.api("/auth/login", "POST", {
            "username": os.environ["BUSINESSFLOW_SEED_ADMIN_USERNAME"],
            "password": os.environ["BUSINESSFLOW_SEED_ADMIN_PASSWORD"],
        })["token"])
        for path in ("/sales-orders", "/inventory", "/invoices", "/receipts", "/customers", "/products", "/quotations"):
            wait_for(f"{self.phase} route {path}", lambda: isinstance(self.api(path), list))
        require(self.api("/document-emails/availability").get("enabled") is False, "QA mail unexpectedly enabled")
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
    try:
        lab.close()
    except (sp.SubprocessError, RuntimeError):
        print(f"QA_DECIMAL_RESTORE cleanup deferred to isolated hosted runner for {lab.phase}", flush=True)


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
            data = lab.sql("SELECT " + ",".join(columns) + " FROM " + fq)
            # mysql batch format escapes embedded newlines/tabs. Sort rows to avoid dependence on query order.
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

def seed(lab):
    lab.verify_db()
    lab.sql(f"INSERT INTO businessflow.product_entity(name,sku,price) VALUES ('QA catálogo','{SKU}',24.5678),('QA histórico nulo','QA-NULL',NULL);"
            f"INSERT INTO businessflow.inventory_item_entity(name,sku,stock,price) VALUES ('QA stock','{SKU}',20,24.5678),('QA stock nulo','QA-NULL',0,NULL);"
            "INSERT INTO businessflow.quotation_entity(customer_name,product_name,quantity,total) VALUES ('Histórica QA','Legado',1,NULL);")
    pid = int(lab.sql(f"SELECT id FROM businessflow.product_entity WHERE sku='{SKU}'"))
    customer = lab.api("/customers","POST",{"name":"Cliente QA decimal","rut":"1-9","email":"qa-decimal@example.test"})
    cid = int(customer["id"])
    quote = lab.api("/quotations","POST",{"customerId":cid,"customerName":customer["name"],"productId":pid,"quantity":2})
    require(money(quote["total"])==Decimal("49.1356"),"Baseline quote inaccurate")
    sale = lab.api(f"/quotations/{quote['id']}/convert","POST")
    sid=int(sale["id"])
    confirmed=lab.api(f"/sales-orders/{sid}/confirm","POST")
    require(confirmed["status"]=="Confirmada" and lab.stock()==18,"Baseline stock deduction incorrect")
    invoice=lab.api(f"/invoices/from-sale/{sid}","POST",{"customerId":cid})
    iid=int(invoice["id"])
    require(money(invoice["total"])==Decimal("49.1356"),"Baseline invoice inaccurate")
    lab.api(f"/invoices/{iid}/payment-status","PUT",{"paymentStatus":"Pagada"})
    receipt=settled(lab,iid)
    require(money(receipt["amount"])==Decimal("49.1356"),"Baseline receipt inaccurate")
    pending=lab.api("/invoices","POST",{"customerId":cid,"total":"24.5678"})
    require(pending["paymentStatus"]=="Pendiente" and receipt_for(lab,pending["id"]) is None,"Pending invoice invalid")
    return {"customer":cid,"product":pid,"quote":int(quote["id"]),"sale":sid,
            "invoice":iid,"receipt":str(receipt["id"]),"pending":int(pending["id"])}

def historical(lab, ids):
    customer=find(lab,"/customers",ids["customer"])
    quote=find(lab,"/quotations",ids["quote"])
    order=lab.sale(ids["sale"])
    invoice=lab.api(f"/invoices/{ids['invoice']}")
    receipt=receipt_for(lab,ids["invoice"])
    pending=lab.api(f"/invoices/{ids['pending']}")
    require(customer["rut"]=="1-9" and quote["customerId"]==ids["customer"],"Buyer identity not restored")
    require(quote["saleId"]==ids["sale"] and order["quotationId"]==ids["quote"],"Quote/sale link not restored")
    require(order["customerId"]==ids["customer"] and order["inventoryApplied"] and order["status"]=="Confirmada","Sale state not restored")
    require(invoice["saleOrderId"]==ids["sale"] and invoice["customerId"]==ids["customer"] and invoice["paymentStatus"]=="Pagada","Invoice link/state not restored")
    require(receipt and str(receipt["id"])==ids["receipt"] and int(receipt["customerId"])==ids["customer"],"Receipt identity not restored")
    require(all(money(value)==Decimal("49.1356") for value in (quote["total"],order["total"],invoice["total"],receipt["amount"])),"Historical amount changed")
    require(pending["paymentStatus"]=="Pendiente" and money(pending["total"])==Decimal("24.5678") and receipt_for(lab,ids["pending"]) is None,"Pending invoice changed")

def candidate_write(lab, ids):
    p=find(lab,"/products",ids["product"])
    lab.api(f"/products/{ids['product']}","PUT",{"name":p["name"],"sku":SKU,"price":"0.00001"},allowed=(400,))
    updated=lab.api(f"/products/{ids['product']}","PUT",{"name":p["name"],"sku":SKU,"price":MAX})
    require(updated["priceExact"]==MAX and money(updated["price"])==Decimal(MAX),"Maximum not preserved in product")
    req={"customerId":ids["customer"],"productId":ids["product"],"quantity":1}
    lab.api("/quotations","POST",{**req,"quantity":2},allowed=(400,))
    quote=lab.api("/quotations","POST",req)
    require(quote["totalExact"]==MAX,"Maximum quote inaccurate")
    sale=lab.api(f"/quotations/{quote['id']}/convert","POST")
    sid=int(sale["id"])
    for _ in range(2):
        confirmed=lab.api(f"/sales-orders/{sid}/confirm","POST")
        require(confirmed["totalExact"]==MAX and confirmed["status"]=="Confirmada","Maximum sale not confirmed")
    require(lab.stock()==17,"Candidate stock deducted more than once")
    invoice=lab.api(f"/invoices/from-sale/{sid}","POST",{"customerId":ids["customer"]})
    iid=int(invoice["id"])
    require(invoice["totalExact"]==MAX,"Maximum invoice inaccurate")
    lab.api(f"/invoices/{iid}/payment-status","PUT",{"paymentStatus":"Pagada"})
    receipt=settled(lab,iid)
    require(receipt["amountExact"]==MAX and money(receipt["amount"])==Decimal(MAX),"Maximum receipt inaccurate")
    require(lab.api(f"/invoices/from-sale/{sid}","POST",{"customerId":ids["customer"]})["id"]==iid,"Duplicate invoice")
    now=datetime.now(ZoneInfo("America/Santiago")).date()
    report=lab.api(f"/sales-orders/report?from={now-timedelta(days=1)}&to={now}&customerId={ids['customer']}")
    require(money(report["confirmedTotalExact"])==Decimal(MAX)+Decimal("49.1356"),"Aggregate report inaccurate")
    return {"quote":int(quote["id"]),"sale":sid,"invoice":iid,"receipt":str(receipt["id"])}

def candidate_history(lab, ids, recent):
    historical(lab,ids)
    require(lab.stock()==17,"Candidate stock not restored")
    require(find(lab,"/products",ids["product"])["priceExact"]==MAX,"Candidate product not restored")
    require(find(lab,"/quotations",recent["quote"])["totalExact"]==MAX,"Candidate quote not restored")
    require(lab.sale(recent["sale"])["totalExact"]==MAX,"Candidate sale not restored")
    require(lab.api(f"/invoices/{recent['invoice']}")["totalExact"]==MAX,"Candidate invoice not restored")
    receipt=receipt_for(lab,recent["invoice"])
    require(receipt and str(receipt["id"])==recent["receipt"] and receipt["amountExact"]==MAX,"Candidate receipt not restored")

def main():
    roots=[str(Path(x).resolve()) for x in sys.argv[1:]]
    require(len(roots)==2 and roots[0]!=roots[1],"Supply distinct pinned checkouts")
    with tempfile.TemporaryDirectory(prefix="qadecimal-",dir=os.environ["RUNNER_TEMP"]) as td, \
         tempfile.TemporaryFile(mode="w+b",dir=os.environ["RUNNER_TEMP"]) as old_snapshot, \
         tempfile.TemporaryFile(mode="w+b",dir=os.environ["RUNNER_TEMP"]) as new_snapshot:
        a=Lab(roots[0],BASELINE,"baseline",td)
        try:
            a.mysql(); a.start(build=True)
            require(versions(a)==OLD,"Baseline migrations differ from expected")
            require(money_types(a,"double")==6,"Six DOUBLE columns expected")
            ids=seed(a); historical(a,ids)
            old_digest,old_data=snapshot(a,old_snapshot)
            print(f"QA_DECIMAL_RESTORE BASELINE PASS versions={OLD} schemas=5 tables={len(old_data)} stock=18 paid=1 pending=1 receipt=1 snapshot_sha256_verified=true",flush=True)
        finally:
            close_upon_failure(a)
        b=Lab(roots[1],CANDIDATE,"candidate",td)
        try:
            b.mysql(); b.restore(old_snapshot,old_digest)
            require(versions(b)==OLD,"Restore did not preserve baseline ledger")
            equal_fingerprint(fingerprint(b),old_data,"Pre-migration restore")
            b.start(build=True)
            require(versions(b)==NEW,"All three new migrations must be applied")
            require(money_types(b,"decimal")==6,"All six exact decimal columns required")
            equal_fingerprint(fingerprint(b),old_data,"Upgraded data")
            historical(b,ids)
            require(b.stock()==18,"Upgrade changed stock")
            print(f"QA_DECIMAL_RESTORE UPGRADE PASS versions={NEW} schemas=5 tables={len(old_data)} six_decimal_columns=true all_rows_preserved=true",flush=True)
            recent=candidate_write(b,ids); candidate_history(b,ids,recent)
            new_digest,new_data=snapshot(b,new_snapshot)
            print("QA_DECIMAL_RESTORE CANDIDATE_WRITE PASS maximum_quote_sale_invoice_receipt=true report_sum_exact=true stock=17 duplicate_receipts=0",flush=True)
        finally:
            close_upon_failure(b)
        d=Lab(roots[1],CANDIDATE,"postupgrade-restore",td)
        try:
            d.mysql(); d.restore(new_snapshot,new_digest)
            require(versions(d)==NEW,"Restoration source must be the upgraded schema")
            equal_fingerprint(fingerprint(d),new_data,"Post-upgrade restore")
            d.start(build=False)
            require(versions(d)==NEW and money_types(d,"decimal")==6,"Wrong upgraded versions/type")
            equal_fingerprint(fingerprint(d),new_data,"Post-upgrade application startup")
            candidate_history(d,ids,recent)
            print(f"QA_DECIMAL_RESTORE POSTUPGRADE PASS schemas=5 tables={len(new_data)} restored_maximum=true all_rows_preserved=true",flush=True)
        finally:
            close_upon_failure(d)
        c=Lab(roots[0],BASELINE,"rollback",td)
        try:
            c.mysql(); c.restore(old_snapshot,old_digest)
            require(versions(c)==OLD,"Rollback requires original pre-migration snapshot")
            equal_fingerprint(fingerprint(c),old_data,"Rollback before startup")
            c.start(build=False)
            require(versions(c)==OLD and money_types(c,"double")==6,"Baseline schema not restored")
            equal_fingerprint(fingerprint(c),old_data,"Rollback after startup")
            historical(c,ids)
            require(c.stock()==18 and receipt_for(c,recent["invoice"]) is None,"Rollback improperly included new transaction")
            print(f"QA_DECIMAL_RESTORE ROLLBACK PASS versions={OLD} schemas=5 tables={len(old_data)} same_snapshot=true original_stock=18 post_cutover_transactions_excluded=true",flush=True)
        finally:
            close_upon_failure(c)

if __name__ == "__main__":
    main()
