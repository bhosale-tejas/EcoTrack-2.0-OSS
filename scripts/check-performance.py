"""Bounded authenticated loopback probes. Redis pause requires a disposable local stack."""

import math, os, runpy, subprocess, sys, time
from playwright.sync_api import sync_playwright

if not __debug__:
    sys.exit("Assertions required")
iam = runpy.run_path("scripts/check-identity.py")


def batch(page, n):
    return page.evaluate(
        """n=>Promise.all(Array.from({length:n},async()=>{
        const t=performance.now()
        try {
            const r=await fetch('/api/v1/commerce/wishlist',{signal:AbortSignal.timeout(10000)})
            const data=await r.json().catch(()=>({}))
            return [r.status,Math.round(performance.now()-t),Array.isArray(data.items),data.code==="SESSION_UNAVAILABLE" && data.correlationId===r.headers.get("X-Correlation-ID")]
        } catch {return [0,Math.round(performance.now()-t),false,false]}
    }))""",
        n,
    )


def load(page):
    for width in (1, 4, 8, 12):
        rows = [row for _ in range(3) for row in batch(page, width)]
        times = sorted(x[1] for x in rows)
        print(
            width,
            len(rows),
            "errors",
            sum(s != 200 or not ok for s, _, ok, _ in rows),
            "503",
            sum(s == 503 for s, _, _, _ in rows),
            "p50 p95 max",
            *[times[math.ceil(len(times) * q) - 1] for q in (0.5, 0.95, 1)]
        )
        time.sleep(1)


def redis(page):
    assert batch(page, 1)[0][2]
    # This expires server-side even if the test process exits.
    assert (
        subprocess.check_output(
            [
                "docker",
                "exec",
                "-e",
                "REDISCLI_AUTH",
                "eco11-redis-1",
                "redis-cli",
                "CLIENT",
                "PAUSE",
                "6000",
                "ALL",
            ],
            text=True,
            timeout=5,
        ).strip()
        == "OK"
    )
    start = time.monotonic()
    result = batch(page, 1)[0]
    print("during pause", result)
    time.sleep(max(0, 6.25 - (time.monotonic() - start)))
    after = batch(page, 1)[0]
    print(
        "same session after pause",
        after,
        "elapsed seconds",
        round(time.monotonic() - start, 2),
    )
    assert after[0] == 200 and after[2]
    assert result[0] == 503 and not result[2] and result[1] < 5000 and result[3]


with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path="/usr/bin/chromium")
    page = browser.new_page()
    iam["login"](
        page, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"]
    )
    iam["call"](page, "session/role", dict(role="CITIZEN"), method="PUT")
    {"load": load, "pause-local-redis": redis}[sys.argv[1]](page)
    browser.close()
