"""Run against an isolated local stack with the synthetic Notifications operator."""

import base64, json, os, re, secrets, uuid, runpy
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
 const r=await fetch('/api/v1/notification/'+path,{method,headers,body})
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
    op = iam["SPEC"]["paths"]["/api/v1/notification/" + route][m.lower()]
    if data is not None:
        jsonschema.validate(
            data, op["requestBody"]["content"]["application/json"]["schema"]
        )
    result = json.loads(raw)
    schema = op["responses"][str(status)]["content"]["application/json"]["schema"]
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


def until(fn):
    for _ in range(40):
        result = fn()
        if result:
            return result
        time.sleep(0.5)
    raise AssertionError("Notification did not arrive")


def replay_grant(account):
    # Only the caller's just-created synthetic registration. Preserve the event ID.
    import subprocess

    def query(statement):
        return (
            subprocess.check_output(
                [
                    "docker",
                    "exec",
                    "-i",
                    "eco11-mysql-1",
                    "sh",
                    "-c",
                    "MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -N -uroot ecotrack_identity",
                ],
                input=statement.encode(),
            )
            .decode()
            .strip()
        )

    match = (
        " WHERE event_type='Identity.RoleGranted.v1' AND aggregate_ref=0x"
        + uuid.UUID(account).hex
        + " AND created_at>UTC_TIMESTAMP()-INTERVAL 5 MINUTE"
    )
    event = query("SELECT HEX(id) FROM outbox" + match)
    assert re.fullmatch("[A-F0-9]{32}", event)
    where = match + " AND id=0x" + event
    assert (
        query(
            "UPDATE outbox SET sent_at=NULL"
            + where
            + " AND sent_at IS NOT NULL; SELECT ROW_COUNT()"
        )
        == "1"
    )
    until(lambda: query("SELECT sent_at IS NOT NULL FROM outbox" + where) == "1")


def run(browser):
    a, b = user(browser), user(browser)
    admin = browser.new_page()
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    call(admin, "session/role", dict(role="ADMIN"), method="PUT")
    aid = call(a, "accounts/me")["accountId"]

    def items():
        return api(a, "notifications")["items"]

    first = until(items)[0]
    assert first["title"] == "Identity.RoleGranted.v1"
    assert until(lambda: api(a, "mailbox")["items"])
    nid = first["notificationId"]
    if os.getenv("REPLAY_GRANT") == "1":
        replay_grant(aid)
    path = "notifications/" + nid
    api(b, path, dict(read=True), 404, "PATCH")
    api(b, path, status=404, method="DELETE")
    api(b, "notifications?cursor=" + nid, status=404)
    assert (
        b.evaluate(
            "async id=>(await fetch('/api/v1/notification/stream',{headers:{'Last-Event-ID':id}})).status",
            nid,
        )
        == 404
    )
    for read in [True, False]:
        api(a, path, dict(read=read), method="PATCH")
        assert items()[0]["read"] == read
    api(a, "management", status=403)
    api(a, "deliveries", status=403)
    api(
        a,
        "broadcasts",
        dict(audience=dict(accountIds=[aid]), schedule=instant(60), text="denied"),
        403,
    )
    print("Identity event, security mailbox, recipient access passed")
    prefs = api(a, "preferences")
    assert (
        prefs["items"][0]["starts"] == "22:00" and prefs["items"][0]["ends"] == "07:00"
    )

    def preference(channel, enabled, zone="UTC", status=200):
        api(
            a,
            "preferences",
            dict(
                channel=channel,
                enabled=enabled,
                quietHours=dict(zone=zone, start="00:00", end="00:00"),
                locale="mr",
            ),
            status,
            "PUT",
        )

    preference("EMAIL", True, "invalid", 400)
    preference("EMAIL", True)
    preference("PUSH", True)
    sub = dict(
        endpoint="https://push.invalid/" + str(uuid.uuid4()),
        keys=dict(auth=secrets.token_urlsafe(16), p256dh=prefs["vapidPublicKey"]),
    )
    api(a, "subscriptions", dict(sub, endpoint="http://localhost"), 400)
    sid = api(a, "subscriptions", sub)["subscriptionId"]
    api(b, "subscriptions", sub, 409)
    api(b, "subscriptions/" + sid, status=404, method="DELETE")
    management = api(admin, "management")
    conf = dict(
        revision=management["revision"] + 1,
        settings=dict(minutes=[1, 5, 30]),
        reason="Synthetic defaults",
    )
    api(admin, "configuration/" + management["id"], conf, method="PUT")
    api(admin, "configuration/" + management["id"], conf, 409, "PUT")
    template = dict(kind="REMINDER", locale="mr", text="तुमचे उपक्रम पहा.")
    api(a, "templates", template, 403)
    api(admin, "templates", template)
    a.evaluate(
        """id=>{
 window.events11=[];window.stream11=new EventSource('/api/v1/notification/stream?after='+id);
 stream11.addEventListener('notification.v1',e=>events11.push([e.lastEventId,JSON.parse(e.data)]))
 }""",
        nid,
    )
    api(a, "reminders", dict(kind="REMINDER", schedule=instant(3)))
    a.wait_for_function("events11.length > 0", timeout=30000)
    rid, data = a.evaluate("()=>{stream11.close();return events11[0]}")
    assert rid == data["notificationId"] and items()[0]["body"] == template["text"]
    assert template["text"] in until(
        lambda: (
            api(a, "mailbox")["items"] if len(api(a, "mailbox")["items"]) > 1 else []
        )
    )

    def accepted():
        cursor = "0"
        channels = set()
        while cursor:
            page = api(admin, "deliveries?limit=100&cursor=" + cursor)
            channels.update(
                j["channel"]
                for j in page["items"]
                if j["notificationId"] == rid and j["status"] == "ACCEPTED"
            )
            cursor = page.get("nextCursor")
        return channels == {"EMAIL", "PUSH"}

    until(accepted)
    api(a, "subscriptions/" + sid, method="DELETE")
    preference("EMAIL", False)
    api(a, "reminders", dict(kind="DIGEST", schedule=instant(2)))
    until(lambda: items()[0]["title"] == "DIGEST")
    resumed = a.evaluate(
        """async id=>{
 const r=await fetch('/api/v1/notification/stream',{headers:{'Last-Event-ID':id}});
 const reader=r.body.getReader();let s='';while(!s.includes('data:')){const v=await reader.read();if(v.done)break;s+=new TextDecoder().decode(v.value)}
 await reader.cancel();return s}""",
        rid,
    )
    assert items()[0]["notificationId"] in resumed and rid not in resumed, resumed
    page = api(a, "notifications?limit=1")
    assert (
        api(a, "notifications?cursor=" + page["nextCursor"])["items"][0][
            "notificationId"
        ]
        == rid
    )
    print(
        "scheduled Marathi template, push simulation, preferences, SSE reconnect passed"
    )
    message = "Synthetic notice " + str(uuid.uuid4())
    key = str(uuid.uuid4())
    broadcast = dict(
        audience=dict(accountIds=[aid, aid]), text=message, schedule=instant(3)
    )
    assert api(admin, "broadcasts", broadcast, 202, key=key) == api(
        admin, "broadcasts", broadcast, 202, key=key
    )
    until(lambda: message in items()[0]["body"])
    assert sum(message in i["body"] for i in items()) == 1
    assert not any(message in i["body"] for i in api(b, "notifications")["items"])
    assert len(api(a, "mailbox")["items"]) == 2
    if os.getenv("REPLAY_GRANT") == "1":
        grants = [
            i["notificationId"]
            for i in items()
            if i["title"] == "Identity.RoleGranted.v1"
        ]
        assert grants == [nid]
        print("Republished original grant through RabbitMQ, one recipient notice")
    api(a, path, method="DELETE")
    assert all(x["notificationId"] != nid for x in items())
    print(
        "broadcast audit, isolation, deletion and attempts passed",
        len(tested),
        "JSON contracts",
    )
    if os.getenv("CHECK_NOTIFICATION_UI"):
        b.context.grant_permissions([], origin=iam["BASE"])
        b.goto(iam["BASE"] + "/citizen")
        assert b.evaluate("Notification.permission") == "denied"
        denied = b.get_by_role("region", name="Notifications", exact=True)
        denied.get_by_role("button", name="Preferences").click()
        denied.get_by_role("button", name="Allow simulated push").click()
        denied.get_by_text("Push unavailable or denied.", exact=False).wait_for()
        denied.get_by_role("button", name="Open inbox").click()
        denied.get_by_text("Identity.RoleGranted.v1", exact=False).first.wait_for()
        print("Chromium denied push and retained inbox access")
        a.goto(iam["BASE"] + "/citizen")
        panel = a.get_by_role("region", name="Notifications", exact=True)
        panel.get_by_role("button", name="Open inbox").click()
        panel.get_by_text(message, exact=False).first.wait_for()
        panel.get_by_role("button", name="Mark read").first.click()
        panel.get_by_role("button", name="Mark unread").first.wait_for()
        admin.goto(iam["BASE"] + "/admin")
        ops = admin.get_by_role("region", name="Notifications", exact=True)
        ops.get_by_role("button", name="Delivery dashboard").click()
        ops.get_by_text("Provider acceptance", exact=False).first.wait_for()
        print("notification screens passed")


with sync_playwright() as pw:
    run(pw.chromium.launch(executable_path="/usr/bin/chromium", headless=True))
