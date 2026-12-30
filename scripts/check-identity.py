"""Run only against a disposable local stack with a synthetic bootstrapped admin."""

import base64
import json
import re
import argparse
import jsonschema
import os
from pathlib import Path
import secrets
import uuid
from playwright.sync_api import sync_playwright

BASE = "http://localhost:5173"
MAIL = Path(os.environ["MAIL_DIR"])


def code(email, purpose):
    for file in sorted(
        MAIL.glob("*.txt"), key=lambda x: x.stat().st_mtime, reverse=True
    ):
        lines = file.read_text().splitlines()
        if lines[:2] == [email, purpose]:
            return lines[2]
    raise AssertionError("Local message missing")


SPEC = json.loads(Path("contracts/rest/openapi.json").read_text())


def proof(secret=None):
    import hmac, time
    key = base64.b32decode(secret or os.environ["TEST_ADMIN_TOTP_SECRET"])
    step = int(time.time()) // 30
    digest = hmac.digest(key, step.to_bytes(8,"big"), "sha1")
    offset = digest[-1] & 15
    value = int.from_bytes(digest[offset:offset+4], "big") & 0x7fffffff
    return {"action":"verify","code":f"{value%1000000:06d}"}


def enroll_fixture(page, email, password):
    login(page, email, password)
    secret = call(page, "session/admin-factor", dict(action="enroll",password=password))["secret"]
    call(page, "session/admin-factor", proof(secret))


def call(page, path, data=None, status=200, method=None):
    if path=="session/role" and data=={"role":"ADMIN"} and status==200:
        return call(page,"session/admin-factor",proof())
    result = page.evaluate(
        """async ([path, method, data]) => {
        const c = await (await fetch('/api/csrf')).json()
        const headers = {[c.header]:c.token,'Idempotency-Key':crypto.randomUUID()}
        let body
        if(path==='files'){
            body=new FormData()
            body.set('file',new Blob([Uint8Array.from(atob(data),c=>c.charCodeAt(0))],{type:'image/png'}),'fixture.png')
        } else if(data!==null){
            headers['Content-Type']='application/json'
            body=JSON.stringify(data)
        }
        const r=await fetch('/api/v1/identity/'+path,{method,headers,body})
        return [r.status,await r.text()]
    }""",
        [path, method or ("POST" if data is not None else "GET"), data],
    )
    assert result[0] == status, (path, result[0], status)
    if status >= 400:
        return None
    route = re.sub(r"[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}", "{id}", path)
    operation = SPEC["paths"]["/api/v1/identity/" + route][
        (method or ("POST" if data is not None else "GET")).lower()
    ]
    if path=="session/admin-factor":
        payload=json.loads(result[1])
        for value,part in [(data,operation["requestBody"]), (payload,operation["responses"]["200"])]:
            if not jsonschema.Draft7Validator(part["content"]["application/json"]["schema"]).is_valid(value):
                raise AssertionError("Factor contract mismatch")
        return payload
    if data is not None and path != "files":
        jsonschema.validate(
            data, operation["requestBody"]["content"]["application/json"]["schema"]
        )
    payload = json.loads(result[1])
    jsonschema.validate(
        payload,
        operation["responses"][str(status)]["content"]["application/json"]["schema"],
    )
    return payload


def login(page, email, password):
    page.goto(BASE + "/oauth2/authorization/eco")
    page.locator("#username").fill(email)
    page.locator("#password").fill(password)
    page.locator("button").click()
    page.wait_for_url(BASE + "/profile")
    page.get_by_text("Your profile").wait_for()


def run(browser):
    admin = browser.new_page()
    user = browser.new_page()
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    admin_id = call(admin, "accounts/me")["accountId"]
    call(admin, "seller-applications", status=403)
    call(admin, "session/role", {"role": "ADMIN"}, method="PUT")
    user.goto(BASE)
    email = uuid.uuid4().hex + "@example.test"
    password = secrets.token_urlsafe(30)
    assert (
        user.evaluate(
            "async()=> (await fetch('/api/v1/identity/registrations',{method:'POST'})).status"
        )
        == 403
    )
    registration = dict(email=email, password=password)
    call(user, "registrations", dict(email=email, password="short"), 400)
    call(user, "registrations", dict(email=email, password="Password123456789"), 400)
    user.goto(BASE + "/register")
    user.get_by_label("Email address").fill(email)
    user.get_by_label("New passphrase").fill(password)
    user.get_by_text("Continue").click()
    user.get_by_text("Check the local mailbox", exact=False).wait_for()
    call(user, "registrations", dict(email=email.upper(), password=password))
    verify = {"token": code(email, "VERIFY")}
    user.goto(BASE + "/verify")
    user.get_by_label("Code from the local mailbox").fill(verify["token"])
    user.get_by_text("Continue").click()
    user.get_by_text("Email verified.", exact=False).wait_for()
    call(user, "verifications", verify, 400)
    login(user, email, password)
    uid = call(user, "accounts/me")["accountId"]
    print("registration, verification, login, CSRF passed")
    call(user, "session/role", dict(role="ADMIN"), 403, "PUT")
    call(user, "accounts/" + admin_id, dict(displayName="Other"), 403, "PATCH")
    call(user, "accounts/" + uid, dict(displayName="Test user"), method="PATCH")
    call(user, "accounts/me/addresses", dict(address="Synthetic address"))
    assert call(user, "accounts/me")["addresses"] == ["Synthetic address"]
    call(user, "files", base64.b64encode(b"fake content").decode(), 400)
    png = base64.b64encode(
        user.screenshot(clip={"x": 0, "y": 0, "width": 20, "height": 20})
    ).decode()
    doc = call(user, "files", png, 202)["fileId"]
    seller = call(user, "seller-applications", dict(documentId=doc))["applicationId"]
    decision = "seller-applications/" + seller + "/decisions"
    reason = dict(decision="APPROVE", reason="Synthetic review")
    call(user, decision, reason, 403)
    assert seller in [r["applicationId"] for r in call(admin, "seller-applications")]
    document = "/api/v1/identity/seller-applications/" + seller + "/document"
    assert user.evaluate("async url => (await fetch(url)).status", document) == 403
    if os.getenv("MEDIA_SCAN", "local") == "local":
        assert admin.evaluate(
            """async url => {
                const response = await fetch(url)
                return response.status === 503 &&
                    !response.headers.get("content-type")?.startsWith("image/")
            }""", document
        )
    call(admin, decision, reason)
    assert admin.evaluate("async url => (await fetch(url)).status", document) == 404
    call(admin, decision, reason, 409)
    assert call(user, "accounts/me")["roles"].count("SELLER") == 1
    print("ownership, uploads, seller isolation and single grant passed")
    invitation = dict(role="WORKER", email=email, reason="Synthetic staffing")
    call(user, "invitations", invitation, 403)
    call(admin, "invitations", dict(role="WORKER", email=email), 400)
    call(admin, "invitations", invitation)
    accept = dict(token=code(email, "WORKER"), password=password)
    call(user, "invitations/accept", accept)
    call(user, "invitations/accept", accept, 400)
    call(user, "session/role", dict(role="WORKER"), method="PUT")
    assert call(user, "accounts/me")["activeRole"] == "WORKER"
    call(user, "sessions/current", method="DELETE")
    call(user, "accounts/me", status=401)
    print("invitation authorization, single use, role switch and logout passed")
    login(user, email, password)
    call(user, "password-resets", dict(email=email))
    reset = dict(token=code(email, "RESET"), password=secrets.token_urlsafe(25))
    call(user, "password-resets/confirm", reset)
    user.goto(BASE)
    call(user, "accounts/me", status=401)
    call(user, "password-resets/confirm", reset, 400)
    login(user, email, reset["password"])
    call(user, "administrators", dict(accountId=uid, reason="Unauthorised"), 403)
    call(
        admin,
        "administrators",
        dict(accountId=uid, reason="Test delegated permissions"),
    )
    call(
        admin,
        "accounts/" + uid + "/permissions",
        dict(permissions=["seller.review"], reason="Scoped test"),
        method="PUT",
    )
    enroll_fixture(user, email, reset["password"])
    call(user, "invitations", invitation, 403)
    call(user, "seller-applications")
    call(
        admin,
        "accounts/" + uid + "/permissions",
        dict(permissions=[], reason="Revocation"),
        method="PUT",
    )
    call(user, "seller-applications", status=401)
    print("admin provisioning, granular permissions and revocation passed")
    call(
        admin,
        "accounts/" + uid + "/restrictions",
        dict(reason="synthetic test", expires="2099-01-01T00:00:00Z"),
    )
    call(user, "accounts/me", status=401)
    print("password reset, single use and live restrictions passed")


def run_negative(browser):
    admin = browser.new_page()
    citizen = browser.new_page()
    citizen.goto(BASE)
    email = uuid.uuid4().hex + "@example.test"
    password = secrets.token_urlsafe(56)
    registration = dict(email=email, password=password)
    call(citizen, "registrations", dict(**registration, role="ADMIN"), 400)
    assert call(citizen, "registrations", registration) == {"accepted": True}
    assert call(
        citizen,
        "registrations",
        dict(email=email.upper(), password=secrets.token_urlsafe(32)),
    ) == {"accepted": True}
    matches = [
        f for f in MAIL.glob("*.txt") if f.read_text().startswith(email + "\nVERIFY\n")
    ]
    assert len(matches) == 1
    citizen.goto(BASE + "/oauth2/authorization/eco")
    citizen.locator("#username").fill(email)
    citizen.locator("#password").fill(password)
    citizen.locator("button").click()
    citizen.wait_for_url("http://localhost:8081/login?error")
    citizen.goto(BASE)
    call(citizen, "accounts/me", status=401)
    call(citizen, "verifications", dict(token=code(email, "VERIFY")))
    login(citizen, email, password)
    assert call(citizen, "accounts/me")["roles"] == ["CITIZEN"]
    print(
        "Public role injection, duplicate normalization, unverified login and long passphrase passed"
    )
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    image = base64.b64encode(
        admin.screenshot(clip={"x": 0, "y": 0, "width": 12, "height": 12})
    ).decode()
    other = call(admin, "files", image, 202)["fileId"]
    call(citizen, "seller-applications", dict(documentId=other), 403)
    own = call(citizen, "files", image, 202)["fileId"]
    application = call(citizen, "seller-applications", dict(documentId=own))[
        "applicationId"
    ]
    call(admin, "session/role", dict(role="ADMIN"), method="PUT")
    call(admin, "invitations", dict(email=email, role="ADMIN", reason="Synthetic staffing"), 400)
    call(
        admin,
        "seller-applications/" + application + "/decisions",
        dict(decision="REJECT", reason="Synthetic rejection"),
    )
    assert call(citizen, "accounts/me")["roles"] == ["CITIZEN"]
    call(citizen, "session/role", dict(role="SELLER"), 403, "PUT")
    assert not citizen.evaluate(
        "Object.keys(localStorage).length || Object.keys(sessionStorage).length"
    )
    cookies = [c for c in citizen.context.cookies() if c["name"] == "ECO_SESSION"]
    assert cookies and all(
        c["secure"] and c["httpOnly"] and c["sameSite"] == "Lax" for c in cookies
    )
    print(
        "Document ownership, rejection, worker-only invitation and BFF cookie checks passed"
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--negative-only", action="store_true")
    options = parser.parse_args()
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(
            executable_path="/usr/bin/chromium", headless=True
        )
        if not options.negative_only:
            run(browser)
        run_negative(browser)
        browser.close()
