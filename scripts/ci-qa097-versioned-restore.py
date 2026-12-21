#!/usr/bin/env python3
"""QA-097: baseline -> fresh candidate restore -> fresh baseline rollback, synthetic only."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess as sp
import sys
import tempfile
import time

BASELINE = "e16be13e482c4bd213315197ec27e0c0f568b2de"
CANDIDATE = "10e6dff1e2f2cb5d62de247e3c69687a27174621"
SCHEMAS = ("businessflow", "auth_db", "customer_db", "billing_db", "receipt_db")
HOSTED_REPO = "jorgerichard/FacturacionAutomatizada"
BRANCH = "refs/heads/qa/synthetic-release-097"
SKU = "BF-QA097-EXACT"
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
require(ROOT_PASSWORD.startswith("qa097-only-") and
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
        self.name = f"bfqa097-{RUN}-{ATTEMPT}-{phase}"
        self.phase = phase
        self.env = dict(os.environ, COMPOSE_PROJECT_NAME=self.name)
        compose = ["docker", "compose", "--env-file", "/dev/null", "--project-name", self.name]
        require(capture(["git", "-C", root, "rev-parse", "HEAD"]) == cid, "Checkout does not match pin")
        source = json.loads(capture(compose + ["-f", str(Path(root) / "docker-compose.yml"),
                                               "config", "--format", "json"], env=self.env))
        safely_allowed = {"mysql", "mysql-init", "rabbitmq", "redis", "eureka-server",
                          "auth-service", "customer-service", "catalog-service", "billing-service",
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
                service["image"] = f"businessflow-qa097:{RUN}-{ATTEMPT}-{cid[:8]}-{name}"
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
        for path in ("/sales-orders", "/inventory", "/invoices", "/receipts", "/customers"):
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
        return json.loads(payload) if payload else None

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
        print(f"QA097 cleanup deferred to isolated hosted runner for {lab.phase}", flush=True)

def fields(row, names):
    return {k: row[k] for k in names}

def fingerprint(lab, ids):
    customer = next(x for x in lab.api("/customers") if int(x["id"]) == ids["customer"])
    sales = [fields(lab.sale(i), ("id","status","quantity","productId","sku","total","inventoryApplied"))
             for i in ids["sales"]]
    invoice = fields(lab.api(f'/invoices/{ids["invoice"]}'),
                     ("id","number","customerId","total","saleOrderId","paymentStatus"))
    receipts = [fields(x, ("id","invoiceId","customerId","amount")) for x in lab.api("/receipts")
                if str(x["invoiceId"]) == str(ids["invoice"])]
    require(len(receipts) == 1, "Expected one receipt linked to the paid invoice")
    return {"customer": fields(customer, ("id","name","rut","email")), "sales": sales,
            "invoice": invoice, "receipts": receipts, "stock": lab.stock()}

def main():
    roots = [str(Path(x).resolve()) for x in sys.argv[1:]]
    require(len(roots) == 2 and roots[0] != roots[1], "Supply distinct baseline and candidate checkouts")
    with tempfile.TemporaryDirectory(prefix="qa097-", dir=os.environ["RUNNER_TEMP"]) as td, \
         tempfile.TemporaryFile(mode="w+b", dir=os.environ["RUNNER_TEMP"]) as snapshot:
        a = Lab(roots[0], BASELINE, "baseline", td)
        try:
            a.mysql()
            a.start(build=True)
            require(a.version() == 6, "Baseline must stop at Flyway V6 in businessflow")
            a.verify_db()
            a.sql(f"INSERT INTO businessflow.product_entity(name,sku,price) VALUES ('QA097 catálogo','{SKU}',1250);"
                  f"INSERT INTO businessflow.inventory_item_entity(name,sku,stock,price) VALUES ('QA097 stock','{SKU}',20,1250);")
            pid = int(a.sql(f"SELECT id FROM businessflow.product_entity WHERE sku='{SKU}'"))
            c = a.api("/customers", "POST", {"name":"Cliente QA097","rut":"1-9","email":"qa097@example.test"})
            ids = {"customer": int(c["id"]), "sales": []}
            for label, quantity in (("QA097 histórica sin factura",2), ("QA097 histórica facturada",3)):
                s = a.api("/sales-orders", "POST", {"customerName":label,"productId":pid,
                                                    "quantity":quantity,"status":"Borrador"})
                sid = int(s["id"])
                require(a.api(f"/sales-orders/{sid}/confirm","POST")["status"] == "Confirmada",
                        "Baseline sale could not be confirmed")
                ids["sales"].append(sid)
            require(a.stock() == 15, "Baseline stock must reflect two actual sales")
            invoice = a.api(f'/invoices/from-sale/{ids["sales"][1]}', "POST", {"customerId":ids["customer"]})
            ids["invoice"] = int(invoice["id"])
            a.api(f'/invoices/{ids["invoice"]}/payment-status', "PUT", {"paymentStatus":"Pagada"})
            wait_for("Baseline single receipt", lambda: len([x for x in a.api("/receipts")
                     if str(x["invoiceId"]) == str(ids["invoice"])]) == 1)
            expected = fingerprint(a, ids)
            require(expected["invoice"]["paymentStatus"] == "Pagada" and
                    int(expected["invoice"]["saleOrderId"]) == ids["sales"][1], "Baseline invoice not linked")
            require(int(expected["receipts"][0]["customerId"]) == ids["customer"], "Baseline receipt mismatch")
            # Halt writers before snapshot. The container graph is project-specific.
            a.run("stop", "bff-service", "gateway-service", "backend", "auth-service",
                  "customer-service", "billing-service", "receipt-service")
            a.verify_db()
            a.run(*a.sql_prefix("mysqldump"), "--single-transaction", "--no-tablespaces",
                  "--set-gtid-purged=OFF", "--databases", *SCHEMAS, stdout=snapshot)
            require(snapshot.tell() > 0, "Snapshot is empty")
            snapshot.seek(0)
            digest = hashlib.file_digest(snapshot, "sha256").hexdigest()
            snapshot.seek(0)
            print("QA097 BASELINE PASS version=6 stock=15 two_sales=2 paid_invoice=1 receipt=1 schemas=5")
        finally:
            close_upon_failure(a)

        b = Lab(roots[1], CANDIDATE, "candidate", td)
        try:
            b.mysql()
            b.restore(snapshot, digest)
            require(b.version() == 6, "Candidate source must be the pre-migration image")
            b.start(build=True)
            require(b.version() == 7, "Candidate Flyway V7 not active")
            require(fingerprint(b, ids) == expected, "Data changed after candidate upgrade")
            historical = ids["sales"][0]
            require(b.sale(historical)["cancellationEligible"] is False, "History unexpectedly eligible")
            b.api(f"/sales-orders/{historical}/cancel", "POST",
                  {"confirmed":True,"reason":"QA097 comprobación histórica"}, allowed=(409,))
            b.api(f"/sales-orders/{historical}/cancellation", allowed=(404,))
            require(fingerprint(b, ids) == expected, "Historical cancellation modified stored data or stock")
            print("QA097 UPGRADE PASS version=7 data_and_relations_preserved=true historical_cancel=409 stock_unchanged=true")
        finally:
            close_upon_failure(b)

        c = Lab(roots[0], BASELINE, "rollback", td)
        try:
            c.mysql()
            c.restore(snapshot, digest)
            require(c.version() == 6, "Restoration must receive the original pre-migration snapshot")
            c.start(build=False)
            require(c.version() == 6 and fingerprint(c, ids) == expected, "Restored baseline differs")
            print("QA097 ROLLBACK_REHEARSAL PASS version=6 same_snapshot=true started=true data_and_relations_preserved=true")
        finally:
            close_upon_failure(c)

if __name__ == "__main__":
    main()
