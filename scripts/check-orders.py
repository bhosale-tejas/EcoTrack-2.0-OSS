"""Disposable local stack only. Advance deadlines solely on this run's records."""

import secrets, os, json, runpy, time, hmac, http.client, concurrent.futures, threading
from playwright.sync_api import sync_playwright
from decimal import Decimal

shared = runpy.run_path("scripts/check-market.py")
api, sql, binary, login, call, uid, iam, tested = [
    shared[k] for k in ("api", "sql", "binary", "login", "call", "uid", "iam", "tested")
]


def request(path, body, headers):
    c = http.client.HTTPConnection("localhost", 8080, timeout=25)
    try:
        c.request(
            "POST",
            "/api/v1/commerce/" + path,
            body,
            {"Content-Type": "application/json", **headers},
        )
        r = c.getresponse()
        return r.status, r.read()
    finally:
        c.close()


def hook(order, pay, amount):
    raw = json.dumps(
        dict(
            event="payment.captured",
            payload=dict(
                payment=dict(
                    entity=dict(
                        id=pay,
                        order_id=order,
                        amount=amount,
                        currency="INR",
                        status="captured",
                    )
                )
            ),
        )
    ).encode()
    sig = hmac.digest(os.environ["MOCK_WEBHOOK_KEY"].encode(), raw, "sha256").hex()
    event = uid()

    def post(status, signature=sig, body=raw, key=event):
        code, r = request(
            "webhooks/razorpay",
            body,
            {"X-Razorpay-Signature": signature, "X-Razorpay-Event-Id": key},
        )
        assert code == status, (code, status, r[:140])
        if status == 202:
            return json.loads(r)["receiptId"]

    return post, raw


def wait(check):
    for _ in range(35):
        if check():
            return
        time.sleep(0.5)
    raise AssertionError("Expected scheduled transition missing")


code, image = shared["code"], shared["image"]


def run(browser):
    admin = browser.new_page()
    login(admin, os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"])
    call(admin, "session/role", dict(role="ADMIN"), method="PUT")
    assert "market.moderate" in call(admin, "accounts/me")["permissions"]

    def new(seller=False):
        p = browser.new_page()
        p.goto(iam["BASE"])
        email = uid() + "@example.test"
        password = secrets.token_urlsafe(28)
        call(p, "registrations", dict(email=email, password=password))
        call(p, "verifications", dict(token=code(email, "VERIFY")))
        login(p, email, password)
        if seller:
            doc = call(p, "files", image(), 202)["fileId"]
            application = call(p, "seller-applications", dict(documentId=doc))[
                "applicationId"
            ]
            call(
                admin,
                "seller-applications/" + application + "/decisions",
                dict(decision="APPROVE", reason="Synthetic seller"),
            )
            call(p, "session/role", dict(role="SELLER"), method="PUT")
        return p, email, password

    assert "finance.refund" in call(admin, "accounts/me")["permissions"]
    a, b = [new(True)[0] for _ in range(2)]
    x, y = [new()[0] for _ in range(2)]
    addr = {
        page: call(page, "accounts/me/addresses", dict(address="Test " + uid()))[
            "addressId"
        ]
        for page in [x, y]
    }

    def product(page, title, price, qty):
        cat = api(page, "categories", dict(name=uid()))["categoryId"]
        return api(
            page,
            "products",
            dict(categoryId=cat, title=title, stock=qty, price=price, imageIds=[]),
        )["productId"]

    last = product(a, "Last", "23.00", 1)

    def basket(page, p, n):
        api(page, "cart/" + p, dict(quantity=n), method="PUT")

    def draft(page):
        return dict(
            addressId=addr[page], cartVersion=api(page, "checkout-quote")["cartVersion"]
        )

    def headers(page):
        csrf = page.evaluate("async()=>await(await fetch('/api/csrf')).json()")
        return {
            csrf["header"]: csrf["token"],
            "Idempotency-Key": uid(),
            "Cookie": "; ".join(
                c["name"] + "=" + c["value"]
                for c in page.context.cookies()
                if c["name"] == "ECO_SESSION"
            ),
        }

    for page in (x, y):
        basket(page, last, 1)
    pairs = [(json.dumps(draft(page)), headers(page)) for page in (x, y)]
    gate = threading.Barrier(2)

    def race(pair):
        gate.wait()
        return request("checkouts", *pair)

    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        results = list(pool.map(race, pairs))
    assert sorted(r[0] for r in results) == [200, 409], results
    winner = 0 if results[0][0] == 200 else 1
    owner, loser = (x, y) if winner == 0 else (y, x)
    pid = json.loads(results[winner][1])["purchaseId"]
    assert sql("SELECT reserved FROM product WHERE id=" + binary(last)) == "1"
    path = "purchases/" + pid
    assert api(owner, path + "/reservations")["items"][0]["quantity"] == 1
    api(loser, path, status=404)
    m = api(owner, path + "/payments", method="POST")
    mid = m["paymentId"]
    pay = "payments/" + mid
    post, raw = hook(m["gatewayOrderId"], "pay_fake", 2300)
    post(401, "0" * 64)
    post(400)
    assert request("checkouts", "{}", {})[0] == 403
    sql(
        "UPDATE mock_charge SET paise=paise+1 WHERE gateway_order=(SELECT gateway_order FROM payment WHERE id="
        + binary(mid)
        + ")"
    )
    api(admin, pay + "/reconciliation", dict(reason="amount mismatch"), 409)
    sql(
        "UPDATE mock_charge SET paise=paise-1,currency='USD' WHERE gateway_order=(SELECT gateway_order FROM payment WHERE id="
        + binary(mid)
        + ")"
    )
    api(admin, pay + "/reconciliation", dict(reason="currency mismatch"), 409)
    sql(
        "UPDATE mock_charge SET currency='INR' WHERE gateway_order=(SELECT gateway_order FROM payment WHERE id="
        + binary(mid)
        + ")"
    )
    api(
        owner,
        pay + "/verification",
        dict(
            gatewayOrderId=m["gatewayOrderId"],
            gatewayPaymentId="pay_fake",
            signature="0" * 64,
        ),
        400,
    )
    assert api(owner, path)["status"] == "PENDING_PAYMENT"
    sql("UPDATE purchase SET expires=NOW()-INTERVAL 1 SECOND WHERE id=" + binary(pid))
    wait(lambda: sql("SELECT state FROM purchase WHERE id=" + binary(pid)) == "EXPIRED")
    assert sql("SELECT reserved FROM product WHERE id=" + binary(last)) == "0"
    newer = api(loser, "checkouts", draft(loser))["purchaseId"]
    sql(
        "UPDATE mock_charge SET state='captured',gateway_payment='pay_mock_"
        + mid
        + "' WHERE gateway_order=(SELECT gateway_order FROM payment WHERE id="
        + binary(mid)
        + ")"
    )
    wait(
        lambda: api(owner, path + "/payments")["items"][0]["status"]
        == "REFUND_REQUIRED"
    )
    assert sql("SELECT reserved FROM product WHERE id=" + binary(last)) == "1"
    assert not api(owner, path + "/invoices")["items"]
    assert (
        api(admin, pay + "/reconciliation", dict(reason="late"))["status"]
        == "REFUND_REQUIRED"
    )
    late = api(owner, path)["orders"][0]
    api(
        admin,
        pay + "/refunds",
        dict(sellerOrderId=late["sellerOrderId"], amount="23.00", reason="Late"),
    )
    sql("UPDATE purchase SET expires=NOW()-INTERVAL 1 SECOND WHERE id=" + binary(newer))
    print(
        "Two independent buyers raced for one unit, forged callbacks denied, late capture held and refunded"
    )
    p = product(a, "Bottle", "10.10", 4)
    q = product(b, "Bowl", "50.00", 2)
    basket(x, p, 2)
    basket(x, q, 1)
    old = draft(x)
    api(
        a, "products/" + p, dict(title="Bottle", price="10.10", stock=1), method="PATCH"
    )
    api(x, "checkouts", old, 409)
    api(
        a, "products/" + p, dict(title="Bottle", price="10.10", stock=4), method="PATCH"
    )
    old = draft(x)
    api(x, "checkouts", dict(old, total="0.01"), 400)
    api(x, "checkouts", dict(old, addressId=addr[y]), 403)
    api(
        a, "products/" + p, dict(title="Bottle", price="10.11", stock=4), method="PATCH"
    )
    api(x, "checkouts", old, 409)
    body = draft(x)
    key = uid()
    order = api(x, "checkouts", body, key=key)
    assert order == api(x, "checkouts", body, key=key) and order["total"] == "70.22"
    pid = order["purchaseId"]
    path = "purchases/" + pid
    assert api(x, "purchases")["items"][0]["purchaseId"] == pid
    api(y, path + "/payments", status=404, method="POST")
    m = api(x, path + "/payments", method="POST")
    pay = "payments/" + m["paymentId"]
    capture = api(x, pay + "/mock-capture", method="POST")
    api(x, pay + "/verification", dict(capture, gatewayOrderId="order_wrong"), 400)
    post, raw = hook(capture["gatewayOrderId"], capture["gatewayPaymentId"], 7022)
    post(401, body=raw + b" ")
    assert post(202) == post(202)
    post(202, key=uid())
    assert api(x, pay + "/verification", capture)["status"] == "VERIFIED_CAPTURED"
    assert sql("SELECT COUNT(*) FROM outbox WHERE aggregate_ref=" + binary(pid)) == "2"
    assert sql("SELECT stock FROM product WHERE id=" + binary(p)) == "2"
    parts = api(x, path)["orders"]
    assert len(parts) == 2 and sum(Decimal(o["subtotal"]) for o in parts) == Decimal(
        "70.22"
    )
    A = next(o for o in parts if o["subtotal"] == "20.22")
    B = next(o for o in parts if o != A)
    invoices = api(x, path + "/invoices")["items"]
    assert len(invoices) == 2
    api(
        a, "products/" + p, dict(title="Edited", price="14.00", stock=2), method="PATCH"
    )
    assert invoices == api(x, path + "/invoices")["items"]
    assert len(api(a, "seller-orders")["items"]) == 1
    sp = "seller-orders/" + A["sellerOrderId"]
    api(b, sp, dict(status="PROCESSING", tracking="Test"), 404, "PATCH")
    api(a, sp, dict(status="DELIVERED", tracking="Test"), 409, "PATCH")
    api(
        y,
        "seller-orders/" + B["sellerOrderId"] + "/cancellations",
        dict(reason="wrong"),
        404,
    )
    api(
        x,
        "seller-orders/" + B["sellerOrderId"] + "/cancellations",
        dict(reason="changed"),
    )

    def refund(o, amount):
        return dict(sellerOrderId=o["sellerOrderId"], amount=amount, reason="test")

    api(x, pay + "/refunds", refund(B, "20.00"), 403)
    k = uid()
    r = api(admin, pay + "/refunds", refund(B, "20.00"), key=k)
    assert r == api(admin, pay + "/refunds", refund(B, "20.00"), key=k)
    api(admin, pay + "/refunds", refund(B, "30.01"), 409)
    api(admin, pay + "/refunds", refund(B, "30.00"))
    for status in ["PROCESSING", "SHIPPED", "DELIVERED"]:
        api(a, sp, dict(status=status, tracking="Test"), method="PATCH")
    line = A["items"][0]["orderLineId"]
    assert api(x, "products/" + p)["eligibleLines"] == [line]
    assert api(a, "sellers/me/sales")["items"][0]["total"] == "20.22"
    ret = api(x, sp + "/returns", dict(orderLineId=line, quantity=1, reason="Test"))[
        "returnId"
    ]
    api(a, "returns/" + ret + "/decisions", dict(decision="APPROVE", reason="Received"))
    api(admin, pay + "/refunds", refund(A, "10.11"))
    assert api(a, "sellers/me/sales")["items"][0]["total"] == "10.11"
    settle = dict(sellerOrderId=A["sellerOrderId"], reason="window elapsed")
    api(admin, "settlements", settle, 409)
    sql(
        "UPDATE seller_order SET delivered=NOW()-INTERVAL 8 DAY WHERE id="
        + binary(A["sellerOrderId"])
    )
    api(admin, "settlements", settle)
    api(admin, "settlements", settle, 409)
    api(a, pay + "/ledger", status=403)
    ledger = api(admin, pay + "/ledger")
    assert ledger["refunded"] == "60.11"
    for part in ledger["orders"]:
        assert (
            sum(Decimal(e["credit"]) - Decimal(e["debit"]) for e in part["entries"])
            == 0
        )
    assert api(admin, "reconciliation")["items"]
    print(
        "Multi-vendor checkout, verified webhook replay, snapshots, isolation, returns, refund limits, authoritative sales and balanced ledger passed"
    )
    # Render checkout, payment, invoice, seller tracking and finance views.
    basket(x, p, 1)
    x.set_viewport_size(dict(width=375, height=812))
    x.goto(iam["BASE"] + "/citizen")

    def panel(page):
        region = page.get_by_role("region", name="Orders and payments")
        region.get_by_role("button", name="Open orders").click()
        return region

    ux = panel(x)
    ux.get_by_role("button", name="Review cart for checkout").click()
    ux.get_by_label("Delivery address").fill("Synthetic local fixture")
    ux.get_by_role("button", name="Reserve and place order").click()
    ux.get_by_role("button", name="Test payment", exact=False).click()
    ux.locator("summary").filter(has_text="Invoice").first.click()
    ux.get_by_text("Print order and invoices").wait_for()
    now = api(x, "purchases")["items"][0]["purchaseId"]
    order = api(x, "purchases/" + now)["orders"][0]
    a.goto(iam["BASE"] + "/seller")
    seller = panel(a)
    seller.get_by_label("Tracking reference").first.fill("LOCAL")
    seller.get_by_role("button", name="Mark PROCESSING").first.click()
    seller.get_by_role("button", name="Mark SHIPPED").first.wait_for()
    assert api(x, "purchases/" + now)["status"] == "PROCESSING"
    admin.goto(iam["BASE"] + "/admin")
    finance = panel(admin)
    finance.get_by_role("button", name=pay.split("/")[1], exact=False).click()
    finance.get_by_text("SIMULATED_SETTLEMENT", exact=False).wait_for()
    print(
        "Rendered mobile checkout, mock capture, invoice, seller tracking and finance ledger passed"
    )


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path="/usr/bin/chromium", headless=True)
        run(browser)
        browser.close()
