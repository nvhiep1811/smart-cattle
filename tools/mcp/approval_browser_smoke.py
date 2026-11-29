"""Render the exact response from the disposable Core approval fixture in Chrome."""

import json
import faulthandler
import sys

from playwright.sync_api import expect, sync_playwright


def main():
    faulthandler.dump_traceback_later(38, exit=True)
    fixture = json.load(sys.stdin.buffer)
    url = "https://approval-fixture.invalid/"
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel="chrome", timeout=18000, args=["--disable-background-networking"])
        try:
            page = browser.new_page(viewport={"width": 375, "height": 760})
            errors = []
            page.on("console", lambda message: errors.append(message.type) if message.type in {"error", "warning"} else None)
            page.on("pageerror", lambda error: errors.append("pageerror"))

            def route_request(route):
                if route.request.url == url and route.request.method == "GET":
                    route.fulfill(status=200, headers={"Content-Type": "text/html; charset=utf-8",
                                  "Content-Security-Policy": fixture["csp"]}, body=fixture["html"])
                else:
                    route.abort()

            page.route("**/*", route_request)
            page.goto(url, wait_until="domcontentloaded", timeout=9000)
            expect(page.get_by_role("heading", name="Phê duyệt đề xuất")).to_be_visible()
            expect(page.locator("#preview-farm")).to_contain_text("Fixture CSS Farm")
            expect(page.locator("main")).to_have_css("max-width", "768px")
            expect(page.locator(".preview-value").first).to_have_css("white-space", "pre-wrap")
            approval = page.get_by_role("button", name="Phê duyệt và thực thi")
            for _ in range(5):
                page.keyboard.press("Tab")
                if approval.evaluate("button => button === document.activeElement"):
                    break
            expect(approval).to_be_focused()
            expect(approval).to_have_css("outline-width", "3px")
            assert page.locator("body").evaluate("body => body.scrollWidth === document.documentElement.clientWidth")
            assert not errors, "Unexpected Chrome console or page error"
            page.screenshot(path=fixture["screenshot"], full_page=True)
        finally:
            browser.close()
    faulthandler.cancel_dump_traceback_later()
    print("Chrome: bound farm, applied CSS, mobile width and keyboard focus verified")


if __name__ == "__main__":
    main()
