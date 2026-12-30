"""Only on the disposable eco11 stack. Interrupt RabbitMQ and retry a new synthetic grant."""

import re, runpy, secrets, subprocess, sys, time, uuid
from playwright.sync_api import sync_playwright
from readiness import mysql


def broker(command):
    subprocess.run(
        ["docker", "exec", "eco11-rabbitmq-1", "rabbitmqctl", command],
        check=True,
        timeout=30,
    )


def until(test, seconds):
    stop = time.monotonic() + seconds
    while time.monotonic() < stop:
        result = test()
        if result:
            return result
        time.sleep(0.6)
    raise AssertionError("timed out: " + test.__name__)


def drill(page):
    iam = runpy.run_path("scripts/check-identity.py")
    page.goto(iam["BASE"])
    email = str(uuid.uuid4()) + "@example.test"
    iam["call"](
        page, "registrations", dict(email=email, password=secrets.token_urlsafe(28))
    )
    token = iam["code"](email, "VERIFY")
    account = mysql(
        "identity",
        f"SELECT HEX(id) FROM account WHERE email='{email}' AND verified IS NULL",
    )
    assert re.fullmatch("[A-F0-9]{32}", account)
    try:
        broker("stop_app")
        start = time.monotonic()
        iam["call"](page, "verifications", dict(token=token))
        where = (
            " WHERE aggregate_ref=0x"
            + account
            + " AND event_type='Identity.RoleGranted.v1'"
        )

        def retry():
            return mysql(
                "identity",
                "SELECT HEX(id),attempts FROM outbox"
                + where
                + " AND sent_at IS NULL AND attempts BETWEEN 1 AND 4",
            )

        event, count = until(retry, 15).split()
        assert re.fullmatch("[A-F0-9]{32}", event)
        print(
            "pending with attempts",
            count,
            "after seconds",
            round(time.monotonic() - start, 2),
        )
    finally:
        resume = time.monotonic()
        broker("start_app")
    print("broker restart seconds", round(time.monotonic() - resume, 2))
    match = where + " AND id=0x" + event

    def sent():
        return mysql(
            "identity",
            "SELECT attempts FROM outbox" + match + " AND sent_at IS NOT NULL",
        )

    def delivered():
        return (
            mysql(
                "notifications",
                "SELECT COUNT(*) FROM notification WHERE event_ref=0x"
                + event
                + " AND recipient=0x"
                + account,
            )
            == "1"
            and mysql(
                "analytics",
                "SELECT COUNT(*) FROM projection WHERE metric='grants' AND event_id=0x"
                + event,
            )
            == "1"
        )

    print(
        "confirmed attempts before success",
        until(sent, 60),
        "seconds",
        round(time.monotonic() - resume, 2),
    )
    until(delivered, 30)
    print("both consumers seconds", round(time.monotonic() - resume, 2))
    # Redrive only this fresh test event with the original ID.
    assert (
        mysql(
            "identity",
            "UPDATE outbox SET sent_at=NULL"
            + match
            + " AND sent_at IS NOT NULL AND created_at>UTC_TIMESTAMP()-INTERVAL 3 MINUTE;SELECT ROW_COUNT()",
        )
        == "1"
    )
    until(sent, 30)
    time.sleep(7)
    assert delivered()
    print("same ID republished, single notice and grant projection")


if __name__ == "__main__":
    if sys.argv[1:] != ["--interrupt-local-broker"] or not __debug__:
        sys.exit("Explicit local interruption flag and assertions required")
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path="/usr/bin/chromium")
        drill(browser.new_page())
        browser.close()
