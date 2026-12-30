"""Run against an isolated local stack with the synthetic Community operator."""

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
 const r=await fetch('/api/v1/community/'+path,{method,headers,body})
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
    op = iam["SPEC"]["paths"]["/api/v1/community/" + route][m.lower()]
    if data is not None and path != "files":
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


def instant(delay):
    return datetime.datetime.fromtimestamp(
        time.time() + delay, datetime.timezone.utc
    ).isoformat()


def wait_until(timestamp):
    remaining = datetime.datetime.fromisoformat(timestamp).timestamp() - time.time()
    time.sleep(max(0, remaining) + 0.25)


def wallet(p):
    return p.evaluate("async()=>await(await fetch('/api/v1/reward/wallet')).json()")


def run(browser):
    a, b = user(browser), user(browser)
    admin = browser.new_page()
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    call(admin, "session/role", dict(role="ADMIN"), method="PUT")
    api(a, "configuration", status=403)
    config = api(admin, "configuration")
    api(
        admin,
        "configuration/" + config["id"],
        dict(
            revision=config["revision"] + 1,
            settings=dict(keyword=config["keyword"]),
            reason="Synthetic test",
        ),
        method="PUT",
    )
    bid = api(b, "groups")["accountId"]
    api(b, "posts", dict(text="First post", mediaIds=[], visibility="PUBLIC"))
    api(a, "files", "YQ==", 400)

    def file():
        return api(a, "files", image(), 202)["fileId"]

    mid = file()
    post = dict(
        text="Trees #forest @" + api(b, "groups")["handle"],
        mediaIds=[mid],
        visibility="PUBLIC",
        region="WEST",
    )
    api(b, "posts", post, 404)
    api(a, "posts", dict(post, region="12.1234"), 400)
    key = str(uuid.uuid4())
    path = "posts/" + api(a, "posts", post, key=key)["postId"]
    assert path.endswith(api(a, "posts", post, key=key)["postId"])
    card = api(b, path)
    assert "forest" in card["tags"]
    api(b, path, dict(text="Overwrite", visibility="PUBLIC"), 403, "PATCH")
    api(a, path, dict(text=post["text"], visibility="PUBLIC"), method="PATCH")
    rep = path + "/replies"
    rid = api(b, rep, dict(text="Hello"))["replyId"]
    api(a, rep, dict(text="Thanks", parentId=rid))
    cursor = api(b, rep + "?limit=1")["nextCursor"]
    assert api(b, rep + "?cursor=" + cursor)["items"][0]["parentId"] == rid
    links = [path + "/reactions", path + "/bookmark", "follows/" + card["accountId"]]
    for l in links:
        api(b, l, dict(kind="LIKE") if l == links[0] else None, method="PUT")
    api(b, links[0], dict(kind="LIKE"), 409, "PUT")
    for sort in [
        "following",
        "trending",
        "recommended",
        "mentions",
        "saved",
        "regional&filter=WEST",
        "latest&filter=forest",
    ]:
        assert any(
            x["postId"] == card["postId"] for x in api(b, "feed?sort=" + sort)["items"]
        ), sort
    for l in links:
        api(b, l, method="DELETE")
    replay = str(uuid.uuid4())
    api(b, links[1], method="PUT", key=replay)
    api(b, links[1], method="DELETE", key=replay, status=409)
    # Freeze a two-post page, then interleave a write from a different session.
    tag = "page" + secrets.token_hex(4)

    def tagged(page):
        return api(
            page, "posts", dict(text="Garden #" + tag, mediaIds=[], visibility="PUBLIC")
        )["postId"]

    older, newer = tagged(a), tagged(a)
    query = "feed?sort=latest&limit=1&filter=" + tag
    first = api(b, query)
    assert first["items"][0]["postId"] == newer
    inserted = tagged(a)
    second = api(b, query + "&cursor=" + first["nextCursor"])
    assert [p["postId"] for p in second["items"]] == [older]
    assert not second.get("nextCursor")
    assert api(b, query)["items"][0]["postId"] == inserted
    print("posts, reactions and stable pagination during insert passed")
    gid = api(a, "groups", dict(name="Private garden", visibility="PRIVATE"))["groupId"]
    members = "groups/" + gid + "/members"

    def role(p, r, status=200):
        api(p, members, dict(accountId=bid, role=r), status)

    role(b, "JOIN")
    role(b, "MODERATOR", 403)
    media = file()
    private = (
        "posts/"
        + api(
            a,
            "posts",
            dict(text="Members", visibility="GROUP", groupId=gid, mediaIds=[media]),
        )["postId"]
    )

    def read():
        return b.evaluate(
            "async path=>(await fetch('/api/v1/community/files/'+path)).status", media
        )

    api(b, private, status=404)
    assert read() == 404
    role(a, "MEMBER")
    assert read() == 200
    assert not api(b, private)["canArchive"]
    role(a, "MODERATOR")
    assert api(b, private)["canArchive"]
    cursor = api(b, "feed?limit=1")["nextCursor"]
    api(a, "feed?cursor=" + cursor, status=404)
    role(a, "REMOVE")
    assert read() == 404
    api(b, private, status=404)
    assert not api(b, "feed?sort=group&filter=" + gid)["items"]
    api(a, private, method="DELETE")
    public = api(a, "groups", dict(name="Open garden", visibility="PUBLIC"))["groupId"]
    api(b, "groups/" + public + "/members", dict(accountId=bid, role="JOIN"))
    assert (
        next(g for g in api(b, "groups")["items"] if g["groupId"] == public)["role"]
        == "MEMBER"
    )
    print("group access passed")
    start = instant(30)
    campaign = api(
        a, "campaigns", dict(title="Cleanup", starts=start, ends=instant(3600))
    )["campaignId"]
    reg = "campaigns/" + campaign + "/registration"
    api(a, reg, status=403, method="POST")
    pid = api(b, reg, method="POST")["participantId"]
    api(b, reg, status=409, method="POST")
    verify = "participants/" + pid + "/verification"
    evidence = dict(evidenceIds=[file()])
    api(b, verify, evidence, 403)
    api(a, verify, evidence, 409)
    assert wallet(b)["xp"] == 0
    assert (
        a.evaluate(
            "async id=>(await fetch('/api/v1/community/files/'+id)).status",
            evidence["evidenceIds"][0],
        )
        == 200
    )
    api(a, "campaigns")
    wait_until(start)
    results = a.evaluate(fetch, [[verify, verify], "POST", evidence, None])
    assert sorted(r[0] for r in results) == [200, 409], results
    api(a, verify, evidence, 409)
    assert (
        a.evaluate(
            "async id=>(await fetch('/api/v1/community/files/'+id)).status",
            evidence["evidenceIds"][0],
        )
        == 404
    )
    for _ in range(40):
        w = wallet(b)
        if w.get("xp"):
            break
        time.sleep(0.5)
    assert (w["xp"], w["balance"]) == (25, 5), w
    print("campaign", campaign, "credited once", bid)
    article = dict(text="Forest guide", source="https://www.unep.org/", draft=True)
    api(a, "articles", article, 403)
    aid = api(admin, "articles", article)["articleId"]

    def editions():
        return [v for v in api(a, "articles")["items"] if v["articleId"] == aid]

    assert not editions()
    publish = instant(12)
    api(
        admin,
        "articles",
        dict(article, articleId=aid, draft=False, publishAt=publish),
    )
    assert not editions()
    wait_until(publish)
    assert editions()[0]["revision"] == 2
    flagged = config["keyword"] + " " + str(uuid.uuid4())
    api(
        b,
        "posts/"
        + api(a, "posts", dict(text=flagged, visibility="PUBLIC", mediaIds=[]))[
            "postId"
        ],
    )
    case = next(x for x in api(admin, "reports")["items"] if x["text"] == flagged)
    assert case["signal"] == "MOCK_REVIEW"
    api(
        admin,
        "reports/" + case["reportId"] + "/decisions",
        dict(decision="DISMISS", reason="Advisory only"),
    )
    report = (
        "reports/"
        + api(b, "reports", dict(resourceId=card["postId"], reason="Please check"))[
            "reportId"
        ]
    )
    decision = report + "/decisions"
    hide = dict(decision="HIDE", reason="Human review")
    api(b, decision, hide, 403)
    api(admin, decision, hide)
    api(b, path, status=404)
    api(a, report + "/appeals", dict(reason="Please reconsider"))
    restore = dict(decision="RESTORE", reason="Reviewed independently")
    api(admin, decision, restore, 403)
    c, operator_email, operator_password = user(browser, delegated=True)
    cid = api(c, "groups")["accountId"]
    call(admin, "administrators", dict(accountId=cid, reason="Independent test"))

    def rights(perms):
        call(
            admin,
            "accounts/" + cid + "/permissions",
            dict(permissions=perms, reason="Scoped test"),
            method="PUT",
        )

    try:
        rights(["community.moderate"])
        iam["enroll_fixture"](c, operator_email, operator_password)
        api(c, "articles", article, 403)
        api(c, decision, restore)
        api(b, path)
    finally:
        rights([])
    print("articles, human review and appeals passed", len(tested), "schema checks")

    a.set_viewport_size({"width": 390, "height": 844})
    a.goto(iam["BASE"] + "/citizen")
    panel = a.get_by_role("region", name="EcoConnect", exact=True)
    panel.get_by_role("button", name="Feed", exact=True).click()
    message = "Seed drive " + str(uuid.uuid4())
    panel.get_by_placeholder("Share a local initiative").fill(message)
    panel.get_by_role("button", name="Share post").click()
    panel.locator("article p").filter(has_text=message).wait_for()
    panel.get_by_role("link", name=re.compile("Permalink")).first.click()
    panel.locator("article p").filter(has_text=message).wait_for()
    panel.get_by_role("button", name="Campaigns").click()
    panel.get_by_text("Verified", exact=False).first.wait_for()
    admin.goto(iam["BASE"] + "/admin")
    ops = admin.get_by_role("region", name="EcoConnect", exact=True)
    ops.get_by_role("button", name="Reports").click()
    ops.get_by_text(flagged, exact=True).wait_for()
    ops.get_by_role("button", name="Articles").click()
    ops.get_by_role("button", name="Save revision").wait_for()
    print("mobile post, permalink, campaign and administrative dashboards passed")


with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path="/usr/bin/chromium", headless=True)
    run(browser)
