import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from urllib.error import HTTPError
from urllib.request import ProxyHandler
import audit_appdte_contract as audit


class Response(io.BytesIO):
    status = 200

    def geturl(self):
        return audit.ENDPOINT


class TestAudit(unittest.TestCase):
    def fixture(self):
        return json.dumps({
            "openapi": "3.0.3", "info": {"version": "1.0.0", "description": "SECRET-DESCRIPTION"},
            "servers": [{"url": "https://user:SECRET-PASSWORD@localhost:8090/path?token=SECRET-TOKEN"}],
            "security": [{"Bearer": []}],
            "components": {"schemas": {
                "Request": {"type": "object", "properties": {
                    "reference": {"type": "string", "example": "SECRET-REFERENCE"},
                    "password": {"type": "string", "default": "SECRET-PASSWORD"}},
                    "required": ["reference"]}}},
            "paths": {"/api/login": {"post": {"description": "SECRET-DESCRIPTION", "responses": {"200": {}}}},
                      "/api/sendDTE": {"post": {"requestBody": {"required": True,
                          "content": {"application/json": {"schema": {"$ref": "#/components/schemas/Request"}}}},
                          "responses": {"200": {"content": {"application/json": {"schema": {"type": "object"}}}}}}},
                      "/api/getDTE/": {"post": {"responses": {"200": {}}}},
                      "/api/unknown": {"get": {"description": "SECRET-DESCRIPTION"}},
                      "/api/sendBOLETA": {"post": {"requestBody": {"content": {"application/json": {
                          "schema": {"$ref": "https://example.test/schema.json"}}}}, "responses": {}}}}
        }).encode()

    def test_inventory_and_no_example_values(self):
        result = audit.summarize(self.fixture())
        out = json.dumps(result, ensure_ascii=False)
        self.assertNotIn("SECRET-", out)
        self.assertNotIn("example.test", out)
        self.assertEqual(result["notFoundByDocumentedName"], ["trackingdte"])
        send = next(operation for operation in result["operations"] if operation["operation"] == "senddte")
        self.assertEqual((send["method"], send["path"]), ("POST", "/api/sendDTE"))
        self.assertTrue(send["securityDeclared"])
        fields = send["request"]["application/json"]["fields"]
        self.assertEqual(next(f for f in fields if f["name"] == "reference")["required"], True)
        self.assertEqual(result["documentedServerOrigins"][0]["port"], 8090)
        self.assertNotIn("unknown", [op["operation"] for op in result["operations"]])

    def test_fixed_get_proxy_disabled_and_redirects_rejected(self):
        with patch.object(audit, "build_opener") as build:
            build.return_value.open.return_value = Response(self.fixture())
            audit.load_spec()
            proxy, redirect = build.call_args.args
            self.assertIsInstance(proxy, ProxyHandler)
            self.assertEqual(proxy.proxies, {})
            self.assertIsNone(redirect.redirect_request(None, None, 302, "", {}, "https://example.test/"))
            request = build.return_value.open.call_args.args[0]
            self.assertEqual(request.full_url, audit.ENDPOINT)
            self.assertEqual(request.get_method(), "GET")
            self.assertIsNone(request.get_header("Authorization"))
            build.return_value.open.side_effect = HTTPError(audit.ENDPOINT, 302, "redirect", {}, None)
            with self.assertRaises(HTTPError):
                audit.load_spec()
        self.assertRaises(ValueError, audit.summarize, b'{"paths":{}}')

    def test_bounded_local_file(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "spec.json"
            path.write_bytes(self.fixture())
            self.assertEqual(audit.load_spec(path), self.fixture())
            path.write_bytes(b"x" * (audit.LIMIT + 1))
            self.assertRaises(ValueError, audit.load_spec, path)


if __name__ == "__main__":
    unittest.main()
