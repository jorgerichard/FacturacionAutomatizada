#!/usr/bin/env python3
"""Cross-broker isolation test: disposable CI and synthetic records only."""
from concurrent.futures import ThreadPoolExecutor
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
assert os.environ.get("DOCUMENT_MAIL_ENABLED") == "false"
assert os.environ.get("RECEIPT_MAIL_LEGACY_AUTO_ENABLED") == "false"
assert os.environ.get("BUSINESSFLOW_SEED_ADMIN_USERNAME") == "ci-admin@example.test"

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
    return call("exec", "-T", "-e", "MYSQL_PWD", "mysql",
                "mysql", "-h", "127.0.0.1", "-uroot", "-sN", "businessflow",
                input=statement, env={**os.environ, "MYSQL_PWD": os.environ["MYSQL_ROOT_PASSWORD"]},
                stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=25).stdout.strip()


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
for path in ("/inventory", "/products", "/sales-orders", "/receipts", "/customers", "/invoices", "/dashboard"):
    wait_for(f"Authenticated route {path}", lambda: api(path) is not None)
mail = wait_for("Document email availability", lambda: api("/document-emails/availability"))
assert mail["enabled"] is False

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
customer = api("/customers", "POST", {"name": "Cliente QA mensajería",
               "rut": "4-3", "email": "broker-fixture@example.test"})
customer_id = int(customer["id"])


def draft(quantity):
    sale = api("/sales-orders", "POST", {"customerName": "Cliente ficticio",
               "productId": product_id, "quantity": quantity, "status": "Borrador"})
    assert sale["status"] == "Borrador" and sale["total"] == 1250 * quantity
    return int(sale["id"])


def confirm(sale_id):
    order = api(f"/sales-orders/{sale_id}/confirm", "POST")
    assert int(order["id"]) == sale_id and order["status"] == "Confirmada"
    assert order["inventoryApplied"] is True
    return order


def invoice_for(sale_id, amount):
    row = api(f"/invoices/from-sale/{sale_id}", "POST", {"customerId": customer_id})
    assert row["paymentStatus"] == "Pendiente" and row["saleOrderId"] == sale_id
    assert row["total"] == amount and row["customerId"] == customer_id
    return int(row["id"])


def pay(invoice_id):
    row = api(f"/invoices/{invoice_id}/payment-status", "PUT", {"paymentStatus": "Pagada"})
    assert row["paymentStatus"] == "Pagada" and row["id"] == invoice_id
    return row


def stock():
    return int(sql(f"SELECT stock FROM inventory_item_entity WHERE sku='{SKU}';"))


def sale_outbox(sale_id):
    return sql("SELECT event_id,product_id,quantity,IF(sent_at IS NULL,'PENDING','SENT') "
               f"FROM sales_confirmed_outbox WHERE sale_id={sale_id};").split("\t")


def payment_outbox(invoice_id):
    return sql("SELECT IF(published_at IS NULL,'PENDING','SENT') "
               f"FROM billing_db.billing_payment_receipt_outbox WHERE invoice_id={invoice_id};")


def receipts_for(invoice_id):
    return [row for row in api("/receipts") if str(row["invoiceId"]) == str(invoice_id)]


def one_receipt(invoice_id, amount):
    rows = wait_for("RabbitMQ emitted the correlated receipt", lambda: receipts_for(invoice_id))
    assert len(rows) == 1, f"Duplicated receipt for invoice {invoice_id}"
    receipt = rows[0]
    assert receipt["amount"] == amount and receipt["currency"] == "CLP"
    assert str(receipt["customerId"]) == str(customer_id) and receipt["status"] == "VALIDATED"
    return str(uuid.UUID(receipt["id"]))


def stop_broker(service):
    broker_id = output("ps", "-q", service)
    assert re.fullmatch("[a-f0-9]{12,64}", broker_id)
    call("stop", "-t", "6", service)
    assert subprocess.check_output(["docker", "inspect", "-f", "{{.State.Running}}", broker_id],
                                   text=True).strip() == "false"


def assert_record(sale_id, quantity, event_id, previous):
    offsets = topic_offsets(TOPIC)
    differences = {p: offsets[p] - previous[p] for p in offsets}
    assert sorted(differences.values()) == [0, 0, 1], f"Expected one Kafka record: {differences}"
    partition = next(p for p, delta in differences.items() if delta == 1)
    record = kafka("kafka-console-consumer", "--topic", TOPIC, "--partition", str(partition),
                   "--offset", str(previous[partition]), "--max-messages", "1", "--timeout-ms", "10000",
                   "--property", "print.key=true", "--property", "key.separator=|")
    key, payload = record.split("|", 1)
    event = json.loads(payload)
    assert key == str(sale_id)
    assert set(event) == {"eventType", "schemaVersion", "eventId", "ventaId", "productId", "quantity", "occurredAt"}
    assert event["eventType"] == "VentaConfirmada" and event["schemaVersion"] == 1
    assert event["eventId"] == event_id and event["ventaId"] == sale_id
    assert event["productId"] == product_id and event["quantity"] == quantity
    assert dt.datetime.fromisoformat(event["occurredAt"].replace("Z", "+00:00")).utcoffset() == dt.timedelta(0)
    return offsets


# Kafka offline: Sales commits once, and RabbitMQ still settles the separate receipt flow.
first_sale = draft(2)
assert stock() == 9 and api("/receipts") == []
empty_offsets = topic_offsets(TOPIC)
try:
    stop_broker("kafka")
    confirm(first_sale)
    row = sale_outbox(first_sale)
    assert stock() == 7 and len(row) == 4 and row[1:] == [str(product_id), "2", "PENDING"]
    first_event = str(uuid.UUID(row[0]))
    confirm(first_sale)
    assert stock() == 7 and sale_outbox(first_sale) == row
    first_invoice = invoice_for(first_sale, 2500)
    assert receipts_for(first_invoice) == []
    pay(first_invoice)
    first_receipt = one_receipt(first_invoice, 2500)
    wait_for("First payment RabbitMQ confirm", lambda: payment_outbox(first_invoice) == "SENT")
    assert sale_outbox(first_sale) == row and stock() == 7
    print("QA_BROKER_ISOLATION KAFKA_OFFLINE PASS stock=9_to_7 kafka_outbox_pending=1 rabbitmq_receipt=1")
finally:
    call("start", "kafka")

wait_for("First sales outbox confirm", lambda: sale_outbox(first_sale)[-1] == "SENT")
after_first = assert_record(first_sale, 2, first_event, empty_offsets)
assert [str(x["id"]) for x in receipts_for(first_invoice)] == [first_receipt]

# RabbitMQ offline: Kafka still publishes a new sale; the recorded payment waits in MySQL.
second_sale = draft(3)
try:
    stop_broker("rabbitmq")
    confirm(second_sale)
    assert stock() == 4
    wait_for("Kafka audit while RabbitMQ is stopped", lambda: sale_outbox(second_sale)[-1] == "SENT")
    second_row = sale_outbox(second_sale)
    assert second_row[1:] == [str(product_id), "3", "SENT"]
    second_event = str(uuid.UUID(second_row[0]))
    assert second_event != first_event
    after_second = assert_record(second_sale, 3, second_event, after_first)
    second_invoice = invoice_for(second_sale, 3750)
    pay(second_invoice)
    assert payment_outbox(second_invoice) == "PENDING" and receipts_for(second_invoice) == []
    assert api("/dashboard")["collectedThisMonth"] == 6250
    time.sleep(6)
    assert payment_outbox(second_invoice) == "PENDING" and receipts_for(second_invoice) == []
    assert topic_offsets(TOPIC) == after_second
    print("QA_BROKER_ISOLATION RABBITMQ_OFFLINE PASS stock=7_to_4 kafka_event=1 payment_recorded=true receipt_pending=true")
finally:
    call("start", "rabbitmq")

second_receipt = one_receipt(second_invoice, 3750)
wait_for("Second payment RabbitMQ confirm", lambda: payment_outbox(second_invoice) == "SENT")
with ThreadPoolExecutor(max_workers=4) as workers:
    replies = [workers.submit(confirm, second_sale), workers.submit(pay, second_invoice),
               workers.submit(pay, second_invoice), workers.submit(confirm, second_sale)]
    for future in replies:
        future.result(timeout=25)
time.sleep(6)
assert stock() == 4
assert payment_outbox(second_invoice) == "SENT"
assert [str(x["id"]) for x in receipts_for(first_invoice)] == [first_receipt]
assert [str(x["id"]) for x in receipts_for(second_invoice)] == [second_receipt]
assert len(api("/receipts")) == 2 and sum(topic_offsets(TOPIC).values()) == 2
for topic in TOPICS:
    if topic != TOPIC:
        assert sum(topic_offsets(topic).values()) == 0
print("QA_BROKER_ISOLATION RECOVERY PASS kafka_keyed_events=2 receipts=2 duplicate_business_effects=0 reserved_topics_empty=true")
