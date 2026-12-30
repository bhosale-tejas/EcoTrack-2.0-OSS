"""Run against an isolated local stack with the synthetic Rewards operator."""

import json, os, re, secrets, uuid, runpy, subprocess, time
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
 const r=await fetch('/api/v1/reward/'+path,{method,headers,body})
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
    op = iam["SPEC"]["paths"]["/api/v1/reward/" + route][m.lower()]
    if data is not None and path != "files":
        jsonschema.validate(
            data, op["requestBody"]["content"]["application/json"]["schema"]
        )
    result = json.loads(raw)
    schema = op["responses"][str(status)]["content"]["application/json"]["schema"]
    if "nextCursor" in result and result["nextCursor"] is None:
        schema["properties"]["nextCursor"]["type"] = ["string", "null"]
    jsonschema.validate(result, schema, format_checker=jsonschema.FormatChecker())
    tested.add(op["operationId"])
    return result


def user(browser):
    p = browser.new_page()
    p.goto(iam["BASE"])
    email = str(uuid.uuid4()) + "@example.test"
    password = secrets.token_urlsafe(28)
    call(p, "registrations", dict(email=email, password=password))
    call(p, "verifications", dict(token=code(email, "VERIFY")))
    login(p, email, password)
    return p


def sql(statement):
    return (
        subprocess.check_output(
            [
                "docker",
                "exec",
                "-i",
                "eco11-mysql-1",
                "sh",
                "-c",
                "MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -N -uroot ecotrack_rewards",
            ],
            input=statement.encode(),
        )
        .decode()
        .strip()
    )


import base64
from datetime import datetime, timezone


def uid():
    return str(uuid.uuid4())


def fixture(citizen, complaint=None):
    cid = complaint or uid()
    return dict(
        eventId=uid(),
        aggregateId=cid,
        sequence=1,
        occurredAt=datetime.now(timezone.utc).isoformat(),
        type="Complaint.VerifiedClosed.v1",
        correlationId=uid(),
        data=dict(complaintId=cid, resolutionId=uid(), citizenId=citizen),
    )


def publish(events):
    payload = "".join(
        e["eventId"] + " " + base64.b64encode(json.dumps(e).encode()).decode() + "\n"
        for e in events
    )
    subprocess.run(
        ["java", "-cp", os.environ["CP9"], "RewardFixtures", "civic"],
        input=payload.encode(),
        check=True,
    )


def until(check):
    for _ in range(40):
        if check():
            return
        time.sleep(1)
    raise AssertionError("Expected delivery did not arrive")


def run(browser):
    a = user(browser)
    b = user(browser)
    admin = browser.new_page()
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    call(admin, "session/role", dict(role="ADMIN"), method="PUT")
    api(a, "management", status=403)
    api(admin, "wallet", status=403)
    ca = call(a, "accounts/me")["accountId"]
    cb = call(b, "accounts/me")["accountId"]
    event = fixture(ca)
    unknown = fixture(uid())
    publish(
        [event, event, fixture(ca, event["aggregateId"]), unknown]
        + [fixture(ca) for _ in range(5)]
        + [fixture(cb)]
    )
    until(lambda: api(b, "wallet")["xp"] == 50)
    wallet = api(a, "wallet")
    assert wallet["balance"] == 50 and wallet["xp"] == 300 and wallet["streak"] == 1
    assert (
        sql(
            "select outcome from inbox where event_id=unhex('"
            + unknown["eventId"].replace("-", "")
            + "')"
        )
        == "INELIGIBLE"
    )
    assert len(api(a, "wallet/entries")["items"]) == 6
    assert all(x["earned"] for x in api(a, "achievements")["items"])

    def board():
        return [r["displayName"] for r in api(b, "leaderboard")["items"]]

    assert wallet["alias"] not in board()
    api(a, "privacy", {"listed": True}, method="PUT")
    assert wallet["alias"] in board() and ca not in str(board())
    api(a, "privacy", {"listed": False}, method="PUT")
    assert wallet["alias"] not in board()
    reveal = "coupons/" + wallet["coupons"][0]["couponId"] + "/reveal"
    api(b, reveal, status=409, method="POST")
    api(a, reveal, {"rewardId": uid()}, 400)
    assert api(a, reveal, method="POST")["code"].startswith("DEMO-")
    api(a, reveal, status=409, method="POST")
    print(
        "Identity eligibility, duplicates, reclosure, daily limit, leaderboard, achievements and one-time reveal passed"
    )

    def listing(stock, funding, points=10):
        offer = dict(
            title="Local " + uid()[:8],
            points=points,
            stock=stock,
            funding=funding,
            expires="2099-01-01T00:00:00Z",
            reason="Integration test",
        )
        return dict(rewardId=api(admin, "rewards", offer)["rewardId"], quantity=1)

    for bad in [listing(1, 0), listing(0, 1)]:
        api(a, "redemptions", bad, 409)
    item = listing(2, 2)
    api(a, "redemptions", {**item, "cost": 0}, 400)
    api(a, "rewards")

    def race(page, body):
        responses = page.evaluate(
            fetch, [["redemptions", "redemptions"], "POST", body, None]
        )
        assert sorted(r[0] for r in responses) == [200, 409], responses
        return next(json.loads(r[1])["redemptionId"] for r in responses if r[0] == 200)

    rid = race(b, item)
    assert api(b, "wallet")["balance"] == 0

    def settle(rid, decision, status=200):
        return api(
            admin,
            "redemptions/" + rid + "/fulfillment",
            dict(decision=decision, reason="Synthetic check"),
            status,
        )

    settle(rid, "REVERSE")
    settle(rid, "REVERSE", 409)
    assert api(b, "wallet")["balance"] == 10
    replay_key = uid()
    saved = api(b, "redemptions", item, key=replay_key)
    assert api(b, "redemptions", item, key=replay_key) == saved
    settle(saved["redemptionId"], "REVERSE")
    assert api(b, "wallet")["balance"] == 10
    limited = listing(1, 1)
    paid = race(a, limited)
    settle(paid, "CONFIRM")
    settle(paid, "REVERSE", 409)
    assert api(a, "wallet")["balance"] == 40
    print(
        "Unfunded and unavailable offers, competing wallet and inventory writes, reversal and confirmation passed"
    )
    management = api(admin, "management")
    wid = next(
        row["walletId"]
        for row in management["wallets"]
        if row["alias"] == wallet["alias"]
    )
    review = dict(walletId=wid, reason="Manual investigation")
    api(admin, "fraud-reviews", review)
    api(a, "redemptions", item, 409)
    api(admin, "fraud-reviews", {**review, "decision": "RELEASE"})
    correction = {**review, "points": -1}
    api(a, "wallet/adjustments", correction, 403)
    key = uid()
    assert api(admin, "wallet/adjustments", correction, key=key) == api(
        admin, "wallet/adjustments", correction, key=key
    )
    assert api(a, "wallet")["balance"] == 39
    p = management["policy"]
    pid = p.pop("id")
    rev = p.pop("revision")
    change = dict(revision=rev + 1, settings=p, reason="Policy version check")
    api(admin, "configuration/" + pid, change, method="PUT")
    api(admin, "configuration/" + pid, change, 409, "PUT")
    until(
        lambda: sql(
            "select count(*) from outbox where sent_at is not null and aggregate_ref=unhex('"
            + paid.replace("-", "")
            + "')"
        )
        == "1"
    )
    assert (
        sql(
            "SELECT COUNT(*) FROM wallet w WHERE balance<>(SELECT COALESCE(SUM(points),0) FROM ledger WHERE wallet_id=w.id) OR lifetime_xp<>(SELECT COALESCE(SUM(xp),0) FROM ledger WHERE wallet_id=w.id) OR balance<>(SELECT COALESCE(SUM(remaining),0) FROM lot JOIN ledger ON ledger_id=ledger.id WHERE wallet_id=w.id)"
        )
        == "0"
    )
    assert sql("SELECT COUNT(*) FROM reward_item WHERE stock<0 OR funding<0") == "0"
    print(
        len(tested),
        "Reward operations, fraud hold, correction replay, policy revisions and confirmed outbox passed",
    )
    a.set_viewport_size({"width": 390, "height": 844})
    a.goto(iam["BASE"] + "/citizen")
    panel = a.get_by_role("region", name="Rewards", exact=True)
    panel.get_by_text("Open rewards").click()
    panel.get_by_text("Lifetime XP", exact=True).wait_for()
    panel.get_by_text("Reveal free coupon", exact=False).first.click()
    panel.get_by_text("Free simulated coupon", exact=False).wait_for()
    panel.get_by_text("Join leaderboard").click()
    panel.get_by_text("Leave leaderboard").click()
    panel.get_by_text("Join leaderboard").wait_for()
    admin.goto(iam["BASE"] + "/admin")
    ops = admin.get_by_role("region", name="Rewards", exact=True)
    ops.get_by_text("Open rewards").click()
    ops.get_by_text("Record review", exact=True).wait_for()
    ops.get_by_text("Simulated inventory").wait_for()
    print("Citizen mobile reveal, privacy toggle and administrator dashboard passed")


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path="/usr/bin/chromium", headless=True)
        run(browser)
        browser.close()
