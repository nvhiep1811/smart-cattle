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
            heading = page.get_by_role("heading", name="Phê duyệt đề xuất")
            expect(heading).to_be_visible()
            expect(heading).to_have_css("text-align", "center")
            expect(page.locator("#preview-farm")).to_contain_text("Fixture CSS Farm")
            expect(page.locator(".preview-value").first).to_have_css("white-space", "pre-wrap")
            details = page.locator("details")
            expect(details.locator("summary")).to_be_visible()
            assert not details.evaluate("element => element.open"), "Technical details must start collapsed"

            approval = page.get_by_role("button", name="Phê duyệt và thực thi")
            reject = page.get_by_role("button", name="Từ chối")
            for _ in range(5):
                page.keyboard.press("Tab")
                if approval.evaluate("button => button === document.activeElement"):
                    break
            expect(approval).to_be_focused()
            assert approval.evaluate("""button => {
                const style = getComputedStyle(button);
                return style.outlineStyle !== 'none' && parseFloat(style.outlineWidth) >= 2;
            }"""), "Keyboard focus must have a visible outline"
            approve_box, reject_box = approval.bounding_box(), reject.bounding_box()
            assert approve_box and reject_box, "Both decisions must be visible"
            assert reject_box["y"] >= approve_box["y"] + approve_box["height"], "Mobile decisions must stack"
            assert abs(approve_box["x"] - reject_box["x"]) <= 1, "Mobile decisions must be aligned"
            assert page.evaluate("document.documentElement.scrollWidth === document.documentElement.clientWidth")
            page.screenshot(path=fixture["screenshot"], full_page=True)

            page.set_viewport_size({"width": 1024, "height": 760})
            approve_box, reject_box = approval.bounding_box(), reject.bounding_box()
            main_box = page.locator("main").bounding_box()
            assert approve_box and reject_box and main_box, "Desktop decisions must stay visible"
            assert abs(approve_box["y"] - reject_box["y"]) <= 1, "Desktop decisions must share a row"
            actions_center = (approve_box["x"] + reject_box["x"] + reject_box["width"]) / 2
            assert abs(actions_center - (main_box["x"] + main_box["width"] / 2)) <= 1, "Desktop decisions must be centered"
            assert not errors, "Unexpected Chrome console or page error"
        finally:
            browser.close()
    faulthandler.cancel_dump_traceback_later()
    print("Chrome: bound farm, applied CSS, mobile width and keyboard focus verified")


if __name__ == "__main__":
    main()
