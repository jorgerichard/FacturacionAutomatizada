"""Read and compare BusinessFlow dashboard and operational API KPIs in the disposable CI stack."""

import json
import os
import time
import urllib.error
import urllib.request
from decimal import Decimal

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
    invoices = request("/invoices", token=token)
    dashboard = request("/dashboard", token=token)
    reported = {
        "customers": dashboard["customersCount"],
        "pending": dashboard["pendingInvoicesCount"],
        "monthly_sales": str(dashboard["monthlySales"]),
    }
    paid = [invoice for invoice in invoices if invoice["paymentStatus"] == "Pagada"]
    issued_total = sum((Decimal(str(invoice["total"])) for invoice in invoices), Decimal(0))
    paid_total = sum((Decimal(str(invoice["total"])) for invoice in paid), Decimal(0))
    operational = {
        "customers": len(customers),
        "pending": sum(invoice["paymentStatus"] != "Pagada" for invoice in invoices),
        "issued_total": str(issued_total),
        "paid_total": str(paid_total),
    }
    print("DASHBOARD_RECONCILIATION " + json.dumps({
        "stage": stage, "displayed": reported, "operational": operational,
    }, sort_keys=True), flush=True)
    return customers, invoices, reported, operational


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
    for path in ("/customers", "/invoices", "/dashboard"):
        until_ready(path, lambda p=path: request(p, token=token))
    mail = until_ready("document mail opt-in status", lambda: request(
        "/document-emails/availability", token=token,
    ))
    assert mail["enabled"] is False, "External document mail must be disabled"

    c0, i0, d0, m0 = snapshot("baseline", token)
    assert c0 == [] and i0 == [], "Expected empty disposable Customer and Billing databases"
    customer = request("/customers", method="POST", expected=201, token=token, body={
        "name": "Cliente QA conciliacion", "rut": "4-3", "email": "dashboard-fixture@example.test",
    })
    c1, i1, d1, m1 = snapshot("customer_created", token)
    assert [row["id"] for row in c1] == [customer["id"]] and i1 == []
    invoice = request("/invoices", method="POST", expected=201, token=token, body={
        "customerId": customer["id"], "total": AMOUNT,
    })
    _, i2, d2, m2 = snapshot("invoice_pending", token)
    assert len(i2) == 1 and i2[0]["id"] == invoice["id"] and i2[0]["customerId"] == customer["id"]
    assert i2[0]["paymentStatus"] == "Pendiente" and m2["pending"] == 1
    assert Decimal(m2["issued_total"]) == AMOUNT and Decimal(m2["paid_total"]) == 0

    request(f"/invoices/{invoice['id']}/payment-status", method="PUT", token=token,
            body={"paymentStatus": "Pagada"})
    _, i3, d3, m3 = snapshot("invoice_paid", token)
    assert len(i3) == 1 and i3[0]["id"] == invoice["id"] and i3[0]["paymentStatus"] == "Pagada"
    assert m3["pending"] == 0 and Decimal(m3["paid_total"]) == AMOUNT

    # Sales semantics are not defined by this check. In this isolated one-invoice same-run
    # dataset, issued and paid totals coincide only at the final checkpoint.
    findings = {
        "customer_count_after_create": d1["customers"] == m1["customers"],
        "pending_count_after_invoice": d2["pending"] == m2["pending"],
        "pending_count_after_payment": d3["pending"] == m3["pending"],
        "sales_after_payment_matches_same_run_single_invoice": (
            Decimal(d3["monthly_sales"]) == Decimal(m3["paid_total"])
        ),
    }
    result = "MATCHED" if all(findings.values()) else "MISMATCH"
    print("DASHBOARD_RECONCILIATION_RESULT " + json.dumps(
        {"status": result, "checks": findings}, sort_keys=True,
    ), flush=True)
    if result == "MISMATCH":
        print("::warning title=BusinessFlow dashboard::Operational and dashboard indicators did not reconcile")
    # The job diagnoses the difference. A passing job is not an assertion that the metrics reconcile.


if __name__ == "__main__":
    main()
