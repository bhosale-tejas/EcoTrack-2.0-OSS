"""Probe each documented operation on the disposable local stack without credentials."""
from collections import Counter
import json
from pathlib import Path
import re
from uuid import uuid4

from playwright.sync_api import sync_playwright

paths = json.loads(Path("contracts/rest/openapi.json").read_text())["paths"]
expected = {"session": {401}, "public": {400, 422}, "signature": {400, 401, 403}}
counts = Counter()
failures = []
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path="/usr/bin/chromium")
    page = browser.new_page()
    page.goto("http://localhost:5173/")
    csrf = page.evaluate("async () => (await fetch('/api/csrf')).json()")
    for route, methods in paths.items():
        for verb, operation in methods.items():
            method = verb.upper()
            url = re.sub(r"\{[^}]+\}", str(uuid4()), route)
            status = page.evaluate(
                """async ([url,method,csrf]) => {
                    const headers = {[csrf.header]:csrf.token,
                        'Content-Type':'application/json','Idempotency-Key':crypto.randomUUID()}
                    const body = method === 'GET' ? undefined : '{}'
                    const response = await fetch(url,{method,headers,body,redirect:'error'})
                    return response.status
                }""",
                [url, method, csrf],
            )
            security = operation["security"]
            kind = next(iter(security[0])) if security else "public"
            counts[kind, status] += 1
            if status not in expected[kind]:
                failures.append((method, route, status))
    browser.close()
print(sum(counts.values()), "operations", dict(counts))
if failures:
    raise SystemExit(str(failures))
