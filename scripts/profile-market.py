"""Bounded loopback-only benchmark using independent Chromium storage contexts."""

import asyncio, math, os, runpy, secrets, sys, time, uuid
from playwright.async_api import async_playwright

iam = runpy.run_path("scripts/check-identity.py")
base = iam["BASE"]
paths = ["wishlist", "cart", "products?limit=5"]


async def action(page, path, body=None, method="POST"):
    return await page.evaluate(
        """async ([path,data,method])=>{
      const c=await(await fetch('/api/csrf')).json()
      const r=await fetch('/api/v1/identity/'+path,{method,headers:{[c.header]:c.token,'Idempotency-Key':crypto.randomUUID(),'Content-Type':'application/json'},body:JSON.stringify(data)})
      if(!r.ok)throw Error(path+' '+r.status)
    }""",
        [path, body, method],
    )


async def login(browser, pair, create):
    context = await browser.new_context()
    page = await context.new_page()
    email, password = pair
    if create:
        await page.goto(base)
        await action(page, "registrations", dict(email=email, password=password))
        await action(page, "verifications", dict(token=iam["code"](email, "VERIFY")))
    await page.goto(base + "/oauth2/authorization/eco")
    await page.locator("#username").fill(email)
    await page.locator("#password").fill(password)
    await page.locator("button").click()
    await page.wait_for_url(base + "/profile")
    await page.get_by_text("Your profile").wait_for()
    return page


async def read(page, path):
    return await page.evaluate(
        """async path=>{
      const url='/api/v1/commerce/'+path
      const t=performance.now()
      try{
        const r=await fetch(url,{signal:AbortSignal.timeout(12000),cache:'no-store'})
        const data=await r.json().catch(()=>({}))
        const end=performance.now()
        const timing=performance.getEntriesByName(location.origin+url).at(-1)
        return [r.status,end-t,Array.isArray(data.items),timing?.requestStart-timing?.fetchStart||0,timing?.connectEnd-timing?.connectStart||0]
      }catch{return [0,performance.now()-t,false,0,0]}
    }""",
        path,
    )


def summary(rows, seconds, browser=True):
    def pct(i, q):
        return round(sorted(r[i] for r in rows)[math.ceil(len(rows) * q) - 1], 2)

    ok = sum(r[0] == 200 and r[2] for r in rows)
    print(
        len(rows),
        "reads",
        len(rows) - ok,
        "errors",
        sum(r[0] == 503 for r in rows),
        "503",
        "p50/p95 ms",
        pct(1, 0.5),
        pct(1, 0.95),
        "goodput",
        round(ok / seconds, 2),
        flush=True,
    )
    if browser:
        print(
            "pre-request p95 ms",
            pct(3, 0.95),
            "positive connect durations",
            sum(r[4] > 0 for r in rows),
            flush=True,
        )
    if ok != len(rows):
        raise RuntimeError("Marketplace read failure")


async def main():
    pairs = [
        (str(uuid.uuid4()) + "@example.test", secrets.token_urlsafe(30))
        for _ in range(6)
    ]
    async with async_playwright() as pw:
        browser = await pw.chromium.launch(executable_path="/usr/bin/chromium")
        for phase in (
            ["baseline", "candidate"] if "--paired" in sys.argv else ["single"]
        ):
            pages = []
            for pair in pairs:
                pages.append(await login(browser, pair, phase != "candidate"))
            accounts = await asyncio.gather(
                *(
                    p.evaluate(
                        "async()=> (await (await fetch('/api/v1/identity/accounts/me')).json()).accountId"
                    )
                    for p in pages
                )
            )
            assert len(set(accounts)) == len(pairs) and all(accounts)
            print(phase, "six distinct accounts", flush=True)

            async def wave(index):
                return await asyncio.gather(
                    *(read(p, paths[(i + index) % 3]) for i, p in enumerate(pages))
                )

            for i in range(3):
                assert all(r[0] == 200 for r in await wave(i))
            await asyncio.sleep(3)
            await asyncio.to_thread(input, "Ready for measured waves. Press enter.\n")
            rows = []
            start = time.monotonic()
            for i in range(10):
                rows.extend(await wave(i))
            summary(rows, time.monotonic() - start)
            await asyncio.to_thread(
                input, "Measured waves complete. Press enter after snapshot.\n"
            )
            if phase == "baseline":
                for p in pages:
                    await p.context.close()
                await asyncio.to_thread(input, "Press enter when candidate is ready.\n")
            elif "--restriction" in sys.argv:
                admin = await login(
                    browser,
                    (os.environ["TEST_ADMIN_EMAIL"], os.environ["TEST_ADMIN_PASSWORD"]),
                    False,
                )
                await action(admin, "session/admin-factor", iam["proof"]())
                await action(
                    admin,
                    "accounts/" + accounts[0] + "/restrictions",
                    dict(
                        reason="Synthetic immediate restriction",
                        expires="2099-01-01T00:00:00Z",
                    ),
                )
                assert (await read(pages[0], "wishlist"))[0] in (401, 403)
                assert (await read(pages[1], "wishlist"))[0] == 200
                print("Immediate restriction and independent session passed")
        await browser.close()


async def target():
    # Close renderers after real interactive OAuth setup. Each request uses
    # its own context's cookie jar through the same loopback Gateway.
    from pathlib import Path
    import shutil

    async with async_playwright() as pw:
        browser = await pw.chromium.launch(executable_path="/usr/bin/chromium")
        users = []
        accounts = set()

        async def establish():
            pair = (str(uuid.uuid4()) + "@example.test", secrets.token_urlsafe(30))
            page = await login(browser, pair, True)
            context = page.context
            await page.close()
            r = await context.request.get(
                "http://localhost:8080/api/v1/identity/accounts/me", max_redirects=0
            )
            assert r.status == 200, r.status
            accounts.add((await r.json())["accountId"])
            return context

        async def one(c, path):
            t = time.monotonic()
            try:
                r = await c.request.get(
                    "http://localhost:8080/api/v1/commerce/" + path,
                    timeout=12000,
                    max_redirects=0,
                )
                valid = r.status == 200 and isinstance(
                    (await r.json()).get("items"), list
                )
                return r.status, (time.monotonic() - t) * 1000, valid, 0, 0
            except Exception:
                return 0, (time.monotonic() - t) * 1000, False, 0, 0

        for _ in range(25):
            if (
                shutil.disk_usage(".").free < 400 * 1024**2
                or int(Path("/sys/fs/cgroup/memory.current").read_text())
                > 6.5 * 1024**3
            ):
                raise RuntimeError("resource guard")
            users.extend(await asyncio.gather(establish(), establish()))
            assert len(accounts) == len(users)
            if len(users) % 10 == 0:
                print(len(users), "independent sessions", flush=True)
        await asyncio.sleep(5)
        await asyncio.to_thread(input, "Ready for 50 users. Press enter.\n")
        rows = []
        t = time.monotonic()
        for wave in range(3):
            batch = await asyncio.gather(
                *(one(c, paths[(i + wave) % 3]) for i, c in enumerate(users))
            )
            rows.extend(batch)
            if sum(not r[2] for r in batch) > 2:
                break
        summary(rows, time.monotonic() - t, browser=False)
        await browser.close()


if __name__ == "__main__":
    if not __debug__:
        sys.exit("Assertions required")
    asyncio.run(target() if "--target" in sys.argv else main())
