"""Read and compare BusinessFlow dashboard and operational API KPIs in the disposable CI stack."""

import json
import os
import subprocess
import time
import urllib.error
import urllib.request
from decimal import Decimal
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

BASE_URL = "http://127.0.0.1:8090/api"
PROJECT = "businessflow-dashboard-reconciliation-ci"
AMOUNT = 17500


def request(path, method="GET", body=None, token=None, expected=200):
    headers = {"Accept": "application/json"}
    data = None
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(BASE_URL + path, method=method, data=data, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=8) as response:
            if response.status != expected:
                raise AssertionError(f"{method} {path}: expected HTTP {expected}, got {response.status}")
            return json.load(response)
    except urllib.error.HTTPError as error:
        if error.code == expected:
            return None
        raise AssertionError(f"{method} {path}: HTTP {error.code}") from None


def until_ready(label, action, limit_seconds=120):
    deadline = time.monotonic() + limit_seconds
    while time.monotonic() < deadline:
        try:
            return action()
        except (OSError, AssertionError, ValueError):
            time.sleep(2)
    raise AssertionError(f"Timed out waiting for {label}")


def snapshot(stage, token):
    customers = request("/customers", token=token)
    products = request("/products", token=token)
    invoices = request("/invoices", token=token)
    dashboard = request("/dashboard", token=token)
    reported = {
        "customers": dashboard["customersCount"],
        "catalogue": dashboard["productsCount"],
        "pending": dashboard["pendingInvoicesCount"],
        "monthly_sales": dashboard["monthlySales"],
        "collected": dashboard["collectedThisMonth"],
        "paid_undated": dashboard["paidWithoutRegisteredDate"],
    }
    paid = [invoice for invoice in invoices if invoice["paymentStatus"] == "Pagada"]
    issued_total = sum((Decimal(str(invoice["total"])) for invoice in invoices), Decimal(0))
    paid_total = sum((Decimal(str(invoice["total"])) for invoice in paid), Decimal(0))
    operational = {
        "customers": len(customers),
        "catalogue": len(products),
        "pending": sum(invoice["paymentStatus"] != "Pagada" for invoice in invoices),
        "issued_total": str(issued_total),
        "paid_total": str(paid_total),
    }
    print("DASHBOARD_RECONCILIATION " + json.dumps({
        "stage": stage, "displayed": reported, "operational": operational,
    }, sort_keys=True), flush=True)
    return customers, products, invoices, reported, operational


def seed_product():
    # The owning catalog has no product-create API; seed one item only in the guarded CI project.
    env = {**os.environ, "MYSQL_PWD": os.environ["MYSQL_ROOT_PASSWORD"]}
    subprocess.run(
        ["docker", "compose", "exec", "-T", "-e", "MYSQL_PWD", "mysql", "mysql",
         "-h", "127.0.0.1", "-uroot", "businessflow"],
        env=env, input=("INSERT INTO product_entity (name, sku, price) "
                        "VALUES ('Producto QA KPI', 'DASHBOARD-QA-1', 1250);"),
        text=True, check=True, timeout=15,
    )


def billing_sql(sql):
    env = {**os.environ, "MYSQL_PWD": os.environ["MYSQL_ROOT_PASSWORD"]}
    subprocess.run(
        ["docker", "compose", "exec", "-T", "-e", "MYSQL_PWD", "mysql", "mysql",
         "-h", "127.0.0.1", "-uroot", "billing_db"],
        env=env, input=sql, text=True, check=True, timeout=15,
    )


def check_collections_boundaries(token, invoice, customer):
    invoice_id = int(invoice["id"])
    pending = {"paymentStatus": "Pendiente"}
    paid = {"paymentStatus": "Pagada"}
    update_path = f"/invoices/{invoice_id}/payment-status"
    request(update_path, method="PUT", token=token, body=paid)
    assert request("/dashboard", token=token)["collectedThisMonth"] == AMOUNT
    request(update_path, method="PUT", token=token, body=pending)
    assert request("/dashboard", token=token)["collectedThisMonth"] == 0
    request(update_path, method="PUT", token=token, body=paid)
    assert request("/dashboard", token=token)["collectedThisMonth"] == AMOUNT
    # A legacy status without a payment record is visible but excluded.
    legacy = request("/invoices", method="POST", expected=201, token=token,
                     body={"customerId": customer["id"], "total": 250})
    legacy_id = int(legacy["id"])
    billing_sql(f"UPDATE billing_invoices SET payment_status = 'Pagada' WHERE id = {legacy_id};")
    request(f"/invoices/{legacy_id}/payment-status", method="PUT", token=token, body=paid)
    summary = request("/dashboard", token=token)
    assert summary["collectedThisMonth"] == AMOUNT and summary["paidWithoutRegisteredDate"] == 1
    # In the Chilean calendar this fixture belongs to the prior month regardless of UTC offset.
    before = (datetime.now(ZoneInfo("America/Santiago")).date().replace(day=1)
              - timedelta(days=2)).isoformat()
    billing_sql("SET time_zone='+00:00'; "
                f"UPDATE billing_payment_receipt_outbox SET confirmed_at = '{before} 12:00:00' "
                f"WHERE invoice_id = {invoice_id};")
    summary = request("/dashboard", token=token)
    assert summary["collectedThisMonth"] == 0 and summary["paidWithoutRegisteredDate"] == 1
    print("QA_COLLECTIONS PASS retries, status correction, prior month and undated legacy invoices")


def check_billing_unavailable(token):
    # This is the disposable workflow stack; no live or deployed service is stopped.
    subprocess.run(["docker", "compose", "stop", "-t", "5", "billing-service"],
                   check=True, timeout=35)
    dashboard = request("/dashboard", token=token)
    assert dashboard["customersCount"] == 1 and dashboard["productsCount"] == 1
    assert dashboard["pendingInvoicesCount"] is None, "An unavailable billing count must not look like zero"
    assert dashboard["monthlySales"] is None
    assert dashboard["collectedThisMonth"] is None and dashboard["paidWithoutRegisteredDate"] is None
    print("DASHBOARD_RECONCILIATION_DEGRADED " + json.dumps({
        "customers": dashboard["customersCount"], "catalogue": dashboard["productsCount"],
        "pending": dashboard["pendingInvoicesCount"], "monthly_sales": dashboard["monthlySales"],
        "collected": dashboard["collectedThisMonth"], "paid_undated": dashboard["paidWithoutRegisteredDate"],
    }, sort_keys=True), flush=True)


def main():
    username = os.environ.get("BUSINESSFLOW_SEED_ADMIN_USERNAME", "")
    if os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("COMPOSE_PROJECT_NAME") != PROJECT:
        raise SystemExit("Reconciliation may run only in the dedicated GitHub Actions Compose project")
    if username != "dashboard-admin@example.test" or os.environ.get("DOCUMENT_MAIL_ENABLED") != "false":
        raise SystemExit("Reconciliation requires the exact synthetic account and mail disabled")
    if os.environ.get("RECEIPT_MAIL_LEGACY_AUTO_ENABLED") != "false":
        raise SystemExit("Reconciliation requires automatic mail disabled")
    login = until_ready("synthetic administrator login", lambda: request(
        "/auth/login", method="POST",
        body={"username": username, "password": os.environ["BUSINESSFLOW_SEED_ADMIN_PASSWORD"]},
    ))
    token = login["token"]
    for path in ("/customers", "/products", "/invoices", "/dashboard"):
        until_ready(path, lambda p=path: request(p, token=token))
    assert request("/dashboard", expected=401) is None
    assert request("/dashboard", token="invalid-test-token", expected=401) is None
    mail = until_ready("document mail opt-in status", lambda: request(
        "/document-emails/availability", token=token,
    ))
    assert mail["enabled"] is False, "External document mail must be disabled"

    c0, products0, i0, d0, m0 = snapshot("baseline", token)
    assert c0 == [] and products0 == [] and i0 == [], "Expected empty disposable databases"
    assert [d0["customers"], d0["catalogue"], d0["pending"], d0["monthly_sales"]] == [0, 0, 0, None]
    customer = request("/customers", method="POST", expected=201, token=token, body={
        "name": "Cliente QA conciliacion", "rut": "4-3", "email": "dashboard-fixture@example.test",
    })
    c1, _, i1, d1, m1 = snapshot("customer_created", token)
    assert [row["id"] for row in c1] == [customer["id"]] and i1 == []
    seed_product()
    _, products1, _, d_products, m_products = snapshot("catalogue_seeded", token)
    assert [row["sku"] for row in products1] == ["DASHBOARD-QA-1"]
    invoice = request("/invoices", method="POST", expected=201, token=token, body={
        "customerId": customer["id"], "total": AMOUNT,
    })
    _, _, i2, d2, m2 = snapshot("invoice_pending", token)
    assert len(i2) == 1 and i2[0]["id"] == invoice["id"] and i2[0]["customerId"] == customer["id"]
    assert i2[0]["paymentStatus"] == "Pendiente" and m2["pending"] == 1
    assert Decimal(m2["issued_total"]) == AMOUNT and Decimal(m2["paid_total"]) == 0

    request(f"/invoices/{invoice['id']}/payment-status", method="PUT", token=token,
            body={"paymentStatus": "Pagada"})
    _, _, i3, d3, m3 = snapshot("invoice_paid", token)
    assert len(i3) == 1 and i3[0]["id"] == invoice["id"] and i3[0]["paymentStatus"] == "Pagada"
    assert m3["pending"] == 0 and Decimal(m3["paid_total"]) == AMOUNT

    # Unverified sales semantics cannot be substituted with either amount, even in this fixture.
    findings = {
        "customer_count_after_create": d1["customers"] == m1["customers"] == 1,
        "catalogue_count_from_owning_source": d_products["catalogue"] == m_products["catalogue"] == 1,
        "pending_count_after_invoice": d2["pending"] == m2["pending"] == 1,
        "pending_count_after_payment": d3["pending"] == m3["pending"] == 0,
        "collected_only_after_registered_payment":
            all(sample["collected"] == 0 and sample["paid_undated"] == 0 for sample in (d0, d1, d_products, d2))
            and d3["collected"] == AMOUNT and d3["paid_undated"] == 0,
        "monthly_sales_explicitly_unavailable": all(
            sample["monthly_sales"] is None for sample in (d0, d1, d_products, d2, d3)
        ),
    }
    result = "MATCHED" if all(findings.values()) else "MISMATCH"
    print("DASHBOARD_RECONCILIATION_RESULT " + json.dumps(
        {"status": result, "checks": findings}, sort_keys=True,
    ), flush=True)
    assert result == "MATCHED", "An authoritative dashboard KPI did not reconcile"
    check_collections_boundaries(token, invoice, customer)
    check_billing_unavailable(token)


if __name__ == "__main__":
    main()
