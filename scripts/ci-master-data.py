"""M3 master-data and basic role contract on disposable MySQL; never use real data."""
import concurrent.futures
import json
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
         "mysql", "mysql", "-h", "127.0.0.1", "-uroot", "-N", "-B", database],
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

if __name__ == "__main__":
    main()
