#!/usr/bin/env python3
"""Kafka-only audit: use disposable feature CI with no customer or production records."""
import datetime as dt
import json
import os
import re
import subprocess
import time
import urllib.error
import urllib.request
import uuid

assert os.environ.get("GITHUB_ACTIONS") == "true"
assert os.environ.get("GITHUB_REPOSITORY") == "jorgerichard/FacturacionAutomatizada"
assert os.environ.get("GITHUB_REF") == "refs/heads/feature/payment-receipt-flow"
assert os.environ.get("COMPOSE_PROJECT_NAME") == "businessflow-kafka-sales-ci"

BASE = "http://127.0.0.1:8090/api"
SKU = "BF-KAFKA-CI-SALE"
TOPIC = "businessflow.ventas.v1"
TOPICS = {TOPIC: 3, "businessflow.facturas.v1": 3, "businessflow.boletas.v1": 3,
          "businessflow.anulaciones.v1": 1}
TOKEN = None


def call(*args, **kwargs):
    return subprocess.run(["docker", "compose", *args], check=True, **kwargs)


def output(*args):
    return call(*args, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                text=True, timeout=25).stdout.strip()


def sql(statement):
    return output("exec", "-T", "-e", "MYSQL_PWD=" + os.environ["MYSQL_ROOT_PASSWORD"], "mysql",
                  "mysql", "-h", "127.0.0.1", "-uroot", "-sN", "businessflow", "-e", statement)


def kafka(tool, *args):
    return output("exec", "-T", "kafka", f"/opt/kafka/bin/{tool}.sh", "--bootstrap-server",
                  "kafka:9092", *args)


def api(path, method="GET", data=None):
    headers = {"Authorization": f"Bearer {TOKEN}"} if TOKEN else {}
    if data is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(BASE + path, headers=headers, method=method,
                                 data=json.dumps(data).encode() if data is not None else None)
    try:
        with urllib.request.urlopen(req, timeout=12) as response:
            return json.load(response)
    except urllib.error.HTTPError as exc:
        raise RuntimeError(f"{method} {path}: HTTP {exc.code}") from None


def wait_for(label, check, seconds=180):
    deadline = time.monotonic() + seconds
    last = "condition not met"
    while time.monotonic() < deadline:
        try:
            result = check()
            if result:
                return result
        except (OSError, RuntimeError, subprocess.SubprocessError) as exc:
            last = str(exc) if isinstance(exc, RuntimeError) else type(exc).__name__
        time.sleep(2)
    raise AssertionError(f"{label}: {last}")


def topic_offsets(topic):
    values = kafka("kafka-get-offsets", "--topic", topic, "--time", "-1").splitlines()
    offsets = {}
    for value in values:
        name, partition, last = value.split(":")
        assert name == topic
        offsets[int(partition)] = int(last)
    assert set(offsets) == set(range(TOPICS[topic]))
    return offsets


TOKEN = wait_for("BFF login", lambda: api("/auth/login", "POST", {
    "username": os.environ["BUSINESSFLOW_SEED_ADMIN_USERNAME"],
    "password": os.environ["BUSINESSFLOW_SEED_ADMIN_PASSWORD"],
})["token"])
for path in ("/inventory", "/products", "/sales-orders", "/receipts"):
    wait_for(f"Authenticated route {path}", lambda: api(path) is not None)

# Inspect before the CLI consumer runs; an internal Kafka topic is not a business topic.
assert set(kafka("kafka-topics", "--list").splitlines()) == set(TOPICS)
for topic, partitions in TOPICS.items():
    description = kafka("kafka-topics", "--describe", "--topic", topic)
    assert re.search(r"PartitionCount:\s*" + str(partitions) + r"\b", description)
    assert re.search(r"ReplicationFactor:\s*1\b", description)
    assert sum(topic_offsets(topic).values()) == 0
print("QA_KAFKA TOPICS PASS ventas=3 facturas=3 boletas=3 anulaciones=1 replication=1")

sql(f"INSERT INTO product_entity (name,sku,price) VALUES ('Producto Kafka QA','{SKU}',1250);"
    f"INSERT INTO inventory_item_entity (name,sku,stock,price) VALUES ('Stock Kafka QA','{SKU}',9,1250);")
product_id = int(sql(f"SELECT id FROM product_entity WHERE sku='{SKU}'"))
sale = api("/sales-orders", "POST", {"customerName": "Cliente Kafka ficticio",
           "productId": product_id, "quantity": 2, "status": "Borrador"})
sale_id = int(sale["id"])
assert sale["status"] == "Borrador" and sale["total"] == 2500
route = f"/sales-orders/{sale_id}/confirm"


def stock():
    return int(sql(f"SELECT stock FROM inventory_item_entity WHERE sku='{SKU}'"))


def event_row():
    return sql("SELECT event_id,product_id,quantity,IF(sent_at IS NULL,'PENDING','SENT') "
               f"FROM sales_confirmed_outbox WHERE sale_id={sale_id}").split("\t")


receipt_count = len(api("/receipts"))
assert stock() == 9
broker_id = output("ps", "-q", "kafka")
assert re.fullmatch("[a-f0-9]{12,64}", broker_id)
call("stop", "-t", "6", "kafka")
try:
    assert subprocess.check_output(["docker", "inspect", "-f", "{{.State.Running}}", broker_id],
                                   text=True).strip() == "false"
    confirmed = api(route, "POST")
    assert int(confirmed["id"]) == sale_id and confirmed["status"] == "Confirmada"
    assert confirmed["inventoryApplied"] is True and stock() == 7
    row = event_row()
    assert len(row) == 4 and row[1:] == [str(product_id), "2", "PENDING"]
    event_id = str(uuid.UUID(row[0]))
    repeated = api(route, "POST")
    assert int(repeated["id"]) == sale_id and repeated["status"] == "Confirmada"
    assert stock() == 7 and event_row() == row
    assert len(api("/receipts")) == receipt_count
    print("QA_KAFKA OUTAGE PASS confirmed=true stock=9_to_7 outbox_pending=1 repeated_confirmation_no_effect=true")
finally:
    call("start", "kafka")

wait_for("Sales outbox ack", lambda: event_row()[-1] == "SENT", 180)
offsets = topic_offsets(TOPIC)
assert sum(offsets.values()) == 1, f"Expected exactly one audit event; offsets={offsets}"
partition = next(p for p, n in offsets.items() if n == 1)
record = kafka("kafka-console-consumer", "--topic", TOPIC, "--partition", str(partition),
               "--offset", "earliest", "--max-messages", "1", "--timeout-ms", "10000",
               "--property", "print.key=true", "--property", "key.separator=|")
key, payload = record.split("|", 1)
event = json.loads(payload)
assert key == str(sale_id)
assert set(event) == {"eventType", "schemaVersion", "eventId", "ventaId", "productId", "quantity", "occurredAt"}
assert event["eventType"] == "VentaConfirmada" and event["schemaVersion"] == 1
assert event["eventId"] == event_id and int(event["ventaId"]) == sale_id
assert int(event["productId"]) == product_id and event["quantity"] == 2
assert dt.datetime.fromisoformat(event["occurredAt"].replace("Z", "+00:00")).utcoffset() == dt.timedelta(0)
assert api(route, "POST")["status"] == "Confirmada"
time.sleep(6)
assert stock() == 7 and len(api("/receipts")) == receipt_count
assert event_row()[-1] == "SENT" and sum(topic_offsets(TOPIC).values()) == 1
for topic in TOPICS:
    if topic != TOPIC:
        assert sum(topic_offsets(topic).values()) == 0
print("QA_KAFKA RECOVERY PASS keyed_event=1 stable_event_id=true stock_effect=1 receipts_unchanged=true reserved_topics_empty=true")
