"""Run against an isolated local stack with the synthetic Carbon operator."""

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
 const r=await fetch('/api/v1/carbon/'+path,{method,headers,body})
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
    op = iam["SPEC"]["paths"]["/api/v1/carbon/" + route][m.lower()]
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
                "MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -N -uroot ecotrack_carbon",
            ],
            input=statement.encode(),
        )
        .decode()
        .strip()
    )


def run(browser):
    a = user(browser)
    b = user(browser)
    admin = browser.new_page()
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    call(admin, "session/role", {"role": "ADMIN"}, method="PUT")
    api(admin, "activities", status=403)
    assert (
        a.evaluate(
            "async ()=>(await fetch('/api/v1/carbon/activities',{method:'POST'})).status"
        )
        == 403
    )

    def entry(name="transport", unit="km", quantity=10, period="2001-02"):
        return dict(activity=name, unit=unit, quantity=quantity, period=period)

    for invalid in [
        entry(quantity=-1),
        entry(quantity=1e-10),
        entry(unit="kWh"),
        entry(period="2000-13"),
        entry(period="2999-01"),
        entry(name="other"),
    ]:
        api(a, "activities", invalid, 400)
    assert not api(a, "activities")["items"]
    factors = api(admin, "factors")["items"]
    current = next(f for f in factors if f["activity"] == "transport")
    rev = current["revision"]
    month = str(2010 + rev) + "-01"

    def monthly(period, quantity):
        ids = []
        for name, unit, value in [
            ("transport", "km", quantity),
            ("electricity", "kWh", 2),
            ("cooking", "kg LPG", 1),
            ("waste", "kg", 3),
            ("shopping", "INR", 100),
            ("food", "meal", 2),
        ]:
            ids.append(
                api(a, "activities", entry(name, unit, value, period))["entryId"]
            )
        return dict(assessmentId=str(uuid.uuid4()), region="IN", entryIds=ids)

    body = monthly("2001-02", 10)
    assert api(a, "activities", entry())["entryId"] == body["entryIds"][0]
    assert not api(b, "activities")["items"]
    api(b, "assessments", body, 404)
    api(a, "assessments", {**body, "entryIds": body["entryIds"] * 2}, 400)
    api(a, "assessments", {**body, "region": "XX"}, 400)
    key = str(uuid.uuid4())
    parallel = a.evaluate(fetch, [["assessments", "assessments"], "POST", body, key])
    assert [s for s, _ in parallel] == [200, 200] and json.loads(
        parallel[0][1]
    ) == json.loads(parallel[1][1])
    result = api(a, "assessments", body, key=key)
    assert result["co2e"] == 11.1, result
    assert api(a, "assessments", body, key=key) == result
    api(a, "assessments", body, 404)
    api(a, "activities", entry(), 409)
    ref = body["assessmentId"]
    path = "assessments/" + ref + "/"
    assert api(a, path + "eligibility")["eligible"]
    assert len(api(a, path + "recommendations")["items"]) == 3
    for tail in ("eligibility", "recommendations"):
        api(b, path + tail, status=404)
    what = dict(assessmentId=ref, changes={"transport": 0})
    api(b, "simulations", what, 404)
    api(a, "simulations", dict(assessmentId=ref, changes={"transport": -1}), 400)
    assert api(a, "simulations", what)["co2e"] == 9.6
    assert not api(b, "assessments")["items"]
    assert len(api(a, "assessments")["items"]) == 1
    print("All six units, totals, isolation, replay, simulation and eligibility passed")
    recent = monthly(month, 5)
    api(a, "assessments", recent)
    before = api(a, "assessments")["items"]
    assert before[0]["change"] < 0 and before[1]["co2e"] == 11.1
    config = "configuration/" + current["factorId"]
    update = dict(
        revision=rev + 1,
        reason="Reproducibility check",
        settings=dict(
            coefficient=0.2 + rev / 100,
            effective=month + "-01",
            source="test revision",
            methodology="km multiplied by fixture rate",
        ),
    )
    update["settings"]["coefficient"] = round(update["settings"]["coefficient"], 2)
    api(a, config, update, 403, "PUT")
    api(admin, config, update, method="PUT")
    api(admin, config, update, 409, "PUT")
    assert before == api(a, "assessments")["items"]
    api(b, "activities", entry(period=month))
    assert api(b, "activities")["items"][0]["factor"]["revision"] == rev + 1
    api(a, "goals", dict(target=7, deadline="2099-01-01T00:00:00Z"))
    assert api(a, "goals")["items"][0]["target"] == 7 and not api(b, "goals")["items"]
    for _ in range(15):
        count = sql(
            "SELECT COUNT(*) FROM outbox WHERE aggregate_ref=UNHEX(REPLACE('"
            + ref
            + "','-','')) AND event_type='Carbon.AssessmentEligible.v1' AND sent_at IS NOT NULL AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.data.assessmentId'))='"
            + ref
            + "'"
        )
        if count == "1":
            break
        time.sleep(1)
    assert count == "1", count
    assert (
        sql(
            "SELECT COUNT(*) FROM eligibility e JOIN assessment a ON a.id=e.assessment_id WHERE a.kind<>'ACTUAL'"
        )
        == "0"
    )
    print(
        len(tested),
        "operations, historical snapshots, comparison, goals and confirmed event passed",
    )
    a.set_viewport_size({"width": 390, "height": 844})
    a.goto(iam["BASE"] + "/citizen")
    ui = a.get_by_role("region", name="Carbon", exact=True)
    ui.get_by_text("Open Carbon").click()
    ui.get_by_label("Reporting month").fill("2002-02")
    ui.locator("form[name=activities] input[name=transport]").fill("20")
    ui.get_by_text("Save monthly draft").click()
    ui.get_by_text("Finalize saved draft").click()
    ui.get_by_text("Assessment finalized.").wait_for()
    record = next(r for r in api(a, "assessments")["items"] if r["period"] == "2002-02")
    assert not api(a, "assessments/" + record["assessmentId"] + "/eligibility")[
        "eligible"
    ]
    ui.get_by_role("combobox", name="Assessment", exact=True).select_option(
        record["assessmentId"]
    )
    ui.locator("form[name=simulation] input[name=transport]").fill("10")
    ui.get_by_text("Run simulation").click()
    ui.get_by_text("Scenario · 1.5 kg CO₂e", exact=False).wait_for()
    admin.goto(iam["BASE"] + "/admin")
    panel = admin.get_by_role("region", name="Carbon", exact=True)
    panel.get_by_text("Open Carbon").click()
    panel.get_by_text("Publish synthetic", exact=False).wait_for()
    panel.get_by_text("Synthetic · test revision", exact=False).first.wait_for()
    print(
        "Mobile monthly entry, history, incomplete period exclusion, scenario and factor panel passed"
    )


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path="/usr/bin/chromium", headless=True)
        run(browser)
        browser.close()
