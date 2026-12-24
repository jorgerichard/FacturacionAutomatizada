"""M3 master-data and basic role contract on disposable MySQL; never use real data."""
import concurrent.futures
import json
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo
import os
import subprocess
import time
import urllib.error
import urllib.request

PROJECT = "businessflow-master-data-ci"
BFF = "http://127.0.0.1:8090/api"
GATEWAY = "http://127.0.0.1:8080/api"

def request(path, method="GET", payload=None, token=None, expected=(200,), base=BFF):
    headers = {"Accept": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None if payload is None else json.dumps(payload).encode()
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
    return code, json.loads(raw)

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




if __name__ == "__main__":
    main()
