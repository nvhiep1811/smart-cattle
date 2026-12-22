"""Playwright + local Chrome, isolated Vite and synthetic API responses only."""
import subprocess
from pathlib import Path
from urllib.parse import parse_qs, urlparse

from playwright.sync_api import expect, sync_playwright

ORIGIN = "http://127.0.0.1:46218"
TIME = "2026-12-20T08:00:00"


def exercise(page, locale, count):
    pending = [
        dict(id=str(i), reporterId="worker", cattleCode=f"QA-{i}", soldAt=TIME,
             receivedAt=TIME + "Z", saleId="sale",
             report=dict(photoCount=0, observation=dict(observedAt=TIME, symptoms="QA symptom")))
        for i in range(count)
    ]
    reviewed = []

    def handle(route):
        req = route.request
        if not req.url.startswith(ORIGIN + "/"):
            return route.abort()
        url = urlparse(req.url)
        if "/late-health-reports" not in url.path:
            return route.continue_()
        if req.method == "POST":
            assert req.headers.get("idempotency-key")
            assert req.post_data_json == {"note": "QA note"}
            row = next(r for r in pending if r["id"] == url.path.split("/")[-2])
            pending.remove(row)
            reviewed.append(dict(**row, reviewNote="QA note", reviewedAt=TIME + "Z"))
            data = {"id": row["id"]}
        else:
            query = parse_qs(url.query)
            offset = int(query["page"][0]) * 20
            rows = reviewed if query["reviewed"] == ["true"] else pending
            data = rows[offset:offset + 20]
        route.fulfill(json={"success": True, "data": data, "code": "SUCCESS"})

    page.route("**/*", handle)
    page.goto(f"{ORIGIN}/__late-reports#{locale}")
    page.get_by_role("button").first.click()
    cards = page.locator("article")
    expect(cards).to_have_count(min(count, 20))
    forward = page.get_by_role("button", name="Trang sau" if locale == "vi" else "Next", exact=False)
    if count > 20:
        expect(forward).to_be_enabled()
        forward.click()
        expect(cards.first).to_contain_text("QA-20")
    expect(forward).to_be_disabled()
    expect(cards.first).to_contain_text("QA symptom")
    cards.first.locator("textarea").fill(" QA note ")
    cards.first.locator("button[type=submit]").click()
    expect(cards).to_have_count(19 if count == 40 else min(20, count - 1))
    page.locator("button[aria-pressed=false]").click()
    expect(cards.first).to_contain_text("QA note")
    assert len(reviewed) == 1 and len(pending) == count - 1
    print("PASS", locale, count)


if __name__ == "__main__":
    app = Path(__file__).resolve().parents[1]
    server = subprocess.Popen(["node", "tests/late-reports-preview.mjs"], cwd=app, stdout=subprocess.PIPE)
    try:
        if not any(b"Ready for late report tests" in line for line in server.stdout):
            raise RuntimeError("Vite fixture failed to start")
        with sync_playwright() as pw:
            browser = pw.chromium.launch(channel="chrome", args=["--disable-background-networking"])
            for locale, width in [("vi", 390), ("en", 1280)]:
                for count in (20, 21, 40, 1):
                    page = browser.new_page(viewport={"width": width, "height": 850})
                    exercise(page, locale, count)
                    page.close()
            browser.close()
    finally:
        server.terminate()
        server.wait(timeout=10)
