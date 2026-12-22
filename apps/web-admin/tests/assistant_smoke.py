"""Run with Python Playwright + local Chrome. No real account, farm, or Core service."""
import subprocess
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import sync_playwright, expect

app = Path(__file__).resolve().parents[1]
url = "http://127.0.0.1:46217/"
member = "10000000-0000-4000-8000-000000000001"
worker = {"id": member, "farmDisplayName": "Lê Mai", "status": "ACTIVE", "employeeCode": "NV01"}


def run(browser):
    page = browser.new_page(viewport={"width": 1440, "height": 900})
    page.set_default_timeout(10000)
    errors, requests, waiting, keys = [], [], [], []
    messages, proposals = [], []
    unavailable = False
    workers = [worker, {**worker, "id": member[:-1]+"2", "farmDisplayName": "Thu Hà"},
               {**worker, "id": member[:-1]+"3", "farmDisplayName": "Anh Minh"}]
    page.on("pageerror", lambda error: errors.append(str(error)))

    def mock(route):
        req = route.request
        path = urlsplit(req.url).path
        if not req.url.startswith(url):
            return route.abort()
        if path == "/src/hooks/useAuth.ts":
            return route.fulfill(content_type="text/javascript", body="""
                export const useAuth=()=>({user:{id:'1',fullName:'Lê An'}})
            """)
        if path == "/src/hooks/useFarmSession.ts":
            return route.fulfill(content_type="text/javascript", body="""
                export const useFarmSession=()=>({currentFarmId:'farm',
                  currentFarm:{name:'Trại đồng cỏ'},role:'FARM_OWNER'})
            """)
        if not path.startswith("/api/"):
            return route.continue_()
        if path.endswith("/action-proposals") and unavailable:
            return route.abort()
        if req.method == "POST":
            requests.append((path, req.post_data_json))
            if path.endswith(("/action-drafts", "/messages")):
                keys.append(req.headers["idempotency-key"])
                waiting.append(route)
                return
            if path.endswith("/confirm"):
                proposals[0]["proposal"]["confirmationStatus"] = "CONFIRMED_PENDING_EXECUTION"
                return route.fulfill(json={"success": True, "data": proposals[0]["proposal"]})
            if path.endswith("/execute"):
                if unavailable:
                    proposal["executionStatus"] = "SUCCEEDED"
                    return route.fulfill(json={"success": True, "data": proposal})
                return route.abort()
        data = {
            "workers": workers,
            "cattle": [{"id": "cow", "code": "BHX-B2-061"}],
            "overview": {"barns": [{"id": "barn", "name": "Vỗ béo"}]},
            "inventory": [],
            "entitlements": {},
            "ai-settings": {"mode": "PLATFORM"},
            "conversations": {"id": "chat", "messages": []} if req.method == "POST" else [],
            "chat": {"id": "chat", "messages": messages},
            "action-proposals": proposals,
        }.get(path.split("/")[-1], [])
        if isinstance(data, list) and not path.endswith("/inventory"):
            data = {"items": data, "page": {"totalPages": 1, "totalElements": len(data)}}
        route.fulfill(json={"success": True, "data": data})

    page.route("**/*", mock)
    page.goto(url + "__assistant", wait_until="commit", timeout=45000)
    assign = page.get_by_role("button", name="Nhờ làm Giao việc dọn máng ăn")
    try:
        expect(assign).to_be_visible(timeout=50000)
    except AssertionError:
        print(errors, page.locator("body").inner_text()[:500])
        raise
    cards = page.locator("ul").filter(has=assign).get_by_role("button")
    expect(cards).to_have_count(6)
    for width in (1440, 1080, 390, 320):
        page.set_viewport_size({"width": width, "height": 900})
        page.screenshot(path=app.parents[1] / f"tmp/assistant-smoke-{width}.png")
        metrics = cards.evaluate_all("""cards => cards.map(el => {
          const rect = el.getBoundingClientRect();
          return [rect.height, el.lastElementChild.getBoundingClientRect().top - rect.top,
            el.scrollWidth <= el.clientWidth && rect.right <= window.innerWidth];
        })""")
        assert all(m[2] for m in metrics), metrics
        assert len({m[0] for m in metrics}) == 1, metrics
        assert len({m[1] for m in metrics}) == 1, metrics
    assert not any("07:00" in label or "08:30" in label for label in cards.all_text_contents())
    assign.press("Enter")
    field = page.locator("textarea")
    expect(field).to_be_focused()
    assert "@Lê Mai" in field.input_value()
    assert not requests
    field.press("Enter")
    expect(page.get_by_text("Đang soạn đề xuất", exact=True)).to_be_visible()
    assert len(requests) == 2 and requests[-1][0].endswith("/action-drafts"), requests
    body = requests[-1][1]["content"]
    assert member in body and "dự kiến xong" in body and "07:45" in body and "08:00" in body
    waiting.pop().fulfill(status=503, json={"success":False, "code":"SERVICE_UNAVAILABLE"})
    page.get_by_role("button", name="Sửa câu").click()
    expect(field).to_be_focused()
    assert "@Lê Mai" in field.input_value()
    field.fill("Xin chào")
    page.get_by_role("radio", name="Hỏi").click()
    field.press("Enter")
    field.press("Enter")
    expect(page.get_by_text("Đang xử lý yêu cầu…", exact=True)).to_be_visible()
    assert len(waiting) == 1 and len(requests) == 3
    waiting.pop().fulfill(status=503, json={"success": False, "code": "SERVICE_UNAVAILABLE"})
    expect(page.get_by_role("button", name="Thử lại")).to_be_visible()

    now = datetime.now(timezone.utc)
    proposal = {
        "proposalId": "task", "toolName": "work_task.create", "conversationId": "chat",
        "proposedChanges": {"title": "Dọn máng ăn", "assignedMembershipId": member},
        "confirmationStatus": "PENDING", "executionStatus": "NOT_EXECUTED",
        "expiresAt": (now + timedelta(minutes=10)).isoformat(),
    }
    proposals.append({"createdAt": now.isoformat(), "proposal": proposal})
    messages.append({"id":"turn", "role":"ASSISTANT", "content":"Đề xuất", "createdAt":now.isoformat()})
    page.set_viewport_size({"width": 1440, "height": 900})
    page.reload()
    card = page.get_by_role("article")
    expect(card).to_contain_text("Bản nháp, chưa giao")
    expiry = proposal["expiresAt"]
    proposal["expiresAt"] = (now - timedelta(minutes=1)).isoformat()
    page.reload()
    expect(card).to_contain_text("Đề xuất đã hết hạn, chưa giao")
    expect(card.get_by_role("button", name="Xác nhận")).to_have_count(0)
    proposal["expiresAt"] = expiry
    page.reload()
    expect(card).to_contain_text("Bản nháp, chưa giao")
    card.get_by_role("button", name="Xác nhận").click()
    expect(card).to_contain_text("Đã xác nhận, chưa giao")
    card.get_by_role("button", name="Giao việc").click()
    expect(card.get_by_role("alert")).to_contain_text("Chưa xác minh")
    proposal["executionStatus"] = "SUCCEEDED"
    card.get_by_role("button", name="Kiểm tra trạng thái").click()
    expect(card).to_contain_text("Đã giao")
    expect(card.get_by_role("alert")).to_have_count(0)
    assert sum(path.endswith("/execute") for path, _ in requests) == 1
    proposal["executionStatus"] = "NOT_EXECUTED"
    page.reload()
    execute = card.get_by_role("button", name="Giao việc")
    expect(execute).to_be_visible()
    unavailable = True
    execute.click()
    expect(card).to_contain_text("Đã giao")
    expect(execute).to_have_count(0)
    unavailable = False

    proposals.clear()
    messages.clear()
    for tool in ["work.availability", "work.assignee.list"]:
        rows = [{"membershipId": w["id"], "displayName": w["farmDisplayName"]}
                if tool == "work.assignee.list" else
                {"membershipId": w["id"], "availabilityVerified": i != 2,
                 "state": "CONFLICT" if i == 1 else "AVAILABLE"}
                for i, w in enumerate(workers)]
        messages.append({"id":tool, "role":"ASSISTANT", "kind":"READ", "toolName":tool,
                         "content":"14:00–14:30" if tool == "work.availability" else "Đội trực",
                         "answered": True, "createdAt":now.isoformat(),
                         "data":{"items":rows, "page":{"totalElements":3},
                                 "windowFrom":"2026-12-22T14:00:00", "windowTo":"2026-12-22T14:30:00"}})
    page.reload()
    for w in workers:
        expect(page.get_by_text(w["farmDisplayName"], exact=True)).to_have_count(2)
    for expected in ("Không trùng lịch", "Trùng lịch", "Chưa xác minh lịch", "14:00–14:30"):
        expect(page.get_by_text(expected, exact=True)).to_be_visible()
    page.screenshot(path=app.parents[1] / "tmp/assistant-smoke-results.png")

    # Same conversation, real user interactions. The replies below are scripted Core fixtures.
    availability = messages[0]
    messages.clear()
    requests.clear()
    page.goto(url + "__assistant?c=chat")
    expect(assign).to_be_visible()
    field.fill("Bạn giúp được gì?")
    field.press("Enter")
    expect(page.get_by_text("Đang xử lý yêu cầu…", exact=True)).to_be_visible()
    waiting.pop().fulfill(status=503, json={"success": False, "code": "SERVICE_UNAVAILABLE"})
    page.get_by_role("button", name="Thử lại").click()
    expect(page.get_by_text("Đang xử lý yêu cầu…", exact=True)).to_be_visible()
    assert keys[-1] == keys[-2] and requests[-1] == requests[-2]

    def reply(content, kind="READ", tool=None, data=None, deadline=None):
        route = waiting.pop()
        cmd = route.request
        assert cmd.url.endswith("/chat/messages" if kind else "/chat/action-drafts")
        assert cmd.headers["x-farm-id"] == "farm"
        # Leave enough space for the conversation's legacy timestamp-based card pairing.
        stamp = (now + timedelta(seconds=len(messages) * 3)).isoformat()
        messages.append({"id": str(len(messages)), "role": "USER", "createdAt": stamp,
                         "content": cmd.post_data_json["content"]})
        messages.append({"id": str(len(messages)), "role": "ASSISTANT", "createdAt": stamp,
                         "kind": kind, "toolName": tool, "content": content,
                         "answered": bool(kind), "data": data})
        if deadline:
            for item in proposals:
                item["proposal"].update(confirmationStatus="REJECTED", superseded=True)
            changes = {"title": "Dọn máng ăn", "assignedMembershipId": member,
                       "scheduledAt": "2026-12-22T14:00", "busyUntil": "2026-12-22T14:30",
                       "dueAt": "2026-12-22T" + deadline}
            proposals.insert(0, {"createdAt": stamp, "proposal": {
                **proposal, "proposalId": str(len(messages)), "proposedChanges": changes,
                "executionStatus": "NOT_EXECUTED", "confirmationStatus": "PENDING"}})
        route.fulfill(json={"success": True, "data": messages[-1]})
        if deadline:
            expect(card.last).to_contain_text(deadline)
        else:
            expect(page.get_by_text(content, exact=True)).to_be_visible()

    def send(text, draft=False):
        field.fill(text)
        expect(page.get_by_role("button", name="Gửi", exact=True)).to_be_enabled()
        field.press("Enter")
        status = "Đang soạn đề xuất" if draft else "Đang xử lý yêu cầu…"
        expect(page.get_by_text(status, exact=True)).to_be_visible()
        assert keys[-1] and keys[-1] not in keys[:-1]

    reply("Tôi có thể giúp bạn xem lịch và soạn đề xuất.", "CLARIFICATION", tool="assistant.help")
    send("Hôm nay có việc gì?")
    assert "hôm nay" in requests[-1][1]["content"].lower()
    reply("Hôm nay có một việc.", tool="work.list", data={
        "items": [{"title":"Kiểm tra kho", "status":"OPEN"}], "page":{"totalElements":1}})
    expect(page.get_by_text("Kiểm tra kho", exact=True)).to_be_visible()
    send("Ngày mai ai rảnh từ 14:00 đến 14:30?")
    reply("14:00–14:30", tool="work.availability", data=availability["data"])
    expect(page.get_by_text("Không trùng lịch", exact=True)).to_be_visible()
    pick = page.get_by_role("button", name="Soạn việc cho người này")
    expect(pick).to_have_count(1)
    pick.click()
    task = page.get_by_role("textbox", name="Tên việc", exact=True)
    task.fill("dọn máng ăn")
    task.press("Enter")
    expect(field).to_be_focused()
    content = field.input_value()
    assert all(s in content for s in ("@Lê Mai", "dọn máng ăn", "22/12/2026", "14:00", "14:30"))
    assert not waiting
    send(content, True)
    assert member in requests[-1][1]["content"]
    clarify = {"draftOutcome": "CLARIFICATION"}
    reply("Bạn muốn đặt hạn hoàn thành lúc mấy giờ?", None, data=clarify)
    send("15:00", True)
    reply("Đề xuất", None, deadline="15:00")
    send("Dời hạn thêm 15 phút", True)
    reply("Đề xuất", None, deadline="15:15")
    expect(page.get_by_text("Chỉ đổi hạn:", exact=False)).to_contain_text("15:00 → 15:15")
    expect(card.first).to_contain_text("Đã thay bằng đề xuất mới")
    send("Đổi hạn sang 13:00", True)
    reply("Hạn hoàn thành không thể trước giờ bắt đầu.", None, data=clarify)
    expect(card.last).to_contain_text("15:15")
    send("15:30", True)
    reply("Đề xuất", None, deadline="15:30")
    for value in ("Lê Mai", "14:00", "14:30", "Dọn máng ăn"):
        expect(card.last).to_contain_text(value)
    card.last.get_by_role("button", name="Xác nhận").click()
    expect(card.last).to_contain_text("Đã xác nhận, chưa giao")
    assert requests[-1][0].endswith("/confirm")
    assert not any(path.endswith("/execute") for path, _ in requests)
    page.set_viewport_size({"width": 320, "height": 800})
    card.last.scroll_into_view_if_needed()
    page.screenshot(path=app.parents[1] / "tmp/assistant-smoke-confirmed.png")
    assert card.last.evaluate("el => el.scrollWidth <= el.clientWidth")
    messages[:] = [availability]
    proposals.clear()
    workers[1].update(farmDisplayName="Lê Mai", employeeCode="NV02")
    page.goto(url + "__assistant?c=chat#en")
    page.reload()
    pick_en = page.get_by_role("button", name="Draft a task for this person")
    expect(pick_en).to_have_count(1)
    expect(page.get_by_text("NV01", exact=True)).to_be_visible()
    pick_en.click()
    task_en = page.get_by_role("textbox", name="Task name", exact=True)
    task_en.press("Escape")
    expect(pick_en).to_be_focused()
    pick_en.click()
    task_en.fill("clean the trough")
    task_en.press("Enter")
    expect(field).to_be_focused()
    assert "Ask @Lê Mai to clean the trough" in field.input_value()
    with page.expect_request("**/chat/action-drafts"):
        field.press("Enter")
    expect(page.get_by_role("textbox", name="Task name", exact=True)).to_have_count(0)
    assert len(waiting) == 1 and member in requests[-1][1]["content"]
    waiting.pop().fulfill(status=503, json={"success": False, "code": "SERVICE_UNAVAILABLE"})
    assert not errors, errors


server = subprocess.Popen(["node", "tests/assistant-preview.mjs"], cwd=app, stdout=subprocess.PIPE)
try:
    for line in server.stdout:
        if b"Ready for assistant tests" in line:
            break
    else:
        raise RuntimeError("Vite fixture failed to start")
    with sync_playwright() as pw:
        browser = pw.chromium.launch(channel="chrome", args=["--disable-background-networking"])
        try:
            run(browser)
        finally:
            browser.close()
finally:
    server.terminate()
    server.wait(timeout=10)
