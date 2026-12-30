"""Check Java controller fixtures against OpenAPI."""
import json
from pathlib import Path

import jsonschema

root = Path(__file__).resolve().parents[1]
paths = json.loads((root / "contracts/rest/openapi.json").read_text(encoding="utf-8"))["paths"]
data = json.loads((root / "services/carbon-service/target/carbon-contract.json").read_text(encoding="utf-8"))
for name, route, method, request in [
    ("catalogue", "factors", "get", False),
    ("review", "configuration/{id}", "put", True),
    ("input", "activities", "post", True),
    ("draft", "activities", "get", False),
    ("submission", "assessments", "post", True),
    ("saved", "assessments", "post", False),
    ("history", "assessments", "get", False),
]:
    op = paths["/api/v1/carbon/" + route][method]
    body = op["requestBody"] if request else op["responses"]["200"]
    schema = body["content"]["application/json"]["schema"]
    cursor = schema.get("properties", {}).get("nextCursor", {})
    if cursor.get("nullable"):
        cursor["type"] = ["string", "null"]
    jsonschema.validate(data[name], schema, format_checker=jsonschema.FormatChecker())
print("Seven Carbon request and response samples passed OpenAPI checks")
