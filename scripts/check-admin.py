"""Run against an isolated local stack with the synthetic Analytics operator."""

import json, os, re, secrets, uuid, runpy
import jsonschema
from playwright.sync_api import sync_playwright

iam = runpy.run_path("scripts/check-identity.py")
login, call, code = map(iam.get, ["login", "call", "code"])


fetch = """async ([paths,method,data,key])=>{
 const c=await(await fetch('/api/csrf')).json()
 return Promise.all(paths.map(async path=>{
 const headers={[c.header]:c.token,'Idempotency-Key':key||crypto.randomUUID()}
 let body
 if(data!==null){headers['Content-Type']='application/json';body=JSON.stringify(data)}
 const r=await fetch('/api/v1/'+path,{method,headers,body})
 return [r.status,await r.text()]
 }))
}"""
tested = set()


def api(page, path, data=None, status=200, method=None, key=None):
    m = method or ("POST" if data is not None else "GET")
    actual, raw = page.evaluate(fetch, [[path], m, data, key])[0]
    assert actual == status, (path, actual, status, raw[:150])
    if actual >= 400:
        return
    route = re.sub(
        r"[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}", "{id}", path.split("?")[0]
    )
    op = iam["SPEC"]["paths"]["/api/v1/" + route][m.lower()]
    if data is not None:
        jsonschema.validate(
            data, op["requestBody"]["content"]["application/json"]["schema"]
        )
    result = json.loads(raw)
    schema = op["responses"][str(status)]["content"]["application/json"]["schema"]
    jsonschema.validate(result, schema, format_checker=jsonschema.FormatChecker())
    tested.add(op["operationId"])
    return result


def user(browser, delegated=False):
    p = browser.new_page()
    p.goto(iam["BASE"])
    email = str(uuid.uuid4()) + "@example.test"
    password = secrets.token_urlsafe(28)
    call(p, "registrations", dict(email=email, password=password))
    call(p, "verifications", dict(token=code(email, "VERIFY")))
    login(p, email, password)
    return (p,email,password) if delegated else p


import datetime, time


def nullable(o):
    if isinstance(o, dict):
        if o.pop("nullable", False):
            o["type"] = [o["type"], "null"]
        for v in o.values():
            nullable(v)
    elif isinstance(o, list):
        for v in o:
            nullable(v)


nullable(iam["SPEC"]["paths"])
import csv, io
from decimal import Decimal


def run(browser):
    admin = browser.new_page()
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    call(admin, "session/role", dict(role="ADMIN"), method="PUT")
    operator, operator_email, operator_password = user(browser, delegated=True)
    uid = call(operator, "accounts/me")["accountId"]
    base = "admin-analytics/"
    today = datetime.datetime.now(datetime.timezone.utc).date().isoformat()
    today = datetime.date.fromisoformat(os.getenv("REPORT_DAY", today)).isoformat()
    filters = {"from": today, "to": today, "filter": ""}
    suffix = "?from=" + today + "&to=" + today
    civic = base + "analytics/hotspots" + suffix
    api(operator, civic, status=403)
    call(
        admin,
        "administrators",
        dict(accountId=uid, reason="Synthetic operations admin"),
    )

    def rights(perms):
        call(
            admin,
            "accounts/" + uid + "/permissions",
            dict(permissions=perms, reason="Synthetic isolation"),
            method="PUT",
        )

    try:
        rights(["analytics.civic", "analytics.export"])
        iam["enroll_fixture"](operator, operator_email, operator_password)
        api(operator, "commerce/reconciliation", status=403)
        api(operator, "commerce/configuration", status=403)
        api(operator, base + "analytics/captures" + suffix, status=403)
        api(operator, "identity/directory", status=403)
        api(operator, base + "configuration", status=403)
        api(operator, civic)
        api(admin, "identity/directory?role=WORKER")
        # Probe each owner operation with an operations-only ADMIN. Incomplete requests
        # cannot mutate data even if a guard regresses. Authorization precedes use.
        denied = {
            "ecomate": (
                "GET management",
                "POST knowledge",
                "POST prompts",
                "POST evaluations",
            ),
            "community": (
                "GET articles",
                "POST articles",
                "GET reports",
                "POST reports/{id}/decisions",
                "GET configuration",
            ),
            "notification": (
                "GET management",
                "GET deliveries",
                "POST templates",
                "POST broadcasts",
            ),
            "reward": (
                "GET management",
                "POST rewards",
                "POST redemptions/{id}/fulfillment",
                "POST fraud-reviews",
                "POST wallet/adjustments",
            ),
        }
        for domain, routes in denied.items():
            for route in (
                *routes,
                "PUT configuration/{id}",
                "GET configuration/history",
            ):
                method, path = route.split()
                api(
                    operator,
                    domain + "/" + path.format(id=uuid.uuid4()),
                    (
                        None
                        if method == "GET"
                        else {
                            "configuration/{id}": {"revision": 1},
                            "articles": {"draft": True},
                            "rewards": {"stock": 0, "points": 0, "funding": 0},
                            "wallet/adjustments": {"points": 0},
                        }.get(path, {})
                    ),
                    403,
                    method,
                )
        print("26 owner operation denials passed")
        if os.getenv("OWNER_HISTORY"):
            for owner in [
                "ecomate",
                "community",
                "notification",
                "reward",
                "carbon",
                "civic",
            ]:
                path = owner + "/configuration/history"
                api(operator, path, status=403)
                prior = api(admin, path)["history"]
                if owner in ("civic", "carbon"):
                    continue
                data = api(
                    admin,
                    owner
                    + ("/configuration" if owner == "community" else "/management"),
                )
                if owner == "ecomate":
                    settings = dict(dailyLimit=data["dailyLimit"])
                    data["id"] = data["configId"]
                elif owner == "reward":
                    data = data["policy"]
                    settings = {
                        k: v for k, v in data.items() if k not in ("revision", "id")
                    }
                elif owner == "notification":
                    settings = dict(minutes=list(map(int, data["minutes"].split(","))))
                else:
                    settings = dict(keyword=data["keyword"])
                url = owner + "/configuration/" + data["id"]
                change = dict(
                    revision=data["revision"] + 1,
                    settings=settings,
                    reason="LOCAL_TEST",
                )
                api(operator, url, change, 403, "PUT")
                api(admin, url, change, method="PUT")
                history = api(admin, path)["history"]
                assert history[0]["revision"] == change["revision"] and history != prior
                print(owner, "audit passed")
        for domain, field in [
            ("identity", "minimumLength"),
            ("commerce", "commissionBps"),
            ("admin-analytics", "expiryMinutes"),
        ]:
            path = domain + "/configuration"
            policy = api(admin, path)
            url = path + "/" + policy["id"]
            change = dict(
                revision=policy["revision"] + 1,
                settings={field: policy["value"]},
                reason="LOCAL_TEST",
            )
            api(operator, url, change, 403, "PUT")
            api(admin, url, dict(change, reason=""), 400, "PUT")
            api(admin, url, dict(change, settings={field: -1}), 400, "PUT")
            key = str(uuid.uuid4())
            for _ in range(2):
                assert (
                    api(admin, url, change, method="PUT", key=key)["revision"]
                    == change["revision"]
                )
            audit = api(admin, path)["history"][0]
            assert (
                audit["reason"] == "LOCAL_TEST"
                and str(audit["before"]) == str(audit["after"])
                and audit["actor"] == call(admin, "accounts/me")["accountId"]
            )
        print("three policy histories, invalid settings and idempotency passed")
        for name in [
            "hotspots",
            "performance",
            "trends",
            "assignments",
            "escalations",
            "captures",
            "grants",
            "redemptions",
        ]:
            report = api(admin, base + "analytics/" + name + suffix)
            print(name, report["total"], report["amount"])
            assert not report["freshness"]["stale"]
            if name in ["hotspots", "captures", "performance"]:
                assert report["total"] > 0
                if name == "hotspots":
                    filters["filter"] = report["items"][0]["region"]
                    report = api(admin, civic + "&filter=" + filters["filter"])
                body = dict(
                    reportId=report["reportId"],
                    filters=filters.copy(),
                    fingerprint=report["fingerprint"],
                )
                api(admin, base + "exports", dict(body, fingerprint="old"), 409)
                if name == "captures":
                    api(operator, base + "exports", body, 403)
                job = api(admin, base + "exports", body, 202)["exportId"]
                path = base + "exports/" + job
                api(operator, path, status=404)
                api(operator, path + "/download", status=404)
                assert api(admin, path)["status"] == "READY"
                code, raw = admin.evaluate(
                    fetch, [[path + "/download"], "GET", None, None]
                )[0]
                rows = list(csv.DictReader(io.StringIO(raw)))
                assert (
                    code == 200
                    and sum(int(x["count"]) for x in rows) == report["total"]
                )
                assert all(
                    k not in raw
                    for k in [
                        "@",
                        "latitude",
                        "longitude",
                        uid,
                        "password",
                        "token",
                        "address",
                    ]
                )
                if name == "captures":
                    assert sum(Decimal(x["captured_inr"]) for x in rows) == Decimal(
                        report["amount"]
                    )
                if name == "hotspots":
                    assert all(x["synthetic_bucket"] == filters["filter"] for x in rows)
                filters["filter"] = ""
        api(admin, base + "analytics/trends?from=2000-01-01&to=" + today, status=400)
        print(
            "filtered exports, scoped download, invalid ranges, privacy passed",
            len(tested),
        )
        if os.getenv("ADMIN_UI"):
            admin.goto(iam["BASE"] + "/admin")
            panel = admin.get_by_role("region", name="Administration and analytics")
            panel.get_by_role("button", name="Run report").click()
            panel.get_by_role("button", name="Export CSV").wait_for()
            with admin.expect_download() as output:
                panel.get_by_role("button", name="Export CSV").click()
            assert output.value.suggested_filename.endswith(".csv")
            panel.get_by_role("button", name="Account directory").click()
            panel.get_by_text("Account access", exact=True).wait_for()
            print("rendered admin report, CSV and directory passed")
    finally:
        rights([])


with sync_playwright() as pw:
    run(pw.chromium.launch(executable_path="/usr/bin/chromium", headless=True))
