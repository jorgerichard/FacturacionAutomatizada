"""Called only by the separately approved Resend staging workflow."""
import json
import os
import time
import urllib.error
import urllib.request

API = "http://127.0.0.1:8090/api"
mailbox = os.environ["RESEND_STAGING_RECIPIENT"].strip()
assert os.environ["GITHUB_ACTIONS"] == "true"


def http(path, *, data=None, token=None):
    headers = {"Content-Type": "application/json"} if data is not None else {}
    if token is not None:
        headers["Authorization"] = "Bearer " + token
    payload = json.dumps(data).encode() if data is not None else None
    req = urllib.request.Request(API + path, payload, headers)
    try:
        with urllib.request.urlopen(req, timeout=16) as res:
            return res.status, res.headers, res.read()
    except urllib.error.HTTPError as err:
        # Do not print the provider payload, addresses, credentials or request bodies.
        raise RuntimeError(f"Request failed: {path} HTTP {err.code}") from None


def api(path, **kwargs):
    return json.loads(http(path, **kwargs)[2])


deadline = time.monotonic() + 150
last_failure = None
while time.monotonic() < deadline:
    try:
        assert api("/document-emails/availability") == {"enabled": True}
        token = api("/auth/login", data={
            "username": os.environ["BUSINESSFLOW_SEED_ADMIN_USERNAME"],
            "password": os.environ["BUSINESSFLOW_SEED_ADMIN_PASSWORD"],
        })["token"]
        api("/customers", token=token)
        api("/invoices", token=token)
        break
    except (OSError, RuntimeError, AssertionError, KeyError) as err:
        last_failure = type(err).__name__
        time.sleep(2)
else:
    raise SystemExit(f"Synthetic test services did not become ready ({last_failure})")

customer = api("/customers", token=token, data={
    "name": "Cliente ficticio BusinessFlow", "rut": "1-9", "email": mailbox,
})
invoice = api("/invoices", token=token, data={"customerId": customer["id"], "total": 12000})
invoice_id = invoice["id"]
status, headers, pdf = http(f"/invoices/{invoice_id}/pdf", token=token)
assert status == 200 and headers.get_content_type() == "application/pdf" and pdf.startswith(b"%PDF-")
preview = api(f"/document-emails/factura/{invoice_id}/preview", token=token, data={})
assert preview["recipient"] == mailbox and preview["filename"].startswith("factura-")
# Send is intentionally never retried: a missing response does not prove rejection.
sent = api("/document-emails/send", token=token, data={"previewId": preview["previewId"]})
assert sent["status"] == "SMTP_ACCEPTED"
history = api(f"/document-emails/factura/{invoice_id}/history", token=token)
assert len(history) == 1 and history[0]["state"] == "SMTP_ACCEPTED"
print("SMTP accepted one synthetic BusinessFlow invoice. Verify receipt independently in the approved mailbox.")
