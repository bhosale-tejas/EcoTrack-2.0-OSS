"""Confidential-client checks against disposable loopback Identity only. Never log grants."""

import os
import secrets
from playwright.sync_api import sync_playwright
from authlib.integrations.httpx_client import OAuth2Client
from authlib.integrations.base_client.errors import OAuthError

ISSUER = "http://localhost:8081"
CALLBACK = "http://localhost:5173/login/oauth2/code/eco"


def local_login(url):
    # This isolated browser has no BFF login state. The test client validates
    # its own state and completes the code exchange using Authlib.
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path="/usr/bin/chromium")
        page = browser.new_page()
        page.goto(url)
        page.locator("#username").fill(os.environ["TEST_ADMIN_EMAIL"])
        page.locator("#password").fill(os.environ["TEST_ADMIN_PASSWORD"])
        with page.expect_request(CALLBACK + "**") as response:
            page.locator("button").click()
        result = response.value.url
        browser.close()
        return result


def run():
    token_url = ISSUER + "/oauth2/token"
    with OAuth2Client(
        "eco",
        os.environ["BFF_SECRET"],
        redirect_uri=CALLBACK,
        scope="openid identity",
        code_challenge_method="S256",
        trust_env=False,
        timeout=15,
    ) as client:
        verifier = secrets.token_urlsafe(48)
        url, state = client.create_authorization_url(
            ISSUER + "/oauth2/authorize", code_verifier=verifier
        )
        assert "code_challenge_method=S256" in url
        redirected = local_login(url)
        original = client.fetch_token(
            token_url,
            authorization_response=redirected,
            state=state,
            code_verifier=verifier,
        )
        assert 585 <= original["expires_in"] <= 600
        if os.getenv("CHECK_NATURAL_EXPIRY") == "1":
            import time
            import httpx

            # Use raw requests so the client cannot refresh on expiry.
            with httpx.Client(trust_env=False, timeout=15) as raw:
                headers = {"Authorization": "Bearer " + original["access_token"]}
                url = ISSUER + "/api/v1/identity/accounts/me"
                assert raw.get(url, headers=headers).status_code == 200
                print("Waiting for natural access expiry", flush=True)
                time.sleep(original["expires_in"] + 2)
                assert raw.get(url, headers=headers).status_code == 401
                print("Expired access denied")
        first = original["refresh_token"]
        replacement = client.refresh_token(token_url, refresh_token=first)
        assert replacement["refresh_token"] != first
        assert client.get(ISSUER + "/api/v1/identity/accounts/me").status_code == 200
        try:
            client.refresh_token(token_url, refresh_token=first)
        except OAuthError as error:
            assert error.error == "invalid_grant"
        else:
            raise AssertionError("Previously rotated refresh token was accepted")
        assert client.get(ISSUER + "/api/v1/identity/accounts/me").status_code == 401
        print(
            "S256, access lifetime, live refresh rotation and family revocation passed"
        )
    with OAuth2Client(
        "identity-reader",
        os.environ["SERVICE_SECRET"],
        scope="identity.check",
        trust_env=False,
        timeout=15,
    ) as machine:
        machine.fetch_token(token_url, grant_type="client_credentials")
        assert machine.get(ISSUER + "/api/v1/identity/accounts/me").status_code == 403
        print("Machine scope isolation passed")


if __name__ == "__main__":
    run()
