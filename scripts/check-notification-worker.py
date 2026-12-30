"""Loopback Chromium push simulation. No push service or subscription is contacted."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Thread
from playwright.sync_api import sync_playwright

public = Path(__file__).resolve().parents[1] / "frontend/public"
with ThreadingHTTPServer(("127.0.0.1", 0), partial(SimpleHTTPRequestHandler, directory=str(public))) as server:
    Thread(target=server.serve_forever, daemon=True).start()
    origin = "http://127.0.0.1:" + str(server.server_port)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path="/usr/bin/chromium", args=["--disable-background-networking"])
        context = browser.new_context(permissions=["notifications"])
        page = context.new_page()
        page.goto(origin)
        session = context.new_cdp_session(page)
        registrations = []
        session.on("ServiceWorker.workerRegistrationUpdated", lambda e: registrations.extend(e["registrations"]))
        session.send("ServiceWorker.enable")
        page.evaluate("""async () => {
          await navigator.serviceWorker.register('/notification-sw.js');
          await navigator.serviceWorker.ready;
          if (!window.PushManager) throw Error('Push API unavailable');
        }""")
        registration = next(r for r in registrations if r["scopeURL"] == origin + "/")
        session.send("ServiceWorker.deliverPushMessage", dict(origin=origin, registrationId=registration["registrationId"], data="private fixture"))
        page.wait_for_function("""async () => (await (await navigator.serviceWorker.ready).getNotifications()).length === 1""",timeout=6000)
        assert page.evaluate("""async () => {
          const [n] = await (await navigator.serviceWorker.ready).getNotifications();
          n.close();
          return n.title === 'EcoTrack' && n.body === 'Open your inbox to check for updates.';
        }""")
        browser.close()
        print("Chromium simulated push displayed a generic notification")
    server.shutdown()
