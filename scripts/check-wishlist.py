"""Authenticated local diagnostic. Report failures without retrying or logging payloads."""

import os, runpy
from playwright.sync_api import sync_playwright

iam = runpy.run_path("scripts/check-identity.py")
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path="/usr/bin/chromium")
    page = browser.new_page()
    iam["login"](
        page, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"]
    )
    iam["call"](page, "session/role", dict(role="CITIZEN"), method="PUT")
    for count in (1, 4, 8):
        rows = page.evaluate(
            """count=>Promise.all(Array.from({length:count},async()=>{
            const t=performance.now()
            const r=await fetch('/api/v1/commerce/wishlist')
            const body=await r.json()
            return [r.status,Math.round(performance.now()-t),body.correlationId||'',Array.isArray(body.items)]
        }))""",
            count,
        )
        print(count, "reads, maximum ms", max(x[1] for x in rows))
        for status, elapsed, correlation, items in rows:
            assert status == 200 and items, (status, elapsed, correlation)
    browser.close()
