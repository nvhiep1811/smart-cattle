"""Opt-in Chromium acceptance for the Core HTTPS test fixture; no live OAuth client."""

import base64
import hashlib
import json
import re
import secrets
import sys
from urllib.parse import parse_qs, urlencode, urlsplit

from playwright.sync_api import expect, sync_playwright


def run_browser_flow(browser, settings, callback, tag):
    issuer = settings["issuer"]
    origin = f"https://{urlsplit(issuer).netloc}"
    state = secrets.token_urlsafe(24)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(secrets.token_bytes(48)).digest()).decode().rstrip("=")
    authorize = issuer + "/oauth2/authorize?" + urlencode({
        "client_id": settings["clientId"],
        "response_type": "code",
        "redirect_uri": callback,
        "resource": issuer + "/mcp",
        "scope": "mcp.read",
        "state": state,
        "code_challenge": challenge,
        "code_challenge_method": "S256",
    })

    with browser.new_context(locale="vi-VN") as context:
        # The callback is a fixture, so nothing is sent to an external service.
        context.route(lambda url: url.startswith(callback + "?"), lambda route: route.fulfill(
            status=200, content_type="text/plain", body="Fixture callback received"))
        page = context.new_page()
        page.set_default_timeout(10_000)
        policy_errors = []
        page.on("console", lambda message: policy_errors.append(True)
                if message.type == "error" and "Content Security Policy" in message.text else None)
        login = page.goto(authorize)
        assert login and login.status == 200 and urlsplit(page.url).path.endswith("/mcp/login"), "login-page"
        page.locator("#username").fill(settings["username"])
        page.locator("#password").fill(settings["password"])
        with page.expect_response(lambda r: r.request.method == "POST" and r.url == issuer + "/mcp/login") as login_post:
            page.locator("button[type=submit]").click()
        assert login_post.value.status == 302, "login-post"
        assert login_post.value.request.header_value("origin") == origin, "browser-login-origin"
        assert urlsplit(page.url).path.endswith("/mcp/consent"), "consent-navigation"
        page.select_option("#farm", settings["farmId"])
        if tag == "HTTPS":
            page.screenshot(path=settings["proofFile"])
        with page.expect_response(lambda r: r.url.startswith(callback + "?")) as callback_response:
            with page.expect_response(lambda r: r.request.method == "POST"
                    and r.url == issuer + "/mcp/consent") as consent_post:
                page.locator("button[value=approve]").click()
        assert consent_post.value.status == 303, "consent-post"
        assert consent_post.value.request.header_value("origin") == origin, "browser-consent-origin"
        assert callback_response.value.status == 200, "callback-response"
        request = callback_response.value.request
        assert request.method == "GET", "callback-method"
        parsed = parse_qs(urlsplit(request.url).query)
        assert parsed.get("state") == [state] and len(parsed.get("code", [])) == 1, "callback-parameters"
        assert not request.header_value("referer"), "callback-no-cross-origin-referer"
        expect(page.get_by_text("Fixture callback received", exact=True)).to_be_visible()
        if tag == "HTTPS":
            page.set_viewport_size({"width": 375, "height": 760})
            connections = page.goto(issuer + "/mcp/connections")
            assert connections and connections.status == 200, "connections-page"
            expect(page.get_by_role("heading", name="Kết nối AI của bạn")).to_be_visible()
            card = page.locator("section.panel").first
            expect(card.get_by_text("Đọc dữ liệu trong phạm vi quyền hiện có của bạn", exact=True)).to_be_visible()
            expect(card.get_by_text("Hết hạn (UTC):", exact=True)).to_be_visible()
            expect(card.locator("time")).to_have_text(re.compile(r"\d{2}/\d{2}/\d{4} \d{2}:\d{2}"))
            icon = page.locator("link[rel=icon]")
            assert icon.evaluate("""async link => {
                const img = new Image();
                img.src = link.href;
                await img.decode();
                return img.naturalWidth === 32 && img.naturalHeight === 32;
            }"""), "Png favicon decodes under the real browser CSP"
            page.keyboard.press("Tab")
            expect(card.get_by_role("button", name="Thu hồi kết nối này")).to_be_focused()
            assert page.evaluate("document.documentElement.scrollWidth === document.documentElement.clientWidth"), "connections mobile width"
        assert not policy_errors, "browser-csp"
        metadata = page.goto(issuer + "/.well-known/oauth-protected-resource")
        assert metadata and metadata.status == 200, "protected-resource-metadata"
        assert metadata.json().get("scopes_supported") == ["mcp.read"], "read-only scope advertisement"
    print(f"{tag}: login and consent reached the registered callback", flush=True)


def main():
    settings = json.load(sys.stdin)
    issuer = urlsplit(settings["issuer"])
    if issuer.scheme != "https" or issuer.hostname != "127.0.0.1" or issuer.path != "/api/v1":
        raise SystemExit("Browser fixture requires a loopback HTTPS issuer")
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel="chrome",
            args=["--ignore-certificate-errors-spki-list=" + settings["certificateSpki"]])
        try:
            for tag, url in (("HTTPS", settings["httpsCallback"]), ("Loopback", settings["loopbackCallback"])):
                try:
                    run_browser_flow(browser, settings, url, tag)
                except AssertionError as failure:
                    raise SystemExit(f"{tag} failed: {failure}") from None
                except Exception as failure:
                    # Playwright exceptions can contain URL query parameters, including short-lived codes.
                    raise SystemExit(f"{tag} failed: {type(failure).__name__}") from None
        finally:
            browser.close()


if __name__ == "__main__":
    main()
