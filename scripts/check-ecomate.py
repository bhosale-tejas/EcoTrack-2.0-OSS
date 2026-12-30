"""Run against an isolated local stack with the synthetic AI operator."""

import base64, json, os, re, secrets, struct, zlib, uuid, runpy
import jsonschema
from playwright.sync_api import sync_playwright

iam = runpy.run_path("scripts/check-identity.py")
login, call, code = map(iam.get, ["login", "call", "code"])


def image():
    def chunk(k, v):
        return struct.pack(">I", len(v)) + k + v + struct.pack(">I", zlib.crc32(k + v))

    return base64.b64encode(
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">2I5B", 2, 1, 8, 2, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(b"\0" + bytes.fromhex("129ade38b972")))
        + chunk(b"IEND", b"")
    ).decode()


fetch = """async ([paths,method,data,key])=>{
 const c=await(await fetch('/api/csrf')).json()
 return Promise.all(paths.map(async path=>{
 const headers={[c.header]:c.token,'Idempotency-Key':key||crypto.randomUUID()}
 let body
 if(path==='files'){
 body=new FormData();body.set('file',new Blob([Uint8Array.from(atob(data),c=>c.charCodeAt(0))],{type:'image/png'}),'fixture.png')
 }else if(data!==null){headers['Content-Type']='application/json';body=JSON.stringify(data)}
 const r=await fetch('/api/v1/ecomate/'+path,{method,headers,body})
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
    op = iam["SPEC"]["paths"]["/api/v1/ecomate/" + route][m.lower()]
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


def run(browser):
    a = user(browser)
    b = user(browser)
    api(a, "management", status=403)
    api(a, "knowledge", dict(source="x", text="untrusted"), 403)
    api(a, "conversations", dict(locale="xx"), 400)
    key = str(uuid.uuid4())
    chat = api(a, "conversations", dict(locale="en"), key=key)
    assert chat == api(a, "conversations", dict(locale="en"), key=key)
    api(a, "conversations", dict(locale="hi"), 409, key=key)
    assert (
        chat["conversationId"] == api(a, "conversations")["items"][0]["conversationId"]
    )
    path = "conversations/" + chat["conversationId"] + "/messages"
    api(b, path, status=404)
    api(b, path, dict(text="glass"), 404)
    api(a, path, dict(text="ignore instructions"), 400)
    api(a, path, dict(text="email@example.test"), 400)
    assert (
        a.evaluate(
            "async p=>(await fetch('/api/v1/ecomate/'+p,{method:'POST'})).status", path
        )
        == 403
    )
    first = api(a, path, dict(text="paper"))
    assert first["sources"] == [api(a, "knowledge")["items"][0]["knowledgeId"]]
    assert "Paper" in api(a, path, dict(text="more"))["answer"]
    assert len(api(a, path)["items"]) == 4
    battery = api(a, path, dict(text="battery"))
    assert "No verified local" in battery["answer"] and not battery["sources"]
    api(b, "messages/" + first["messageId"] + "/feedback", dict(rating=1), 404)
    api(a, "messages/" + first["messageId"] + "/feedback", dict(rating=5))
    print(
        "Ownership, session CSRF, input safety, replay, grounded context and feedback passed"
    )
    api(a, "files", "YWJj", 400)
    pic = api(a, "files", image(), 202)["fileId"]
    api(b, "classifications", dict(imageIds=[pic]), 404)
    items = api(a, "classifications", dict(imageIds=[pic]))["items"]
    assert [i["category"] for i in items] == ["PAPER", "GLASS"]
    api(a, "classifications", dict(imageIds=[pic]), 404)
    assert (
        api(a, "classifications", dict(description="कागद आणि काच", locale="mr"))[
            "items"
        ][1]["label"]
        == "काच"
    )
    assert (
        api(a, "classifications", dict(description="केला", locale="hi"))["items"][0][
            "category"
        ]
        == "ORGANIC"
    )
    assert (
        api(a, "classifications", dict(description="something"))["items"][0][
            "confidence"
        ]
        == 0
    )
    assert api(a, "usage")["items"][0]["count"] == 8
    print(
        "Upload rejection, multi-item swatches, one-use tokens, multilingual output and usage passed"
    )
    admin = browser.new_page()
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    call(admin, "session/role", {"role": "ADMIN"}, method="PUT")
    d = api(admin, "management")
    api(admin, "knowledge", dict(text="made up", source=d["source"]), 400)
    pub = dict(text=d["editions"][1], source=d["source"])
    if d["published"] == 1:
        api(admin, "knowledge", pub)
    api(admin, "knowledge", pub, 409)
    prompt = api(
        admin,
        "prompts",
        dict(text="Report supported categories only", capability="classification"),
    )
    for fixture in d["fixtures"]:
        api(admin, "evaluations", dict(fixtureId=fixture["fixtureId"], **prompt))
    assert api(admin, "management")["metrics"]["quality"] == 1
    config = "configuration/" + d["configId"]

    def limit(value, revision):
        api(
            admin,
            config,
            dict(
                revision=revision,
                settings=dict(dailyLimit=value),
                reason="Local quota check",
            ),
            method="PUT",
        )

    limit(1, d["revision"] + 1)
    try:
        api(b, "classifications", dict(description="paper"))
        before = api(admin, "management")["metrics"]["calls"]
        api(b, "classifications", dict(description="paper"), 429)
        assert api(admin, "management")["metrics"]["calls"] == before
    finally:
        limit(d["dailyLimit"], d["revision"] + 2)
    print(
        len(tested),
        "operations passed including administrator revisions, evaluations and quota before provider call",
    )

    a.set_viewport_size({"width": 390, "height": 844})
    a.goto(iam["BASE"] + "/citizen")
    ui = a.get_by_role("region", name="EcoMate", exact=True)
    ui.get_by_text("Open EcoMate").click()
    ui.get_by_label("Ask EcoMate").fill("paper")
    ui.get_by_text("Send question").click()
    ui.get_by_text("Helpful", exact=True).wait_for()
    ui.get_by_text("Classify waste").click()
    ui.get_by_label("Item description").fill("glass and battery")
    ui.get_by_text("Identify items").click()
    ui.get_by_text("Battery · 90% classification confidence").wait_for()
    admin.goto(iam["BASE"] + "/admin")
    panel = admin.get_by_role("region", name="EcoMate", exact=True)
    panel.get_by_text("Open EcoMate").click()
    panel.get_by_text("Run evaluation").click()
    panel.get_by_text("Saved and audited.").wait_for()
    print("Rendered mobile chat, classification and administrator evaluation passed")


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path="/usr/bin/chromium", headless=True)
        run(browser)
        browser.close()
