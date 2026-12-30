"""Synthetic loopback integration suite. Use only a disposable Commerce database."""

import base64, json, os, re, secrets, struct, subprocess, uuid, zlib, runpy
from playwright.sync_api import sync_playwright
import jsonschema

iam = runpy.run_path("scripts/check-identity.py")
login, call, code = map(iam.get, ["login", "call", "code"])


def uid():
    return str(uuid.uuid4())


def sql(query):
    return (
        subprocess.check_output(
            [
                "docker",
                "exec",
                "-i",
                os.environ.get("COMMERCE_MYSQL", "eco11-mysql-1"),
                "sh",
                "-c",
                "MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -N -uroot ecotrack_commerce",
            ],
            input=query.encode(),
        )
        .decode()
        .strip()
    )


def binary(id):
    return "UNHEX('" + uuid.UUID(id).hex + "')"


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
 const r=await fetch('/api/v1/commerce/'+path,{method,headers,body})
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
    op = iam["SPEC"]["paths"]["/api/v1/commerce/" + route][m.lower()]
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

    s, _, _ = new(True)
    label = "Refill " + uid()[:8]
    cat = api(s, "categories", dict(name=label))["categoryId"]
    api(s, "categories/" + cat, dict(name=label + " range"), method="PATCH")
    assert api(s, "categories")["items"][0]["categoryId"] == cat
    api(s, "files", "ZmFrZQ==", 400)
    img = upload(s)
    base = dict(
        title=label,
        price="123.00",
        stock=4,
        threshold=5,
        description="Synthetic bottle",
        categoryId=cat,
        imageIds=[img],
    )
    for bad in [
        dict(price="-1.00"),
        dict(stock=-1),
        dict(stock=1.2),
        dict(price="1.234"),
        dict(seller=uid()),
    ]:
        api(s, "products", {**base, **bad}, 400)
    key = uid()
    result = api(s, "products", base, key=key)
    assert api(s, "products", base, key=key) == result
    api(s, "products", dict(base, stock=7), 409, key=key)
    id = result["productId"]
    path = "products/" + id
    second = api(
        s, "products", dict(base, title=label + " spare", imageIds=[], stock=20)
    )["productId"]
    assert api(s, "sellers/me/inventory?filter=low")["items"][0]["productId"] == id
    api(s, path, dict(base, version=1), method="PATCH")
    api(s, path, dict(base, version=1), 409, "PATCH")
    api(s, "categories/" + cat, status=409, method="DELETE")
    other, _, _ = new(True)
    assert api(other, "sellers/me/inventory")["items"] == []
    api(other, path, dict(title="Wrong", price="1.00", stock=3), 404, "PATCH")
    api(other, path, status=404, method="DELETE")
    api(other, "categories/" + cat, status=404, method="DELETE")
    print(
        "Approved sellers, category and product CRUD, isolation, image and validation passed"
    )
    offer = dict(
        productId=id,
        discount="23.00",
        starts="2020-01-01T00:00:00Z",
        ends="2099-01-01T00:00:00Z",
    )
    api(other, "offers", offer, 404)
    api(s, "offers", dict(offer, discount="124.00"), 400)
    oid = api(s, "offers", offer)["offerId"]
    api(s, "offers", offer, 409)
    assert api(s, "sellers/me/offers")["items"][0]["offerId"] == oid
    b, email, pwd = new()
    buyer = call(b, "accounts/me")["accountId"]
    api(b, "products", base, 403)
    api(b, "sellers/me/sales", status=403)
    api(b, "products?sort=invalid", status=400)
    q = "products?limit=1&categoryId=" + cat
    first = api(b, q)
    assert first["items"][0] != api(b, q + "&cursor=" + first["nextCursor"])["items"][0]
    assert (
        api(b, "products?filter=offers&min=99&max=101&q=" + label.split()[1])["items"][
            0
        ]["price"]
        == "100.00"
    )
    assert api(b, path)["imageIds"] == [img]

    def preview(status):
        assert (
            b.evaluate(
                """async id=>{const r=await fetch('/api/v1/commerce/files/'+id);if(r.ok && (new Uint8Array(await r.arrayBuffer()))[0]!==137)throw Error('Invalid preview');return r.status}""",
                img,
            )
            == status
        )

    preview(200)
    tested.add(
        iam["SPEC"]["paths"]["/api/v1/commerce/files/{id}"]["get"]["operationId"]
    )
    api(b, "cart/" + id, dict(quantity=5), 409, "PUT")
    api(b, "cart/" + id, dict(quantity=2), method="PUT")
    api(b, "wishlist/" + id, method="PUT")
    b.context.close()
    b = browser.new_page()
    login(b, email, pwd)
    assert api(b, "cart")["items"][0]["subtotal"] == "200.00"
    assert api(b, "wishlist")["items"][0]["productId"] == id
    api(s, "offers/" + oid, method="DELETE")
    api(s, path, dict(base, stock=1), method="PATCH")
    item = api(b, "cart")["items"][0]
    assert not item["valid"] and item["price"] == "123.00"
    print(
        "Catalog, pagination, discounts, persistent basket and stock/price refresh passed"
    )
    review = path + "/reviews"
    line = uid()
    data = dict(orderLineId=line, rating=5, comment="Reusable")
    api(b, review, data, 404)
    api(s, path, dict(base, stock=2, price="100.00"), method="PATCH")
    quote = api(b, "checkout-quote")
    address = call(b, "accounts/me/addresses", dict(address="Synthetic shop"))[
        "addressId"
    ]
    purchase = api(
        b, "checkouts", dict(addressId=address, cartVersion=quote["cartVersion"])
    )["purchaseId"]
    payment = api(b, "purchases/" + purchase + "/payments", method="POST")["paymentId"]
    capture = api(b, "payments/" + payment + "/mock-capture", method="POST")
    api(b, "payments/" + payment + "/verification", capture)
    part = api(b, "purchases/" + purchase)["orders"][0]
    line = part["items"][0]["orderLineId"]
    data["orderLineId"] = line
    assert not api(b, path)["eligibleLines"]
    for status in ("PROCESSING", "SHIPPED", "DELIVERED"):
        api(
            s,
            "seller-orders/" + part["sellerOrderId"],
            dict(status=status, tracking="Test"),
            method="PATCH",
        )
    assert api(b, path)["eligibleLines"] == [line]
    api(b, "products/" + second + "/reviews", data, 404)
    call(other, "session/role", dict(role="CITIZEN"), method="PUT")
    assert not api(other, "cart")["items"]
    api(other, review, data, 404)
    api(b, review, dict(data, rating=6), 400)
    rid = api(b, review, data)["reviewId"]
    api(b, review, data, 409)
    assert not api(b, review)["items"]
    decision = dict(decision="APPROVE", reason="Local test")
    api(s, "reviews/" + rid, decision, 403, "PATCH")
    assert rid in [r["reviewId"] for r in api(admin, "reviews")["items"]]
    api(admin, "reviews/" + rid, decision, method="PATCH")
    assert api(b, review)["items"][0]["rating"] == 5 and api(b, path)["ratings"] == 1
    assert api(s, "sellers/me/sales")["items"][0]["total"] == "200.00"
    call(other, "session/role", dict(role="SELLER"), method="PUT")
    assert not api(other, "sellers/me/sales")["items"]
    rid = api(
        b,
        "seller-orders/" + part["sellerOrderId"] + "/returns",
        dict(orderLineId=line, quantity=2, reason="Fixture"),
    )["returnId"]
    api(s, "returns/" + rid + "/decisions", decision)
    api(
        admin,
        "payments/" + payment + "/refunds",
        dict(
            sellerOrderId=part["sellerOrderId"],
            amount="200.00",
            reason="Approved return",
        ),
    )
    api(b, "cart/" + id, dict(quantity=1), method="PUT")
    assert not api(b, review)["items"] and not api(s, "sellers/me/sales")["items"]
    api(s, path, method="DELETE")
    api(b, path, status=404)
    api(b, "cart/" + id, dict(quantity=1), 404, "PUT")
    assert api(b, "cart")["items"][0]["archived"]
    preview(404)
    for resource in ["cart", "wishlist"]:
        api(b, resource + "/" + id, method="DELETE")
    api(s, "products/" + second, method="DELETE")
    api(s, "categories/" + cat, method="DELETE")
    print(
        "Verified purchase, moderation, seller analytics, revocation and archive passed"
    )
    # Use actual role dashboards for a second independent synthetic product.
    s.goto(iam["BASE"] + "/seller")
    panel = s.get_by_role("region", name="Green Marketplace")
    panel.get_by_text("Manage categories", exact=True).click()
    panel.get_by_label("Category name", exact=True).fill("Refillable")
    panel.get_by_role("button", name="Create category").click()
    panel.get_by_text("Marketplace updated.", exact=True).wait_for()
    panel.get_by_text("New product", exact=True).click()
    title = "Bottle " + uid()[:10]
    panel.get_by_label("Product name").fill(title)
    panel.get_by_label("Price in INR").fill("42.00")
    panel.get_by_label("Stock", exact=True).fill("3")
    panel.get_by_label("Product images").set_input_files(
        dict(name="fixture.png", mimeType="image/png", buffer=base64.b64decode(image()))
    )
    panel.get_by_role("button", name="Publish product").click()
    panel.get_by_role("heading", name=title).wait_for()
    panel.get_by_text("Low stock · 1 product", exact=True).wait_for()
    b.set_viewport_size(dict(width=375, height=800))
    b.goto(iam["BASE"] + "/citizen")
    ui = b.get_by_role("region", name="Green Marketplace")
    ui.get_by_label("Search products").fill(title)
    with b.expect_response(lambda r: "/commerce/products?q=" in r.url):
        ui.get_by_role("button", name="Apply filters").click()
    ui.get_by_role("article").filter(has_text=title).get_by_role(
        "button", name="View product"
    ).click()
    ui.get_by_text("Verified reviews", exact=True).wait_for()
    ui.get_by_label("Quantity").fill("2")
    ui.get_by_role("button", name="Add to cart", exact=True).click()
    ui.get_by_text("Marketplace updated.", exact=True).wait_for()
    ui.get_by_role("button", name="Cart", exact=True).click()
    ui.get_by_text(re.compile("Available subtotal.*84.00")).wait_for()
    ui.get_by_role("button", name="Remove from cart").click()
    ui.get_by_text("No items here.", exact=True).wait_for()
    print(
        "Rendered seller creation, low stock and mobile catalog, details and cart passed"
    )


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path="/usr/bin/chromium", headless=True)
        run(browser)
        browser.close()
        assert tested >= {
            a["operationId"]
            for p, ops in iam["SPEC"]["paths"].items()
            for a in ops.values()
            if a["x-requirement"].startswith("FR-05")
        }
        print(len(tested), "Marketplace and order operations passed")
