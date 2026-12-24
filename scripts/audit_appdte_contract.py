#!/usr/bin/env python3
"""Read-only local AppDTE OpenAPI inventory. Never requests login or emission."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener

ENDPOINT = "http://127.0.0.1:8095/api/docs/openapi.json"
LIMIT = 2 * 1024 * 1024
OPERATIONS = {"login", "senddte", "sendboleta", "getdte", "trackingdte"}
METHODS = {"get", "post", "put", "delete", "patch", "head", "options"}
SAFE_NAME = re.compile(r"^[A-Za-z_][A-Za-z_0-9.-]{0,79}$")
SAFE_PATH = re.compile(r"^/(?:[A-Za-z0-9_.{}-]+/)*[A-Za-z0-9_.{}-]+/?$")
SAFE_MEDIA = re.compile(r"^[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+$")
SAFE_VERSION = re.compile(r"^[0-9][0-9A-Za-z.+-]{0,39}$")
SAFE_HOST = re.compile(r"^[a-zA-Z0-9.:-]{1,253}$")
TYPES = {"object", "array", "string", "integer", "number", "boolean", "null"}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def load_spec(file=None):
    if file is not None:
        with Path(file).open("rb") as stream:
            raw = stream.read(LIMIT + 1)
    else:
        # Fixed origin, no environment proxies, no redirect, no auth header.
        opener = build_opener(ProxyHandler({}), NoRedirect())
        with opener.open(Request(ENDPOINT, method="GET", headers={"Accept": "application/json"}),
                         timeout=5) as response:
            if response.status != 200 or response.geturl() != ENDPOINT:
                raise ValueError("Unexpected OpenAPI response")
            raw = response.read(LIMIT + 1)
    if len(raw) > LIMIT:
        raise ValueError("OpenAPI document exceeds size limit")
    return raw


def resolved(spec, value):
    # Resolve only local JSON pointers, never external references or recursive loops.
    seen = set()
    for _ in range(6):
        if not isinstance(value, dict):
            return {}
        ref = value.get("$ref")
        if ref is None:
            return value
        if not isinstance(ref, str) or not ref.startswith("#/components/") or ref in seen:
            return {}
        seen.add(ref)
        target = spec
        for part in ref[2:].split("/"):
            if not isinstance(target, dict):
                return {}
            target = target.get(part.replace("~1", "/").replace("~0", "~"))
        value = target
    return {}


def schema_shape(spec, value, depth=0, budget=None):
    budget = [400] if budget is None else budget
    if budget[0] <= 0:
        return {"shapeBudgetExhausted": True}
    budget[0] -= 1
    schema = resolved(spec, value)
    if not schema or depth > 3:
        return {"unresolvedOrDepthLimited": True}
    shape = {}
    if isinstance(schema.get("type"), str) and schema["type"] in TYPES:
        shape["type"] = schema["type"]
    properties = schema.get("properties")
    if isinstance(properties, dict):
        required = schema.get("required", [])
        if not isinstance(required, list):
            required = []
        fields = [{"name": key, "required": key in required,
                   "schema": schema_shape(spec, sub, depth + 1, budget)}
                  for key, sub in sorted(properties.items())[:50] if SAFE_NAME.fullmatch(key)]
        shape["fields"] = fields
        if len(fields) != len(properties):
            shape["fieldsOmitted"] = len(properties) - len(fields)
    if "items" in schema:
        shape["items"] = schema_shape(spec, schema["items"], depth + 1, budget)
    if any(k in schema for k in ("allOf", "oneOf", "anyOf")):
        shape["compositionRequiresReview"] = True
    return shape


def content_shape(spec, content):
    if not isinstance(content, dict):
        return {}
    return {media: schema_shape(spec, definition.get("schema", {}))
            for media, definition in sorted(content.items())[:5]
            if SAFE_MEDIA.fullmatch(media) and isinstance(definition, dict)}


def origins(servers):
    result = []
    if isinstance(servers, list):
        for entry in servers[:10]:
            if not isinstance(entry, dict) or not isinstance(entry.get("url"), str):
                continue
            try:
                parsed = urlsplit(entry["url"])
                host = parsed.hostname
                if parsed.scheme in ("http", "https") and host and SAFE_HOST.fullmatch(host):
                    result.append({"scheme": parsed.scheme, "host": host,
                                   "port": parsed.port, "loopback": host in ("127.0.0.1", "::1", "localhost")})
                else:
                    result.append({"origin": "relative-or-unresolved"})
            except ValueError:
                result.append({"origin": "unresolved"})
    return result


def summarize(raw):
    spec = json.loads(raw)
    if not isinstance(spec, dict) or not isinstance(spec.get("paths"), dict):
        raise ValueError("Not an OpenAPI paths object")
    raw_version = spec.get("openapi", "")
    if not isinstance(raw_version, str) or not re.fullmatch(r"3\.[0-9]+\.[0-9]+", raw_version):
        raise ValueError("Expected OpenAPI 3.x")
    info = spec.get("info", {})
    version = info.get("version", "") if isinstance(info, dict) else ""
    found = []
    matched = set()
    omitted_operations = 0
    paths = spec["paths"]
    for path, item in paths.items():
        if not SAFE_PATH.fullmatch(path) or not isinstance(item, dict):
            continue
        endpoint = path.rstrip("/").split("/")[-1].lower()
        if endpoint not in OPERATIONS:
            continue
        for method, operation in item.items():
            if method.lower() not in METHODS or not isinstance(operation, dict):
                continue
            matched.add(endpoint)
            if len(found) >= 30:
                omitted_operations += 1
                continue
            body = resolved(spec, operation.get("requestBody", {}))
            response_metadata = {}
            responses = operation.get("responses", {})
            if isinstance(responses, dict):
                for status, response in sorted(responses.items())[:20]:
                    if re.fullmatch(r"[1-5][0-9Xx]{2}|default", status):
                        response_metadata[status] = content_shape(spec, resolved(spec, response).get("content"))
            found.append({"operation": endpoint, "method": method.upper(), "path": path,
                          "securityDeclared": "security" in operation or "security" in spec,
                          "requestBodyRequired": body.get("required") is True,
                          "request": content_shape(spec, body.get("content")),
                          "responses": response_metadata,
                          "documentedServerOrigins": origins(operation.get("servers", item.get("servers", spec.get("servers", []))))})
    return {"sourceSha256": hashlib.sha256(raw).hexdigest(), "openapiVersion": raw_version,
            "apiVersion": version if isinstance(version, str) and SAFE_VERSION.fullmatch(version) else "unverified",
            "documentedServerOrigins": origins(spec.get("servers")),
            "operations": sorted(found, key=lambda op: (op["operation"], op["path"], op["method"])),
            "notFoundByDocumentedName": sorted(OPERATIONS - matched), "operationsOmitted": omitted_operations,
            "reviewRequired": ["missing names are not proof of unsupported capabilities",
                               "documented API server origins do not identify outgoing SII environments",
                               "contract does not establish safe re-submission after an uncertain outcome"],
            "networkScope": "read-only OpenAPI; no provider or tax authority emission"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--file", help="Inspect a local exported OpenAPI JSON instead of localhost GET")
    args = parser.parse_args()
    try:
        result = summarize(load_spec(args.file))
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0
    except HTTPError as failure:
        print(f"OpenAPI HTTP {failure.code}; no other destination was requested.", file=sys.stderr)
    except (URLError, OSError, ValueError, TypeError, RecursionError):
        print("OpenAPI cannot be read as a bounded local JSON document; no submission attempted.", file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
