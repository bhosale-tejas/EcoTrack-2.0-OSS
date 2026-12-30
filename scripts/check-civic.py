"""Synthetic loopback integration suite. Use only a disposable Civic database."""

import base64, json, os, re, secrets, struct, subprocess, time, uuid, zlib, runpy
from playwright.sync_api import sync_playwright
import jsonschema

iam = runpy.run_path("scripts/check-identity.py")
login, call, code = map(iam.get, ["login", "call", "code"])


def uid():
    return str(uuid.uuid4())


def sql(query, database="ecotrack_civic"):
    assert database in ("ecotrack_civic", "ecotrack_rewards")
    return (
        subprocess.check_output(
            [
                "docker",
                "exec",
                "-i",
                os.environ.get("CIVIC_MYSQL", "eco11-mysql-1"),
                "sh",
                "-c",
                "MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -N -uroot " + database,
            ],
            input=query.encode(),
        )
        .decode()
        .strip()
    )


def binary(id):
    return "UNHEX('" + uuid.UUID(id).hex + "')"


def eventually(test):
    for _ in range(40):
        if test():
            return
        time.sleep(0.5)
    raise AssertionError("Scheduled effect missing")


def image():
    def chunk(k, v):
        return struct.pack(">I", len(v)) + k + v + struct.pack(">I", zlib.crc32(k + v))

    return base64.b64encode(
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">2I5B", 1, 1, 8, 2, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(b"\0" + secrets.token_bytes(3)))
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
 const r=await fetch('/api/v1/civic/'+path,{method,headers,body})
 return [r.status,await r.text()]
 }))
}"""
tested = set()


def api(page, path, data=None, status=200, method=None, key=None):
    m = method or ("POST" if data != None else "GET")
    actual, raw = page.evaluate(fetch, [[path], m, data, key])[0]
    assert actual == status, (path, actual, status, raw[:150])
    if actual >= 400:
        return
    route = re.sub(
        r"[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}", "{id}", path.split("?")[0]
    )
    op = iam["SPEC"]["paths"]["/api/v1/civic/" + route][m.lower()]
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


def upload(p):
    return api(p, "files", image(), 202)["fileId"]


def check_preview(owner, other, job, file_id):
    path = "/api/v1/civic/" + job + "/evidence/" + file_id
    assert other.evaluate("async url => (await fetch(url)).status", path) == 404
    assert owner.evaluate(
        """async ([url, scanner]) => {
            const response = await fetch(url)
            if (!scanner) return response.status === 503 &&
                !response.headers.get("content-type")?.startsWith("image/")
            const bytes = new Uint8Array(await response.arrayBuffer())
            return response.status === 200 && response.headers.get("content-type") === "image/png"
                && [137,80,78,71,13,10,26,10].every((value,i) => bytes[i] === value)
        }""", [path, os.getenv("MEDIA_SCAN", "local") == "clamd"]
    )
    route = "/api/v1/civic/complaints/{id}/evidence/{fileId}"
    tested.add(iam["SPEC"]["paths"][route]["get"]["operationId"])


def run(browser):
    admin = browser.new_page()
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    call(admin, "session/role", dict(role="ADMIN"), method="PUT")
    assert "civic.policy" in call(admin, "accounts/me")["permissions"]
    api(admin, "configuration/history")
    operator = binary(call(admin, "accounts/me")["accountId"])
    x = secrets.randbelow(70) + 1
    y = secrets.randbelow(160) + 1
    loc = dict(latitude=x + 0.3, longitude=y + 0.3)

    def new(worker=False):
        page = browser.new_page()
        page.goto(iam["BASE"])
        email = uid() + "@example.test"
        pwd = secrets.token_urlsafe(30)
        if worker:
            call(
                admin,
                "invitations",
                dict(email=email, role="WORKER", reason="Synthetic staffing"),
            )
            call(
                page,
                "invitations/accept",
                dict(token=code(email, "WORKER"), password=pwd),
            )
        else:
            call(page, "registrations", dict(email=email, password=pwd))
            call(page, "verifications", dict(token=code(email, "VERIFY")))
        login(page, email, pwd)
        if worker:
            call(page, "session/role", dict(role="WORKER"), method="PUT")
        return page, call(page, "accounts/me")["accountId"]

    citizen, cid = new()
    base = dict(
        title="Synthetic report",
        description="Local fixture",
        category="GARBAGE",
        priority="MEDIUM",
        **loc,
    )
    assert (
        citizen.evaluate(
            "async()=> (await fetch('/api/v1/civic/complaints',{method:'POST'})).status"
        )
        == 403
    )
    api(citizen, "complaints", dict(base, latitude=91), 400)
    api(citizen, "complaints", dict(base, category="INVALID"), 400)
    api(citizen, "files", "ZmFrZQ==", 400)
    api(citizen, "complaints", dict(base, longitude=-181), 400)
    api(citizen, "complaints", dict(base, role="ADMIN"), 400)
    api(citizen, "complaints?filter=private", status=400)
    api(citizen, "files", base64.b64encode(bytes(5242881)).decode(), 413)
    key = uid()
    data = dict(base, evidenceIds=[upload(citizen)])
    first = api(citizen, "complaints", data, key=key)
    assert first == api(citizen, "complaints", data, key=key)
    api(citizen, "complaints", base, 409, key=key)
    job = "complaints/" + first["complaintId"]
    assert api(citizen, job)["status"] == "SUBMITTED"
    assert api(citizen, "complaints")["items"][0]["complaintId"] == first["complaintId"]
    api(citizen, "assignments/unassigned", status=403)
    other, _ = new()
    api(other, job, status=404)
    check_preview(citizen, other, job, data["evidenceIds"][0])
    api(other, "complaints", dict(base, evidenceIds=[upload(citizen)]), 404)
    assert first["complaintId"] in [
        v["complaintId"]
        for v in api(admin, "assignments/unassigned?limit=100")["items"]
    ]
    api(admin, job + "/remarks", dict(priority="HIGH", reason="Synthetic review"))
    assert api(citizen, job)["priority"] == "HIGH"
    api(citizen, job + "/cancellations", dict(reason="Duplicate"))
    assert api(citizen, job + "/history")["items"][-1]["status"] == "CANCELLED"
    print(
        "Registration, replay, CSRF, ownership, content validation, queue, remarks and cancellation passed"
    )
    w, wid = new(True)
    v, vid = new(True)

    def configure(id, skills, revision=1, area=f"{x},{y}"):
        api(
            admin,
            "configuration/" + id,
            dict(
                settings=dict(skills=skills, area=area),
                revision=revision,
                reason="Test profile",
            ),
            method="PUT",
        )

    def online(p, where=loc):
        api(p, "workers/me/availability", dict(available=True, **where), method="PUT")

    def offline(p):
        api(p, "workers/me/availability", dict(available=False), method="PUT")

    def submit():
        return api(citizen, "complaints", base)["complaintId"]

    def detail(id):
        return api(citizen, "complaints/" + id)

    def rank(id):
        return api(admin, "complaints/" + id + "/ranking")["items"]

    def assign(id, worker=wid, status=200):
        return api(
            admin,
            "complaints/" + id + "/assignments",
            dict(workerId=worker, reason="Manual"),
            status,
        )

    configure(wid, ["GARBAGE"])
    configure(vid, ["TREE_FALL"])
    api(
        admin,
        "sla/" + uid(),
        dict(category="GARBAGE", priority="MEDIUM", duration=86396, reason="Fixture"),
        method="PUT",
    )
    id = submit()
    assert sql(
        "SELECT TIMESTAMPDIFF(SECOND,created_at,due),TIMESTAMPDIFF(SECOND,created_at,warning_at) FROM complaint WHERE id="
        + binary(id)
    ).split() == ["86396", "64797"]
    api(
        admin,
        "sla/" + uid(),
        dict(
            category="GARBAGE",
            priority="MEDIUM",
            duration=86400,
            reason="Restore fixture default",
        ),
        method="PUT",
    )
    eventually(
        lambda: int(
            sql(
                "SELECT retry_at>NOW(6)+INTERVAL 1 MINUTE FROM complaint WHERE id="
                + binary(id)
            )
        )
    )
    online(w)
    online(v)
    assert [r["workerId"] for r in rank(id)] == [wid]
    configure(vid, ["GARBAGE"], 2, "-1,-1")
    online(v)
    assert len(rank(id)) == 1
    configure(vid, ["GARBAGE"], 3)
    online(v, dict(loc, latitude=x + 0.6))
    assert len(rank(id)) == 1
    online(v)
    assert [r["workerId"] for r in rank(id)] == sorted([wid, vid])
    assert len(api(admin, "complaints/" + id + "/candidates")["items"]) == 2
    offline(v)
    sql("UPDATE worker SET located=NOW()-INTERVAL 6 MINUTE WHERE id=" + binary(wid))
    assert not rank(id)
    assign(id, status=409)
    online(w)
    sql("UPDATE complaint SET retry_at=NOW() WHERE id=" + binary(id))
    eventually(lambda: detail(id)["status"] == "ASSIGNED")
    aid = detail(id)["assignmentId"]
    online(v)
    api(
        admin,
        "assignments/" + aid + "/reassignments",
        dict(workerId=vid, reason=""),
        400,
    )
    assert detail(id)["assignmentId"] == aid
    assert (
        api(
            admin,
            "assignments/" + aid + "/reassignments",
            dict(workerId=vid, reason="Shift"),
        )["assignmentId"]
        != aid
    )
    assert sql("SELECT active_count FROM worker WHERE id=" + binary(wid)) == "0"
    print(
        "Specialization, area, radius, availability, stale location, stable ranking, retry and reassignment passed"
    )

    def resolve(worker, complaint):
        path = "assignments/" + detail(complaint)["assignmentId"]
        api(
            w if worker == v else v,
            path + "/start",
            dict(evidenceIds=[upload(worker)]),
            404,
        )
        api(worker, path + "/start", dict(evidenceIds=[]), 400)
        before = upload(worker)
        api(worker, path + "/start", dict(evidenceIds=[before]))
        api(worker, path + "/start", dict(evidenceIds=[before]), 409)
        api(
            worker,
            path + "/resolutions",
            dict(summary="Reuse", evidenceIds=[before]),
            404,
        )
        api(worker, path + "/resolutions", dict(summary="Done", evidenceIds=[]), 400)
        return api(
            worker,
            path + "/resolutions",
            dict(summary="Done", evidenceIds=[upload(worker)]),
        )["resolutionId"]

    assert (
        sql(
            "SELECT COUNT(*) FROM audit_log WHERE operation='ASSIGNED' AND reason='Shift' AND created_at IS NOT NULL AND actor="
            + operator
            + " AND target="
            + binary(id)
        )
        == "1"
    )

    def award_count():
        return sql(
            "SELECT COUNT(*) FROM ledger WHERE source_key='CIVIC/"
            + str(uuid.UUID(id))
            + "'",
            "ecotrack_rewards",
        )

    rid = resolve(v, id)
    if os.getenv("CHECK_CLOSURE_AWARD"):
        assert award_count() == "0"
    assert (
        sql(
            "SELECT COUNT(*) FROM outbox WHERE event_type='Complaint.VerifiedClosed.v1' AND aggregate_ref="
            + binary(id)
        )
        == "0"
    )
    review = "resolutions/" + rid + "/reviews"
    api(other, review, dict(decision="CONFIRM"), 404)
    replay = uid()
    for _ in range(2):
        api(citizen, review, dict(decision="CONFIRM"), key=replay)
    assert detail(id)["status"] == "CLOSED"
    if os.getenv("CHECK_CLOSURE_AWARD"):
        eventually(lambda: award_count() == "1")
        print(
            "No award on submission, one after replayed confirmation and attributed override passed"
        )
    assert (
        sql(
            "SELECT COUNT(*) FROM outbox WHERE event_type='Complaint.VerifiedClosed.v1' AND aggregate_ref="
            + binary(id)
        )
        == "1"
    )
    offline(w)
    offline(v)
    ids = [submit() for _ in range(5)]
    eventually(
        lambda: sql(
            "SELECT COUNT(*) FROM complaint WHERE citizen="
            + binary(cid)
            + " AND state='SUBMITTED' AND retry_at>NOW(6)+INTERVAL 1 MINUTE"
        )
        == "5"
    )
    online(w)

    def race(batch):
        payload = dict(workerId=wid, reason="Race")
        results = admin.evaluate(
            fetch,
            [
                ["complaints/" + i + "/assignments" for i in batch],
                "POST",
                payload,
                None,
            ],
        )
        op = iam["SPEC"]["paths"]["/api/v1/civic/complaints/{id}/assignments"]["post"]
        jsonschema.validate(
            payload, op["requestBody"]["content"]["application/json"]["schema"]
        )
        for status, raw in results:
            if status == 200:
                jsonschema.validate(
                    json.loads(raw),
                    op["responses"]["200"]["content"]["application/json"]["schema"],
                    format_checker=jsonschema.FormatChecker(),
                )
                tested.add(op["operationId"])
        return sorted(r[0] for r in results)

    assert race([ids[0]] * 3) == [200, 409, 409]
    assert race(ids[1:]) == [200, 200, 409, 409]
    assert sql("SELECT active_count FROM worker WHERE id=" + binary(wid)) == "3"
    assert (
        sql(
            "SELECT COUNT(*) FROM assignment WHERE active_slot=1 AND worker_id="
            + binary(wid)
        )
        == "3"
    )
    print(
        "MySQL races passed, one winner on one complaint and two winners for two remaining slots"
    )
    jobs = [i for i in ids if detail(i)["status"] == "ASSIGNED"]
    offline(w)
    disputed = resolve(w, jobs[0])
    case = api(
        citizen,
        "resolutions/" + disputed + "/reviews",
        dict(decision="DISPUTE", reason="Incomplete"),
    )["reviewId"]
    sql("UPDATE resolution SET verify_by=NOW() WHERE id=" + binary(disputed))
    flagged = api(
        w,
        "assignments/" + detail(jobs[1])["assignmentId"] + "/flags",
        dict(reason="Review fixture", evidenceIds=[upload(w)]),
    )["reviewId"]
    api(
        admin,
        "flags/" + flagged + "/reviews",
        dict(decision="CLOSE", reason="Reviewed"),
    )
    automatic = resolve(w, jobs[2])
    sql("UPDATE resolution SET verify_by=NOW() WHERE id=" + binary(automatic))
    eventually(lambda: detail(jobs[2])["status"] == "CLOSED")
    assert detail(jobs[0])["status"] == "ADMIN_REVIEW"
    api(
        admin,
        "disputes/" + case + "/decisions",
        dict(decision="REOPEN", reason="Retry"),
    )
    assert detail(jobs[0])["status"] == "SUBMITTED"
    assert [m["count"] for m in api(w, "workers/me/performance")["items"]] == [0, 1]
    assert (
        sql(
            "SELECT COUNT(*) FROM outbox WHERE event_type='Complaint.VerifiedClosed.v1' AND aggregate_ref IN ("
            + ",".join(map(binary, jobs))
            + ")"
        )
        == "1"
    )
    print(
        "Evidence and ownership, dispute, flag, review, reopen, verified counts, manual and automatic closure passed"
    )
    late = jobs[0]
    sql("UPDATE complaint SET warning_at=NOW(),due=NOW() WHERE id=" + binary(late))
    eventually(
        lambda: sql(
            "SELECT COUNT(*) FROM escalation WHERE complaint_id=" + binary(late)
        )
        == "2"
    )
    for _ in range(2):
        api(
            admin,
            "complaints/" + late + "/escalations",
            dict(stage=2, reason="Recheck"),
        )
    assert (
        sql(
            "SELECT COUNT(*) FROM outbox WHERE aggregate_ref="
            + binary(late)
            + " AND event_type='Complaint.Escalated.v1'"
        )
        == "2"
    )
    online(w)
    sql("UPDATE worker SET located=NOW()-INTERVAL 25 HOUR WHERE id=" + binary(wid))
    eventually(
        lambda: sql(
            "SELECT located IS NULL AND latitude IS NULL AND longitude IS NULL FROM worker WHERE id="
            + binary(wid)
        )
        == "1"
    )
    online(v)
    call(
        admin,
        "accounts/" + vid + "/restrictions",
        dict(reason="Synthetic test", expires="2099-01-01T00:00:00Z"),
    )
    assert not rank(late)
    api(v, "workers/me/performance", status=401)
    eventually(
        lambda: sql(
            "SELECT COUNT(*) FROM outbox o JOIN complaint c ON o.aggregate_ref=c.id WHERE citizen="
            + binary(cid)
            + " AND sent_at IS NULL"
        )
        == "0"
    )
    print("SLA, location expiration, restrictions and confirmed outbox passed")
    # Drive rendered React controls with synthetic coordinates and geolocation.
    citizen.set_viewport_size({"width": 360, "height": 780})
    citizen.goto(iam["BASE"] + "/citizen")
    citizen.get_by_text("Report a civic issue", exact=True).click()
    title = "Fixture " + uid()
    citizen.get_by_label("Title", exact=True).fill(title)
    citizen.get_by_label("Description", exact=True).fill("Synthetic local report")
    citizen.get_by_label("Latitude", exact=True).fill(str(x + 0.3))
    citizen.get_by_label("Longitude", exact=True).fill(str(y + 0.3))
    citizen.get_by_label("Optional photo").set_input_files(
        dict(name="sample.png", mimeType="image/png", buffer=base64.b64decode(image()))
    )
    citizen.get_by_role("button", name="Submit complaint").click()
    citizen.get_by_role("heading", name=title).wait_for()
    reference = citizen.locator("article").get_by_text(re.compile("^ECO-")).inner_text()
    with citizen.expect_response(
        lambda r: "complaints?filter=SUBMITTED" in r.url and r.status == 200
    ):
        citizen.get_by_label("Filter by status").select_option("SUBMITTED")
    citizen.get_by_role("button", name=re.compile(re.escape(reference))).click()
    citizen.get_by_role("heading", name=title).wait_for()
    citizen.locator("article").get_by_label("Reason").fill("Fixture complete")
    citizen.get_by_role("button", name="Cancel complaint").click()
    citizen.locator("article").get_by_text("cancelled", exact=True).wait_for()
    w.context.grant_permissions(["geolocation"])
    w.context.set_geolocation(loc)
    w.goto(iam["BASE"] + "/worker")
    w.get_by_role("button", name="Share location & go online").click()
    w.get_by_text("Saved.", exact=True).wait_for()
    with w.expect_response(
        lambda r: r.url.endswith("/availability") and r.status == 200
    ):
        w.get_by_role("button", name="Go offline").click()
    admin.goto(iam["BASE"] + "/admin")
    admin.get_by_text("Worker profiles & SLA", exact=True).click()
    admin.get_by_role("button", name="Save worker profile").wait_for()
    print(
        "React mobile submission, evidence, filtering, timeline, cancellation, worker geolocation and admin controls passed"
    )


with sync_playwright() as playwright:
    browser = playwright.chromium.launch(
        executable_path="/usr/bin/chromium", headless=True
    )
    run(browser)
    browser.close()
    assert tested == {
        op["operationId"]
        for path, methods in iam["SPEC"]["paths"].items()
        if path.startswith("/api/v1/civic/")
        for op in methods.values()
    }
    print(len(tested), "Civic operations validated")
