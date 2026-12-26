"""M3 master-data and basic role contract on disposable MySQL; never use real data."""
import concurrent.futures
import json
from decimal import Decimal
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo
import os
import subprocess
import time
import urllib.error
import urllib.request

PROJECT = "businessflow-master-data-ci"
BFF = "http://127.0.0.1:8090/api"
GATEWAY = "http://127.0.0.1:8080/api"

def request(path, method="GET", payload=None, token=None, expected=(200,), base=BFF, parse_decimal=False):
    headers = {"Accept": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if payload is None else payload if isinstance(payload, bytes) else json.dumps(payload).encode()
    if data is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(base + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            code, raw = r.status, r.read()
    except urllib.error.HTTPError as e:
        code, raw = e.code, e.read()
    assert code in expected, f"{method} {path}: expected {expected}, got {code}"
    if code >= 400 or not raw:
        return code, None
    return code, json.loads(raw, parse_float=Decimal) if parse_decimal else json.loads(raw)

def login(name, password):
    return request("/auth/login", "POST", {"username": name, "password": password})[1]["token"]

def until_ready(action, seconds=150):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        try:
            return action()
        except (OSError, AssertionError, ValueError):
            time.sleep(2)
    raise AssertionError("Timed out waiting for synthetic stack")

def sql(database, statement):
    env = {**os.environ, "MYSQL_PWD": os.environ["MYSQL_ROOT_PASSWORD"]}
    return subprocess.run(["docker", "compose", "exec", "-T", "-e", "MYSQL_PWD",
         "mysql", "mysql", "--default-character-set=utf8mb4", "-h", "127.0.0.1", "-uroot", "-N", "-B", database],
        input=statement, env=env, text=True, capture_output=True, check=True, timeout=20).stdout.strip()

def main():
    assert os.environ.get("GITHUB_ACTIONS") == "true"
    assert os.environ.get("COMPOSE_PROJECT_NAME") == PROJECT
    assert os.environ.get("BUSINESSFLOW_SEED_ADMIN_USERNAME") == "m3-admin@example.test"
    assert os.environ.get("BUSINESSFLOW_SEED_USER_USERNAME") == "m3-operator@example.test"
    assert os.environ.get("BUSINESSFLOW_SEED_DEMO_DATA_ENABLED") == "false"
    assert os.environ.get("DOCUMENT_MAIL_ENABLED") == "false"
    assert os.environ.get("RECEIPT_MAIL_LEGACY_AUTO_ENABLED") == "false"
    admin = until_ready(lambda: login(os.environ["BUSINESSFLOW_SEED_ADMIN_USERNAME"], os.environ["BUSINESSFLOW_SEED_ADMIN_PASSWORD"]))
    user = until_ready(lambda: login(os.environ["BUSINESSFLOW_SEED_USER_USERNAME"], os.environ["BUSINESSFLOW_SEED_USER_PASSWORD"]))
    for path in ("/customers", "/products", "/inventory"):
        until_ready(lambda p=path: request(p, token=admin))
        for token in (None, "invalid-token"):
            request(path, token=token, expected=(401,))
        request(path, token=user)
        request(path, token=admin)

    customer = {"name": "Cliente QA", "rut": "12.345.678-5", "email": "m3@example.test"}
    request("/customers", "POST", customer, user, (403,))
    request("/customers", "POST", {**customer, "rut": "12.345.678-4"}, admin, (400,))
    request("/customers", "POST", {**customer, "email": "invalid@"}, admin, (400,))
    assert sql("customer_db", "SELECT COUNT(*) FROM customers;") == "0"
    # The same canonical RUT under concurrent writes must be registered exactly once.
    candidates = [customer, {**customer, "rut": "12345678-5"}]
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(lambda x: request("/customers", "POST", x, admin, (201, 409)), candidates))
    assert sorted(x[0] for x in results) == [201, 409]
    persisted = next(x[1] for x in results if x[0] == 201)
    assert persisted["rut"] == "12345678-5"
    second = request("/customers", "POST", {**customer, "rut": "4-3"}, admin, (201,))[1]
    request(f"/customers/{second['id']}", "PUT", customer, admin, (409,))
    request(f"/customers/{second['id']}", "PUT", {**customer, "rut": "4-3"}, user, (403,))
    request(f"/customers/{second['id']}", "PUT", {**customer, "rut": "4-3", "name": "Cliente QA editado"}, admin)
    assert sql("customer_db", "SELECT COUNT(*) FROM customers;") == "2"
    assert sql("customer_db", "SELECT COUNT(*) FROM customers WHERE rut='12345678-5';") == "1"
    # Preserve historical dotted records and reject equivalent new writes without rewriting history.
    sql("customer_db", "INSERT INTO customers(name,rut,email) VALUES ('Cliente histórico QA','11.111.111-1','legacy@example.test');")
    request("/customers", "POST", {**customer, "rut": "11111111-1"}, admin, (409,))
    assert sql("customer_db", "SELECT COUNT(*) FROM customers WHERE rut='11.111.111-1';") == "1"
    assert sql("customer_db", "SELECT COUNT(*) FROM customers WHERE rut='11111111-1';") == "0"
    print("QA_M3_CUSTOMERS PASS validation canonical duplicate concurrent write, legacy format and permissions")

    # Product-create is not exposed; seed two isolated rows in the actual owning schema.
    sql("businessflow", "INSERT INTO product_entity(name,sku,price) VALUES ('QA A','M3-A',100), ('QA B','M3-B',200);")
    products = request("/products", token=admin)[1]
    a = next(p for p in products if p["sku"] == "M3-A")
    b = next(p for p in products if p["sku"] == "M3-B")
    update = {"name": "Producto actualizado", "sku": "M3-A", "price": 125}
    request(f"/products/{a['id']}", "PUT", update, user, (403,))
    request(f"/products/{a['id']}", "PUT", {**update, "price": -1}, admin, (400,))
    request(f"/products/{a['id']}", "PUT", {**update, "sku": ""}, admin, (400,))
    request(f"/products/{a['id']}", "PUT", {**update, "sku": "m3-b"}, admin, (409,))
    request(f"/products/{a['id']}", "PUT", update, admin)
    assert sql("businessflow", f"SELECT COUNT(*) FROM product_entity WHERE id={int(a['id'])} AND price=125 AND sku='M3-A';") == "1"
    assert sql("businessflow", f"SELECT COUNT(*) FROM product_entity WHERE id={int(b['id'])} AND price=200 AND sku='M3-B';") == "1"
    print("QA_M3_PRODUCTS PASS update validation duplicate rejection and permissions")

    # The create endpoint is on Gateway; movement and reads also use the frontend BFF.
    stock = {"name": "Inventario QA", "sku": "M3-A", "stock": 7, "price": 100}
    request("/inventory", "POST", stock, user, (403,), GATEWAY)
    for value in (-1, 1.5, "2"):
        request("/inventory", "POST", {**stock, "stock": value}, admin, (400,), GATEWAY)
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(lambda x: request("/inventory", "POST", x, admin, (201, 409), GATEWAY),
                                [stock, {**stock, "sku": "M3-A"}]))
    assert sorted(x[0] for x in results) == [201, 409]
    request("/inventory", "POST", {**stock, "sku": "m3-a"}, admin, (409,), GATEWAY)
    movement = {"sku": "M3-A", "type": "OUT", "quantity": 3}
    request("/inventory/movements", "POST", movement, user, (403,))
    request("/inventory/movements", "POST", movement, admin)
    assert sql("businessflow", "SELECT COUNT(*) FROM inventory_item_entity WHERE sku='M3-A' AND stock=4;") == "1"
    assert sql("businessflow", "SELECT COUNT(*) FROM inventory_item_entity;") == "1"
    assert sql("businessflow", "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='businessflow' AND index_name IN ('uk_product_entity_sku','uk_inventory_item_sku') AND NON_UNIQUE=0;") == "2"
    print("QA_M3_INVENTORY PASS validated integer stock, duplicate race, role and balance")
    # Preserve SKU identity once inventory or a sales draft uses it.
    request(f"/products/{a['id']}", "PUT", {**update, "sku": "M3-REASSIGNED"}, admin, (409,))
    request(f"/products/{b['id']}", "PUT", {"name": "QA B", "sku": "M3-B-NEW", "price": 200}, admin)
    order = request("/sales-orders", "POST", {"customerName":"Venta sintética M3",
        "productId": b["id"], "quantity": 1, "status": "Borrador"}, admin, (201,))[1]
    request(f"/products/{b['id']}", "PUT", {"name": "QA B", "sku": "M3-B-OTHER", "price": 200}, admin, (409,))
    # Simulate a historical stale draft using direct SQL ONLY in the disposable database.
    sql("businessflow", f"UPDATE product_entity SET sku='M3-B-OTHER' WHERE id={int(b['id'])};")
    sql("businessflow", "INSERT INTO inventory_item_entity(name,sku,stock,price) VALUES ('Stock de SKU anterior QA','M3-B-NEW',9,200);")
    request(f"/sales-orders/{order['id']}/confirm", "POST", None, admin, (409,))
    assert sql("businessflow", "SELECT stock FROM inventory_item_entity WHERE sku='M3-B-NEW';") == "9"
    assert sql("businessflow", f"SELECT status FROM sales_order_entity WHERE id={int(order['id'])};") == "Borrador"
    print("QA_M3_RELATIONS PASS linked SKU cannot change, stale draft cannot debit stock")
    print("QA_M3 PASS synthetic MySQL BFF/Gateway; approval remains pending")

    # M4: quotation amount is owned by the catalogue and stable on conversion.
    quote_body = {"customerName": "Cliente QA cotización", "productId": a["id"], "quantity": 2, "total": 1}
    request("/quotations", token=user)
    request("/quotations", expected=(401,))
    request("/quotations", "POST", quote_body, user, (403,))
    request("/quotations", "POST", {**quote_body, "quantity": 1.5}, admin, (400,))
    request("/quotations", "POST", {**quote_body, "productId": 99999999}, admin, (404,))
    request("/quotations", "POST", {"customerName": "Histórica", "productName": "Texto", "quantity": 2}, admin, (400,))
    quote = request("/quotations", "POST", quote_body, admin, (201,))[1]
    assert quote["unitPrice"] == 125 and quote["total"] == 250 and quote["convertible"] is True
    assert sql("businessflow", f"SELECT COUNT(*) FROM quotation_entity WHERE id={int(quote['id'])} AND unit_price=125 AND quoted_total=250 AND product_id={int(a['id'])};") == "1"
    # Changing current catalog price must not change the already quoted offer.
    request(f"/products/{a['id']}", "PUT", {**update, "price": 130}, admin)
    route = f"/quotations/{quote['id']}/convert"
    request(route, "POST", None, user, (403,))
    request(route, "POST", None, None, (401,))
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
        converted = list(pool.map(lambda _: request(route, "POST", None, admin)[1], range(4)))
    sale = converted[0]
    assert all(x["id"] == sale["id"] and x["total"] == 250 for x in converted)
    assert sale["quotationId"] == quote["id"] and sale["status"] == "Borrador"
    assert sale["unitPrice"] == 125 and sale["inventoryApplied"] is False
    assert sql("businessflow", f"SELECT COUNT(*) FROM sales_order_entity WHERE quotation_id={int(quote['id'])};") == "1"
    assert sql("businessflow", "SELECT stock FROM inventory_item_entity WHERE sku='M3-A';") == "4"
    assert sql("billing_db", "SELECT COUNT(*) FROM billing_invoices;") == "0"
    assert sql("receipt_db", "SELECT COUNT(*) FROM receipt_entity;") == "0"
    request(f"/sales-orders/{sale['id']}/confirm", "POST", None, admin)
    request(f"/sales-orders/{sale['id']}/confirm", "POST", None, admin)
    assert sql("businessflow", "SELECT stock FROM inventory_item_entity WHERE sku='M3-A';") == "2"
    linked = next(x for x in request("/quotations", token=admin)[1] if x["id"] == quote["id"])
    assert linked["saleId"] == sale["id"] and linked["convertible"] is False
    assert request(route, "POST", None, admin)[1]["id"] == sale["id"]
    legacy_id = int(sql("businessflow", "INSERT INTO quotation_entity(customer_name,product_name,quantity,total) VALUES ('Histórica QA','Texto QA',3,300000); SELECT LAST_INSERT_ID();"))
    legacy_rows = [x for x in request("/quotations", token=admin)[1] if int(x["id"]) == legacy_id]
    assert len(legacy_rows) == 1, "Historical quotation missing from API"
    legacy = legacy_rows[0]
    assert legacy["customerName"] == "Histórica QA", "Historical text encoding changed"
    assert legacy["total"] == 300000 and legacy["convertible"] is False
    request(f"/quotations/{legacy['id']}/convert", "POST", None, admin, (409,))
    sql("businessflow", "INSERT INTO product_entity(name,sku,price) VALUES ('QA C','M4-C',200);")
    product_c = next(x for x in request("/products", token=admin)[1] if x["sku"] == "M4-C")
    stale = request("/quotations", "POST", {**quote_body, "productId": product_c["id"]}, admin, (201,))[1]
    request(f"/products/{product_c['id']}", "PUT", {"name":"QA C","sku":"M4-C-NEW","price":200}, admin)
    request(f"/quotations/{stale['id']}/convert", "POST", None, admin, (409,))
    assert sql("businessflow", f"SELECT COUNT(*) FROM sales_order_entity WHERE quotation_id={int(stale['id'])};") == "0"
    print("QA_M4_QUOTATION PASS authoritative price snapshot, four concurrent conversions, one sale, stock only on confirmation, legacy preserved, roles")

    # Canonical customer travels from quotation through sale into invoice.
    registered = persisted["id"]
    other = second["id"]
    linked_body = {"customerId": registered, "customerName": "Nombre alterado", "productId": a["id"], "quantity": 1}
    request("/quotations", "POST", {**linked_body, "customerId": 99999999}, admin, (404,))
    request("/sales-orders", "POST", {**linked_body, "customerId": 99999999, "status":"Borrador"}, admin, (404,))
    identified_quote = request("/quotations", "POST", linked_body, admin, (201,))[1]
    assert identified_quote["customerId"] == registered and identified_quote["customerName"] == persisted["name"]
    identified_sale = request(f"/quotations/{identified_quote['id']}/convert", "POST", None, admin)[1]
    assert identified_sale["customerId"] == registered and identified_sale["customer"] == persisted["name"]
    assert sql("businessflow", f"SELECT customer_id FROM sales_order_entity WHERE id={int(identified_sale['id'])};") == str(registered)
    direct = request("/sales-orders", "POST", {**linked_body, "status":"Borrador"}, admin, (201,))[1]
    assert direct["customerId"] == registered and direct["customer"] == persisted["name"]
    request(f"/sales-orders/{identified_sale['id']}/confirm", "POST", None, admin)
    issue = f"/invoices/from-sale/{identified_sale['id']}"
    request(issue, "POST", {"customerId": other}, admin, (409,))
    assert sql("businessflow", f"SELECT COUNT(*) FROM sales_order_entity WHERE id={int(identified_sale['id'])} AND invoice_reserved_customer_id IS NULL;") == "1"
    assert sql("billing_db", "SELECT COUNT(*) FROM billing_invoices;") == "0"
    invoice = request(issue, "POST", {"customerId": registered}, admin, (201,))[1]
    assert invoice["customerId"] == registered and invoice["saleOrderId"] == identified_sale["id"]
    assert invoice["total"] == identified_sale["total"] and invoice["paymentStatus"] == "Pendiente"
    assert request(issue, "POST", {"customerId": registered}, admin)[1]["id"] == invoice["id"]
    request(issue, "POST", {"customerId": other}, admin, (409,))
    assert sql("billing_db", f"SELECT COUNT(*) FROM billing_invoices WHERE sale_order_id={int(identified_sale['id'])} AND customer_id={int(registered)};") == "1"
    assert sql("receipt_db", "SELECT COUNT(*) FROM receipt_entity;") == "0"
    print("QA_M4_CUSTOMER PASS verified customer ID/name, immutable quote-sale-invoice relationship, wrong buyer rejected before reservation, legacy/prospect preserved")

    # HU17: dates are recorded when stock is actually confirmed, not at migration.
    today = datetime.now(ZoneInfo("America/Santiago")).date()
    yesterday = today - timedelta(days=1)
    report_path = f"/sales-orders/report?from={today}&to={today}"
    request(report_path, expected=(401,))
    report = request(report_path, token=user)[1]
    assert report["confirmedCount"] == 2 and report["confirmedTotal"] == 380
    assert report["cancelledCount"] == 0 and report["totalRows"] == 2
    assert {row["id"] for row in report["rows"]} == {sale["id"], identified_sale["id"]}
    assert all(row["confirmedAt"].endswith("Z") for row in report["rows"])
    linked_report = request(report_path + f"&customerId={registered}", token=admin)[1]
    assert linked_report["confirmedCount"] == 1 and linked_report["confirmedTotal"] == 130
    assert linked_report["rows"][0]["customerId"] == registered
    request(f"/sales-orders/report?from={today}&to={yesterday}", token=admin, expected=(400,))
    request(report_path+"&status=Pagada", token=admin, expected=(400,))
    # Simulate a genuinely previous-day confirmation in the isolated database.
    sql("businessflow", f"UPDATE sales_order_entity SET confirmed_at='{yesterday} 12:00:00' WHERE id={int(sale['id'])};")
    after = request(report_path, token=admin)[1]
    assert after["confirmedCount"] == 1 and after["confirmedTotal"] == 130
    previous_path = f"/sales-orders/report?from={yesterday}&to={yesterday}"
    earlier = request(previous_path, token=admin)[1]
    assert earlier["confirmedCount"] == 1 and earlier["confirmedTotal"] == 250
    request(f"/sales-orders/{sale['id']}/cancel", "POST", {"reason":"Anulación QA reportes","confirmed":True}, admin)
    cancelled = request(previous_path + "&status=Anulada", token=admin)[1]
    assert cancelled["confirmedCount"] == 0 and cancelled["cancelledCount"] == 1 and cancelled["cancelledTotal"] == 250
    assert request(previous_path + "&status=Confirmada", token=admin)[1]["totalRows"] == 0
    # Historical row is not assigned a date or silently included in the selected period.
    sql("businessflow", f"INSERT INTO sales_order_entity(customer_name,product_id,product_name,product_sku,quantity,unit_price,total,status,inventory_applied,cancellation_guard_enabled) VALUES ('Historica reporte QA',{int(a['id'])},'QA A','M3-A',1,100,100,'Confirmada',TRUE,FALSE);")
    final = request(report_path, token=admin)[1]
    assert final["undatedCount"] == 1 and final["confirmedTotal"] == 130
    print("QA_HU17_SALES PASS confirmed UTC timestamp, Chile range, customer/status filters, cancellation separated, legacy excluded, totals reconciled")

    # Document reports use the actual issuance date, independent of the first recorded payment.
    # Fixture dates/legacy rows are manipulated only in this disposable CI database.
    issued_path = f"/invoices/report?from={today}&to={today}"
    pay_path = issued_path + "&basis=Pago"
    request(issued_path, expected=(401,))
    request(issued_path, token="invalid-token", expected=(401,), base=GATEWAY)
    request(issued_path + "&basis=Pago&status=Vencida", token=user, expected=(400,))
    request(f"/invoices/report?from={today}&to={yesterday}", token=user, expected=(400,))

    def new_invoice(customer, amount):
        return request("/invoices", "POST", {"customerId":customer,"total":amount}, admin, (201,))[1]

    due = new_invoice(other, 200)
    today_due = new_invoice(registered, 300)
    unknown_due = new_invoice(registered, 400)
    earlier_paid = new_invoice(registered, 600)
    payment = f"/invoices/{earlier_paid['id']}/payment-status"
    ids = [invoice["id"], due["id"], today_due["id"], unknown_due["id"], earlier_paid["id"]]
    assert sql("billing_db", "SELECT COUNT(*) FROM billing_invoices WHERE issued_at IS NOT NULL;") == "5"
    boundary = datetime.combine(today, datetime.min.time(), tzinfo=ZoneInfo("America/Santiago")).astimezone(timezone.utc)
    previous_utc = (boundary - timedelta(microseconds=1)).strftime("%Y-%m-%d %H:%M:%S.%f")
    current_utc = boundary.strftime("%Y-%m-%d %H:%M:%S.%f")
    sql("billing_db", f"UPDATE billing_invoices SET issued_at='{previous_utc}' WHERE id={int(earlier_paid['id'])};")
    sql("billing_db", f"UPDATE billing_invoices SET issued_at='{current_utc}',due_date='{yesterday.strftime('%d/%m/%Y')}' WHERE id={int(due['id'])};")
    sql("billing_db", f"UPDATE billing_invoices SET due_date='{today.strftime('%d/%m/%Y')}' WHERE id={int(today_due['id'])};")
    sql("billing_db", f"UPDATE billing_invoices SET due_date='31/02/2026' WHERE id={int(unknown_due['id'])};")
    sql("billing_db", f"INSERT INTO billing_invoices(number,customer_id,customer_name,total,payment_status,status) VALUES ('QA-LEGACY-ISSUED',{int(registered)},'Legacy QA',500,'Pendiente','Pendiente'),('QA-LEGACY-PAID',{int(registered)},'Legacy QA',700,'Pagada','Pendiente');")
    request(payment, "PUT", {"paymentStatus":"Pagada"}, admin)
    request(payment, "PUT", {"paymentStatus":"Pagada"}, admin)
    result = request(issued_path, token=user)[1]
    assert result["totalRows"] == 4 and result["total"]["knownAmount"] == 1030
    assert result["total"]["invalidAmountCount"] == 0 and result["undatedCount"] == 2
    assert result["byStatus"]["Pendiente"]["knownAmount"] == 430
    assert result["byStatus"]["Vencida"]["knownAmount"] == 200
    assert result["byStatus"]["Sin vencimiento válido"]["knownAmount"] == 400
    assert result["byStatus"]["Pagada"]["count"] == 0
    assert {r["invoiceId"] for r in result["rows"]} == {invoice["id"], due["id"], today_due["id"], unknown_due["id"]}
    assert all(r["date"].endswith("Z") for r in result["rows"])
    filtered = request(issued_path + f"&customerId={other}&status=Vencida", token=admin)[1]
    assert filtered["totalRows"] == 1 and filtered["total"]["knownAmount"] == 200
    assert filtered["rows"][0]["invoiceId"] == due["id"]
    assert request(issued_path + "&page=1", token=user)[1]["rows"] == []
    negative = request(issued_path + "&customerId=999999999", token=user)[1]
    assert negative["totalRows"] == 0 and negative["total"]["knownAmount"] == 0
    past = request(f"/invoices/report?from={yesterday}&to={yesterday}&status=Pagada", token=user)[1]
    assert past["totalRows"] == 1 and past["total"]["knownAmount"] == 600

    collected = request(pay_path, token=user)[1]
    assert collected["totalRows"] == 1 and collected["total"]["knownAmount"] == 600 and collected["undatedCount"] == 1
    assert collected["rows"][0]["invoiceId"] == earlier_paid["id"]
    assert request(pay_path + f"&customerId={other}", token=user)[1]["totalRows"] == 0
    assert sql("billing_db", f"SELECT COUNT(*) FROM billing_payment_receipt_outbox WHERE invoice_id={int(earlier_paid['id'])};") == "1"
    payment_time = sql("billing_db", f"SELECT confirmed_at FROM billing_payment_receipt_outbox WHERE invoice_id={int(earlier_paid['id'])};")
    request(payment, "PUT", {"paymentStatus":"Pendiente"}, admin)
    assert request(pay_path, token=user)[1]["totalRows"] == 0
    request(payment, "PUT", {"paymentStatus":"Pagada"}, admin)
    assert sql("billing_db", f"SELECT confirmed_at FROM billing_payment_receipt_outbox WHERE invoice_id={int(earlier_paid['id'])};") == payment_time
    assert request(pay_path, token=user)[1]["total"]["knownAmount"] == 600

    # Rows with incomplete financial data cannot be presented as complete totals.
    sql("billing_db", f"UPDATE billing_invoices SET total=NULL WHERE id={int(unknown_due['id'])};")
    partial = request(issued_path, token=user)[1]
    assert partial["totalRows"] == 4 and partial["total"]["knownAmount"] == 630
    assert partial["total"]["invalidAmountCount"] == 1
    assert next(r for r in partial["rows"] if r["invoiceId"] == unknown_due["id"])["amount"] is None
    assert next(r for r in partial["rows"] if r["invoiceId"] == unknown_due["id"])["amountExact"] is None
    sql("billing_db", f"UPDATE billing_invoices SET total=400 WHERE id={int(unknown_due['id'])};")
    print("QA_HU17_DOCUMENTS PASS distinct issue/payment dates, Chile midnight, overdue/today/invalid due, customer and role filters, undated legacy, no double payment, partial amount identified")

    # Payment/document mutation must be serialized using the same invoice row lock.
    protected = f"/invoices/{earlier_paid['id']}"
    for state in ("Pagada", "Pendiente"):
        request(payment, "PUT", {"paymentStatus": state}, admin)
        assert request(protected, token=admin)[1]["paymentRegistered"] is True
        request(protected, "PUT", {"customerId": other, "total": 9000}, admin, (409,))
        request(protected + "/status", "PUT", {"status": "Anulada"}, admin, (409,), base=GATEWAY)
        request(protected, "DELETE", token=admin, expected=(409,), base=GATEWAY)
        unchanged = request(protected, token=admin)[1]
        assert unchanged["customerId"] == registered and unchanged["total"] == 600
        assert unchanged["number"] == earlier_paid["number"]
    request(payment, "PUT", {"paymentStatus": "Pagada"}, admin)
    assert sql("billing_db", f"SELECT confirmed_at FROM billing_payment_receipt_outbox WHERE invoice_id={int(earlier_paid['id'])};") == payment_time
    legacy = int(sql("billing_db", "SELECT id FROM billing_invoices WHERE number='QA-LEGACY-PAID';"))
    request(f"/invoices/{legacy}/payment-status", "PUT", {"paymentStatus":"Pendiente"}, admin, (409,))
    request(f"/invoices/{legacy}", "DELETE", token=admin, expected=(409,), base=GATEWAY)
    request(f"/invoices/{legacy}", "PUT", {"customerId": other, "total": 9000}, admin, (409,))

    # An unpaid invoice still admits valid edits before the first payment.
    candidate = new_invoice(registered, 810)
    candidate_path = f"/invoices/{candidate['id']}"
    request(candidate_path, "PUT", {"customerId": other,"total": 820}, admin)
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        edit = pool.submit(request, candidate_path, "PUT", {"customerId": registered,"total": 830}, admin, (200,409))
        pay = pool.submit(request, candidate_path + "/payment-status", "PUT", {"paymentStatus":"Pagada"}, admin)
        edit_code = edit.result()[0]
        assert pay.result()[0] == 200
    row = request(candidate_path, token=admin)[1]
    assert row["paymentStatus"] == "Pagada" and row["paymentRegistered"] is True
    assert (row["customerId"], row["total"]) == ((registered,830) if edit_code == 200 else (other,820))
    snapshot = sql("billing_db", f"SELECT COUNT(*) FROM billing_payment_receipt_outbox e JOIN billing_invoices i ON i.id=e.invoice_id WHERE i.id={int(candidate['id'])} AND i.customer_id=e.customer_id AND i.customer_name=e.customer_name AND i.number=e.invoice_number AND i.total=e.total;")
    assert snapshot == "1"
    # Deleting a pending document remains supported, but cannot delete the paid document.
    removable = new_invoice(registered, 300)
    removable_path = f"/invoices/{removable['id']}"
    request(removable_path, "DELETE", token=admin, expected=(204,), base=GATEWAY)
    request(removable_path, token=admin, expected=(404,))
    request(candidate_path, "DELETE", token=admin, expected=(409,), base=GATEWAY)
    assert any(i["id"] == candidate["id"] and i["paymentRegistered"] for i in request("/invoices", token=admin)[1])
    print("QA_PAID_DOCUMENT_INTEGRITY PASS paid and reopened protected, legacy fail closed, edit/payment race consistent, pending editable")

    # Customer identity persists across schemas; archive rather than physically delete.
    customer_path = f"/customers/{registered}"
    original = request(customer_path, token=admin, base=GATEWAY)[1]
    assert original["active"] is True
    request(customer_path, "PUT", {"name": original["name"], "email": original["email"], "rut":"3-5"}, admin, (409,))
    request(customer_path + "/active", "PUT", {"active":False}, user, (403,))
    request(customer_path, "DELETE", token=admin, expected=(204,), base=GATEWAY)
    request(customer_path, "DELETE", token=admin, expected=(204,), base=GATEWAY)
    archived = request(customer_path, token=admin, base=GATEWAY)[1]
    assert archived["active"] is False and archived["rut"] == original["rut"]
    assert sql("customer_db", f"SELECT COUNT(*) FROM customers WHERE id={int(registered)};") == "1"
    request("/customers", "POST", {"name":"Duplicado histórico","rut":original["rut"],"email":"duplicate@example.test"}, admin, (409,))
    request("/quotations", "POST", linked_body, admin, (409,))
    request("/sales-orders", "POST", {**linked_body,"status":"Borrador"}, admin, (409,))
    request("/invoices", "POST", {"customerId":registered,"total":900}, admin, (409,))
    # Existing documents and registered sales remain available for collections and audit.
    assert request(protected, token=admin)[1]["customerId"] == registered
    assert request(issue, "POST", {"customerId":registered}, admin)[1]["id"] == invoice["id"]
    assert any(c["id"] == registered and not c["active"] for c in request("/customers", token=admin)[1])
    assert request(customer_path + "/active", "PUT", {"active":True}, admin)[1]["active"] is True
    assert request(customer_path + "/active", "PUT", {"active":True}, admin)[1]["id"] == registered
    assert request("/invoices", "POST", {"customerId":registered,"total":900}, admin, (201,))[1]["customerId"] == registered
    print("QA_CUSTOMER_ARCHIVE PASS immutable RUT, archive preserves cross-service identity, new operations blocked, roles and reactivation")

    # Monetary inputs must survive the BFF and Billing without binary rounding.
    # Test raw JSON number tokens as well as decimal strings from the browser.
    before = sql("billing_db", "SELECT COUNT(*) FROM billing_invoices;")
    for base in (BFF, GATEWAY):
        for value in ("0.00001", "1250.50000000000001", "999999999999999.99991", "1000000000000000", "0", "-1"):
            raw = ('{"customerId":%d,"total":%s}' % (registered, value)).encode()
            request("/invoices", "POST", raw, admin, (400,), base=base)
    assert sql("billing_db", "SELECT COUNT(*) FROM billing_invoices;") == before
    precise = request("/invoices", "POST", {"customerId":registered,"total":"24.5678"}, admin, (201,))[1]
    precise_id = int(precise["id"])
    precise_path = f"/invoices/{precise_id}"
    assert precise["total"] == 24.5678
    for base in (BFF, GATEWAY):
        raw = ('{"customerId":%d,"total":24.567800000000001}' % registered).encode()
        request(precise_path, "PUT", raw, admin, (400,), base=base)
    assert request(precise_path, token=admin)[1]["total"] == 24.5678
    assert sql("billing_db", f"SELECT CAST(total AS DECIMAL(19,4)) FROM billing_invoices WHERE id={precise_id};") == "24.5678"
    request(precise_path + "/payment-status", "PUT", {"paymentStatus":"Pagada"}, admin)
    assert sql("billing_db", f"SELECT CAST(total AS DECIMAL(19,4)) FROM billing_payment_receipt_outbox WHERE invoice_id={precise_id};") == "24.5678"
    def receipt_persisted():
        assert sql("receipt_db", f"SELECT COUNT(*) FROM receipt_entity WHERE invoice_id='{precise_id}';") == "1"
        return True
    until_ready(receipt_persisted)
    assert sql("receipt_db", f"SELECT CAST(amount AS DECIMAL(19,4)) FROM receipt_entity WHERE invoice_id='{precise_id}';") == "24.5678"
    for base in (BFF, GATEWAY):
        raw = ('{"invoiceId":"%d","amount":24.567800000000001}' % precise_id).encode()
        request("/receipts", "POST", raw, admin, (409,), base=base)
    assert sql("receipt_db", f"SELECT COUNT(*) FROM receipt_entity WHERE invoice_id='{precise_id}';") == "1"
    legacy_money = new_invoice(registered, 100)
    legacy_money_id = int(legacy_money["id"])
    sql("billing_db", f"UPDATE billing_invoices SET total=0.0000 WHERE id={legacy_money_id};")
    request(f"/invoices/{legacy_money_id}/payment-status", "PUT", {"paymentStatus":"Pagada"}, admin, (400,))
    assert sql("billing_db", f"SELECT COUNT(*) FROM billing_payment_receipt_outbox WHERE invoice_id={legacy_money_id};") == "0"
    assert request(f"/invoices/{legacy_money_id}", token=admin)[1]["paymentStatus"] == "Pendiente"
    print("QA_MONEY_PRECISION PASS raw numeric and text inputs, exact four decimals across MySQL invoice/payment/receipt, no silent rounding or legacy invalid payment")

    # Two allowed invoice values exceed JavaScript's precision when combined.
    money_customer = request("/customers", "POST", {"name":"Cliente precisión QA","rut":"7-8","email":"precision@example.test"}, admin, (201,))[1]
    before = request("/dashboard", token=admin, parse_decimal=True)[1]
    baseline = Decimal(before["collectedThisMonthExact"])
    total_exact = Decimal("999999999999999.9999")
    money_ids = []
    for value in ("999999999999999", "0.9999"):
        row = request("/invoices", "POST", {"customerId":money_customer["id"], "total":value}, admin, (201,))[1]
        assert row["totalExact"] == value
        money_ids.append(row["id"])
        request(f"/invoices/{row['id']}/payment-status", "PUT", {"paymentStatus":"Pagada"}, admin)
    day = datetime.now(ZoneInfo("America/Santiago")).date().isoformat()
    report_path = f"/invoices/report?from={day}&to={day}&customerId={money_customer['id']}"
    for base in (BFF, GATEWAY):
        for basis in ("Emision", "Pago"):
            report = request(report_path + f"&basis={basis}", token=user, base=base, parse_decimal=True)[1]
            assert report["total"]["count"] == 2
            assert Decimal(report["total"]["knownAmountExact"]) == report["total"]["knownAmount"] == total_exact
            assert report["byStatus"]["Pagada"]["knownAmountExact"] == str(total_exact)
            assert {r["invoiceId"] for r in report["rows"]} == set(money_ids)
            assert {r["amountExact"] for r in report["rows"]} == {"999999999999999", "0.9999"}
    dashboard = request("/dashboard", token=admin, parse_decimal=True)[1]
    assert Decimal(dashboard["collectedThisMonthExact"]) == dashboard["collectedThisMonth"] == baseline + total_exact
    assert sql("billing_db", "SELECT COUNT(*) FROM information_schema.columns WHERE TABLE_SCHEMA='billing_db' AND TABLE_NAME IN ('billing_invoices','billing_payment_receipt_outbox') AND COLUMN_NAME='total' AND DATA_TYPE='decimal' AND NUMERIC_PRECISION=19 AND NUMERIC_SCALE=4;") == "2"
    print("QA_MONEY_REPORT_API PASS exact decimal rows, aggregate and current-month collection through gateway and BFF")
    print("QA_BILLING_DECIMAL_RUNTIME PASS both billing amount columns DECIMAL(19,4), runtime API and outbox reconciled")

    # Full DECIMAL domain is now enabled only after both Billing and Receipt are migrated.
    max_amount = "999999999999999.9999"
    raw = ('{"customerId":%d,"total":%s}' % (money_customer["id"],max_amount)).encode()
    maximum = request("/invoices", "POST", raw, admin, (201,), parse_decimal=True)[1]
    maximum_id = int(maximum["id"])
    assert maximum["totalExact"] == max_amount and maximum["total"] == Decimal(max_amount)
    request(f"/invoices/{maximum_id}/payment-status", "PUT", {"paymentStatus":"Pagada"}, admin)
    def maximum_receipt():
        assert sql("receipt_db", f"SELECT COUNT(*) FROM receipt_entity WHERE invoice_id='{maximum_id}';") == "1"
        return True
    # Waiting for the broker-created receipt before making a manual recovery proves the event path.
    until_ready(maximum_receipt)
    assert sql("billing_db", f"SELECT total FROM billing_invoices WHERE id={maximum_id};") == max_amount
    assert sql("billing_db", f"SELECT total FROM billing_payment_receipt_outbox WHERE invoice_id={maximum_id};") == max_amount
    assert sql("receipt_db", f"SELECT amount FROM receipt_entity WHERE invoice_id='{maximum_id}';") == max_amount
    for base in (BFF,GATEWAY):
        recovered = request("/receipts", "POST", {"invoiceId":str(maximum_id),"amount":max_amount}, admin, (200,), base=base, parse_decimal=True)[1]
        assert recovered["amountExact"] == max_amount and recovered["amount"] == Decimal(max_amount)
        request("/receipts", "POST", {"invoiceId":str(maximum_id),"amount":"1000000000000000"}, admin, (409,), base=base)
        assert request(f"/invoices/{maximum_id}", token=admin, base=base, parse_decimal=True)[1]["total"] == Decimal(max_amount)
    assert sql("receipt_db", f"SELECT COUNT(*) FROM receipt_entity WHERE invoice_id='{maximum_id}';") == "1"
    assert sql("receipt_db", "SELECT COUNT(*) FROM information_schema.columns WHERE TABLE_SCHEMA='receipt_db' AND TABLE_NAME='receipt_entity' AND COLUMN_NAME='amount' AND DATA_TYPE='decimal' AND NUMERIC_PRECISION=19 AND NUMERIC_SCALE=4;") == "1"
    print("QA_RECEIPT_DECIMAL_RUNTIME PASS maximum DECIMAL exact across invoice, RabbitMQ outbox, automatic receipt, BFF/Gateway and idempotent recovery")

    # Catalog V15: maximum precision through raw number and text, quotations,
    # inventory, sale confirmation, invoice and RabbitMQ receipt. No real data.
    exact = Decimal(max_amount)
    sql("businessflow", "INSERT INTO product_entity(name,sku,price) VALUES ('QA catálogo exacto','V15-EXACT',1);")
    product = next(p for p in request("/products", token=admin)[1] if p["sku"] == "V15-EXACT")
    product_path = f"/products/{product['id']}"
    body = {"name":"QA catálogo exacto","sku":"V15-EXACT","price":max_amount}
    raw_product = ('{"name":"QA catálogo exacto","sku":"V15-EXACT","price":%s}' % max_amount).encode()
    for base in (BFF,GATEWAY):
        for input_price in (body,raw_product):
            changed = request(product_path,"PUT",input_price,admin,base=base,parse_decimal=True)[1]
            assert changed["price"] == exact and changed["priceExact"] == max_amount
        for invalid in ("0.00001","1000000000000000","-1","NaN",""):
            try:
                request(product_path,"PUT",{**body,"price":invalid},admin,(400,),base=base)
            except AssertionError as exc:
                raise AssertionError(f"Invalid product price {invalid!r} through {base}: {exc}") from exc
        reread = next(p for p in request("/products",token=admin,base=base,parse_decimal=True)[1] if p["id"] == product["id"])
        assert reread["price"] == exact and reread["priceExact"] == max_amount
    assert sql("businessflow",f"SELECT price FROM product_entity WHERE id={int(product['id'])};") == max_amount
    inventory_body = {"name":"QA precio inventario","sku":"V15-EXACT","stock":3,"price":max_amount}
    for invalid in ("0.00001","1000000000000000","-1","NaN",""):
        request("/inventory","POST",{**inventory_body,"price":invalid},admin,(400,),base=GATEWAY)
    raw_inventory = ('{"name":"QA precio inventario","sku":"V15-EXACT","stock":3,"price":%s}' % max_amount).encode()
    item = request("/inventory","POST",raw_inventory,admin,(201,),base=GATEWAY,parse_decimal=True)[1]
    assert item["price"] == exact and item["priceExact"] == max_amount
    for base in (BFF,GATEWAY):
        item = next(i for i in request("/inventory",token=admin,base=base,parse_decimal=True)[1] if i["sku"] == "V15-EXACT")
        assert item["price"] == exact and item["priceExact"] == max_amount and item["stock"] == 3
    quote_req = {"customerId":money_customer["id"],"productId":product["id"],"quantity":1}
    sales_req = {**quote_req,"status":"Borrador"}
    request("/quotations","POST",{**quote_req,"quantity":2},admin,(400,))
    request("/sales-orders","POST",{**sales_req,"quantity":2},admin,(400,))
    quote = request("/quotations","POST",quote_req,admin,(201,),parse_decimal=True)[1]
    assert quote["total"] == quote["unitPrice"] == exact
    assert quote["totalExact"] == quote["unitPriceExact"] == max_amount
    assert sql("businessflow",f"SELECT COUNT(*) FROM quotation_entity WHERE id={int(quote['id'])} AND total={max_amount} AND quoted_total={max_amount} AND unit_price={max_amount};") == "1"
    direct_sale = request("/sales-orders","POST",sales_req,admin,(201,),parse_decimal=True)[1]
    assert direct_sale["unitPrice"] == direct_sale["total"] == exact
    assert direct_sale["totalExact"] == max_amount
    # Price edit after snapshot must not alter an existing quote or sale.
    request(product_path,"PUT",{**body,"price":"24.5678"},admin)
    sale = request(f"/quotations/{quote['id']}/convert","POST",None,admin,parse_decimal=True)[1]
    assert sale["total"] == exact and sale["totalExact"] == max_amount
    sales_report_path = f"/sales-orders/report?from={today}&to={today}"
    before_report = request(sales_report_path,token=admin,parse_decimal=True)[1]
    confirmed = request(f"/sales-orders/{sale['id']}/confirm","POST",None,admin,parse_decimal=True)[1]
    assert confirmed["total"] == exact and confirmed["inventoryApplied"] is True
    assert sql("businessflow","SELECT stock FROM inventory_item_entity WHERE sku='V15-EXACT';") == "2"
    assert request(f"/sales-orders/{sale['id']}/confirm","POST",None,admin,parse_decimal=True)[1]["total"] == exact
    assert sql("businessflow","SELECT stock FROM inventory_item_entity WHERE sku='V15-EXACT';") == "2"
    for base in (BFF,GATEWAY):
        report = request(sales_report_path,token=admin,base=base,parse_decimal=True)[1]
        expected_sum = Decimal(before_report["confirmedTotalExact"]) + exact
        assert report["confirmedTotal"] == Decimal(report["confirmedTotalExact"]) == expected_sum
        row = next(row for row in report["rows"] if row["id"] == sale["id"])
        assert row["total"] == Decimal(row["totalExact"]) == exact
    issue = f"/invoices/from-sale/{sale['id']}"
    invoiced = request(issue,"POST",{"customerId":money_customer["id"]},admin,(201,),parse_decimal=True)[1]
    assert invoiced["total"] == exact and invoiced["totalExact"] == max_amount
    iid = int(invoiced["id"])
    assert request(issue,"POST",{"customerId":money_customer["id"]},admin,parse_decimal=True)[1]["id"] == iid
    request(f"/invoices/{iid}/payment-status","PUT",{"paymentStatus":"Pagada"},admin)
    def sale_receipt():
        assert sql("receipt_db",f"SELECT COUNT(*) FROM receipt_entity WHERE invoice_id='{iid}' AND amount={max_amount};") == "1"
        return True
    until_ready(sale_receipt)
    assert sql("billing_db",f"SELECT total FROM billing_payment_receipt_outbox WHERE invoice_id={iid};") == max_amount
    assert sql("businessflow","SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='businessflow' AND ((table_name IN ('product_entity','inventory_item_entity') AND column_name='price') OR (table_name='quotation_entity' AND column_name='total')) AND data_type='decimal' AND numeric_precision=19 AND numeric_scale=4;") == "3"
    print("QA_CATALOG_DECIMAL_RUNTIME PASS max exact product and inventory, snapshot quote/sale, overflow rejected, stock once, report sum, invoice and automatic receipt")


if __name__ == "__main__":
    main()
