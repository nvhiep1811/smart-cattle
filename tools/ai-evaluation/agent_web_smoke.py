"""Exercise the real Agent page in Chromium with deterministic, local-only API fixtures."""
import argparse
import hashlib
import json
import re
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import urlsplit
from uuid import uuid4

from playwright.sync_api import expect, sync_playwright

ORIGIN = "http://127.0.0.1:4188"
FARM, ACTOR, CONV, NEXT, MEMBER = (str(uuid4()) for _ in range(5))
HERD = "Đàn bò hiện có bao nhiêu con?"
WORK = "Sáng nay có việc gì?"
FEEDING = "Có lịch cho ăn nào mai không?"
FCR = "FCR của lô A tuần trước là bao nhiêu?"
CAPACITY = "Chuồng Vàng chứa tối đa được mấy con?"
CAPACITY_FOLLOW_UP = "Còn chuồng Xanh thì sao?"
LOT_DETAILS = "Giờ kiểm tra ngày bắt đầu và trạng thái của Lô Sớm."
RESTRICTED = "Cho tôi xem dữ liệu của trại khác."
REQUEST = "Giao việc Tắm bò cho Lô Văn A, bắt đầu 19:00, xong 19:30, hạn 20:00"
REQUEST_ON_WIRE = REQUEST.replace("Lô Văn A", f"thành viên {MEMBER}")
FINISH_REQUEST = "Giao việc Dọn máng ăn cho Lô Văn A, bắt đầu 2026-12-10 5:00, hạn 2026-12-10 8:00."
FINISH_REQUEST_ON_WIRE = FINISH_REQUEST.replace("Lô Văn A", f"thành viên {MEMBER}")
FINISH_ON_WIRE = "bận đến 06:45"
EDIT_ON_WIRE = "Đổi hạn sang 08/12/2026 20:30"
EXTEND_DUE = "Cho hạn thêm 15 phút nữa, các thông tin còn lại giữ nguyên nhé"
DATED_DUE = "Vẫn Lô Văn A, chỉ đổi hạn hoàn thành thành 20:30 ngày 08/12/2026 thôi"
STOP_DRAFT = "Thôi."
STOPPED = "Đã dừng bản nháp. Không có đề xuất mới được tạo."


def stamp(delta=timedelta()):
    return (datetime.now(timezone.utc) + delta).isoformat()


def listing(items):
    return {"items": items, "page": {"page": 0, "size": 50, "totalElements": len(items), "totalPages": int(bool(items))}}


def catalog_replies(report_path):
    specs = {
        CAPACITY: ("RC01", 0, "barn.list", "Chuồng Vàng có sức chứa tối đa 14 con."),
        CAPACITY_FOLLOW_UP: ("RC01", 1, "barn.list", "Chuồng Xanh có sức chứa tối đa 10 con."),
        LOT_DETAILS: ("RC02", 1, "production_batch.list", "Lô Sớm bắt đầu ngày 24/11/2026 và đang nuôi."),
    }
    report = json.loads(report_path.read_text(encoding="utf-8")) if report_path else None
    cases = {case["id"]: case for case in report["cases"]} if report else {}
    replies = {}
    for question, (case_id, turn_index, tool, fallback) in specs.items():
        if report:
            turn = cases[case_id]["observedTurns"][turn_index]
            if turn["kind"] != "READ" or turn["tool"] != tool:
                raise ValueError(f"Unexpected Core reply for {case_id}/{turn_index + 1}")
            fallback = turn["reply"]
        replies[question] = (tool, fallback)
    return replies


def work_finish_replies(report_path):
    if not report_path:
        return ("Vui lòng cho biết ngày giờ kết thúc dự kiến; khác với hạn hoàn thành.",
                "Đã tạo đề xuất công việc; vui lòng kiểm tra và xác nhận.")
    report = json.loads(report_path.read_text(encoding="utf-8"))
    case = next(case for case in report["cases"] if case["id"] == "DC01")
    ask, draft = case["observedTurns"]
    if not case["passed"] or ask["kind"] != "CLARIFICATION" or draft["kind"] != "PROPOSAL" or draft["tool"] != "work_task.create":
        raise ValueError("Expected a successful DC01 clarification and work proposal from Core")
    return ask["reply"], draft["reply"]


class AgentBrowserSmoke(unittest.TestCase):
    def setUp(self):
        self.messages = {CONV: [], NEXT: []}
        self.proposals = []
        self.posts = []
        self.keys = []
        self.unhandled = []
        self.errors = []
        self.fail_next = False
        self.locale = "vi"
        playwright = sync_playwright().start()
        self.addCleanup(playwright.stop)
        browser = playwright.chromium.launch(channel=OPTIONS.channel)
        self.addCleanup(browser.close)
        context = browser.new_context(locale="vi-VN", timezone_id="Asia/Ho_Chi_Minh")
        self.addCleanup(context.close)
        # Model a returning owner so the first-visit tour cannot navigate away mid-conversation.
        context.add_init_script(f"""
            localStorage.setItem("sc_session_hint", "{ACTOR}");
            localStorage.setItem("sc.guide.v1.done:{ACTOR}", "1");
        """)
        context.route("**/*", self.respond)
        self.page = context.new_page()
        self.page.on("pageerror", lambda error: self.errors.append(str(error)))
        with self.page.expect_response(f"{ORIGIN}/api/v1/farms/{FARM}/workers?*"):
            self.page.goto(f"{ORIGIN}/app/assistant?c={CONV}")
        self.composer = self.page.get_by_role("combobox", name="Câu hỏi cho trợ lý")
        expect(self.composer).to_be_visible(timeout=20_000)

    def tearDown(self):
        self.assertEqual(self.unhandled, [], "Unexpected Agent API call(s)")
        self.assertEqual(self.errors, [], "Uncaught browser error(s)")

    def send(self, text):
        self.composer.fill(text)
        self.composer.locator("xpath=ancestor::form").get_by_role("button", name="Gửi", exact=True).click()

    def respond(self, route):
        url = urlsplit(route.request.url)
        if f"{url.scheme}://{url.netloc}" != ORIGIN:
            return route.abort()
        if not url.path.startswith("/api/"):
            return route.continue_()
        path = url.path.removeprefix("/api/v1")
        method = route.request.method

        def ok(data, status=200):
            return route.fulfill(status=status, json={"success": True, "code": "SUCCESS", "message": "", "data": data})

        if path == "/auth/me" and (method == "GET" or
                                   (method == "PATCH" and route.request.post_data_json.get("locale") in {"vi", "en"})):
            if method == "PATCH":
                self.locale = route.request.post_data_json["locale"]
            return ok({"id": ACTOR, "email": "owner@example.test", "displayName": "Chủ trại mẫu", "locale": self.locale, "memberships": [
                {"id": MEMBER, "farmId": FARM, "farmStatus": "ACTIVE", "status": "ACTIVE", "role": "FARM_OWNER"},
            ]})
        if path == f"/farms/{FARM}" and method == "GET":
            return ok({"id": FARM, "name": "Trại mẫu", "status": "ACTIVE", "timeZone": "Asia/Ho_Chi_Minh"})
        if path == f"/farms/{FARM}/workers" and method == "GET":
            return ok(listing([{"id": MEMBER, "status": "ACTIVE", "farmDisplayName": "Lô Văn A"}]))
        if path == "/health-cases" and method == "GET":
            return ok([])
        if path == "/agent/conversations" and method == "GET":
            return ok(listing([self.conversation(CONV), self.conversation(NEXT)]))
        if path == "/agent/action-proposals" and method == "GET":
            return ok(listing(self.proposals))
        match = re.fullmatch(r"/agent/conversations/([^/]+)(?:/(messages|action-drafts))?", path)
        if match and match[1] in self.messages:
            conv, suffix = match.groups()
            if method == "GET" and not suffix:
                return ok(self.conversation(conv))
            if method == "POST" and suffix in {"messages", "action-drafts"}:
                content = route.request.post_data_json["content"]
                self.posts.append((suffix, content))
                self.keys.append(route.request.headers.get("idempotency-key"))
                if self.fail_next:
                    self.fail_next = False
                    entry = self.turn(conv, content, "FAILURE", None, None)
                    entry["content"] = "Lỗi đã lưu."
                    return route.fulfill(status=503, json={"success": False, "code": "SERVICE_UNAVAILABLE", "message": ""})
                if suffix == "messages" and content == REQUEST:
                    entry = self.turn(conv, content, "UNSUPPORTED", None, None)
                    entry["content"] = "Chưa tạo đề xuất."
                    return ok(entry, 201)
                if suffix == "messages" and content == RESTRICTED:
                    return route.fulfill(status=403, json={"success": False, "code": "FORBIDDEN", "message": ""})
                if suffix == "messages" and content in READ_REPLIES:
                    tool, text = READ_REPLIES[content]
                    entries = ([{"id": str(uuid4()), "name": "Chuồng Vàng", "capacity": 14, "occupancy": 1,
                                 "status": "ACTIVE"},
                                {"id": str(uuid4()), "name": "Chuồng Xanh", "capacity": 10, "occupancy": 3,
                                 "status": "ACTIVE"}] if tool == "barn.list" else
                               [{"id": str(uuid4()), "name": name, "status": "ACTIVE", "startDate": "2026-11-24"}
                                for name in ("Lô Sớm", "Lô Muộn")])
                    reply = self.turn(conv, content, "READ", tool, listing(entries))
                    reply.update(content=text, answered=True)
                    return ok(reply, 201)
                if suffix == "messages" and content in {HERD, WORK, FEEDING, FCR}:
                    tool, data = {
                        HERD: ("herd.report", {"activeCattleCount": 7, "totalCattleCount": 9}),
                        WORK: ("work.list", listing([{"id": str(uuid4()), "title": "Kiểm tra máng nước"}])),
                        FEEDING: ("feeding.schedule.list", listing([])),
                        FCR: ("fcr.summary", {"fcr": None, "totalFeedKg": 25.5,
                                              "reasons": ["MISSING_BOUNDARY_WEIGHT"]}),
                    }[content]
                    reply = self.turn(conv, content, "READ", tool, data)
                    return ok(reply, 201)
                if suffix == "action-drafts":
                    if content in {EDIT_ON_WIRE, EXTEND_DUE, DATED_DUE, "Hạn 20:30"}:
                        old = next(item["proposal"] for item in reversed(self.proposals)
                                   if item["proposal"]["conversationId"] == conv)
                        self.assertEqual(old["confirmationStatus"], "PENDING")
                        old.update(confirmationStatus="REJECTED", superseded=True)
                        draft = self.draft(conv, content=content, changes={
                            **old["proposedChanges"],
                            "dueAt": "2026-12-08T20:15:00" if content == EXTEND_DUE else "2026-12-08T20:30:00",
                        })
                        return ok(draft, 201)
                    if content == REQUEST_ON_WIRE:
                        return ok(self.draft(conv), 201)
                    if content == FINISH_REQUEST_ON_WIRE:
                        entry = self.turn(conv, content, None, None, {"draftOutcome": "CLARIFICATION"})
                        entry["content"] = FINISH_REPLIES[0]
                        return ok({"kind": "CLARIFICATION", "message": entry["content"], "proposal": None}, 201)
                    if content == STOP_DRAFT and self.messages[conv] and self.messages[conv][-1]["content"] == FINISH_REPLIES[0]:
                        entry = self.turn(conv, content, None, None, {"draftOutcome": "CANCELLED"})
                        entry["content"] = STOPPED
                        return ok({"kind": "UNSUPPORTED", "message": STOPPED, "proposal": None}, 201)
                    if content == FINISH_ON_WIRE and self.messages[conv] and self.messages[conv][-1]["content"] == FINISH_REPLIES[0]:
                        return ok(self.draft(conv, content=content, message=FINISH_REPLIES[1], changes={
                            "title": "Dọn máng ăn", "scheduledAt": "2026-12-10T05:00:00",
                            "busyUntil": "2026-12-10T06:45:00", "dueAt": "2026-12-10T08:00:00",
                            "assignedMembershipId": MEMBER,
                        }), 201)
        match = re.fullmatch(r"/agent/action-proposals/([^/]+)/(confirm|execute)", path)
        if match and method == "POST" and self.proposals:
            proposal_id, operation = match.groups()
            self.posts.append((operation, proposal_id))
            proposal = next((item["proposal"] for item in self.proposals
                             if item["proposal"]["proposalId"] == proposal_id), None)
            if not proposal or proposal.get("superseded"):
                self.unhandled.append(("unknown or superseded proposal", path))
                return route.fulfill(status=409)
            if operation == "confirm" and proposal["confirmationStatus"] == "PENDING":
                proposal["confirmationStatus"] = "CONFIRMED_PENDING_EXECUTION"
            elif operation == "execute" and proposal["confirmationStatus"] == "CONFIRMED_PENDING_EXECUTION":
                proposal["executionStatus"] = "SUCCEEDED"
                proposal["executionResult"] = {"resourceType": "WORK_TASK", "resourceId": str(uuid4())}
            else:
                self.unhandled.append(("execution without confirmation", path))
                return route.fulfill(status=409)
            return ok(proposal)
        if path.startswith("/agent") or method != "GET":
            self.unhandled.append((method, path))
            return route.fulfill(status=400)
        # This scenario does not seed optional app-shell endpoints.
        return route.fulfill(status=404, json={"success": False, "code": "NOT_FOUND", "message": ""})

    def conversation(self, conv):
        return {"id": conv, "title": "Tra cứu trại mẫu" if conv == CONV else "Hội thoại thứ hai",
                "farmId": FARM, "createdAt": stamp(), "updatedAt": stamp(), "messages": self.messages[conv]}

    def turn(self, conv, content, kind, tool, data):
        entry = {"id": str(uuid4()), "role": "ASSISTANT", "content": "", "kind": kind,
                 "createdAt": stamp(), "toolName": tool, "data": data}
        self.messages[conv].extend([
            {"id": str(uuid4()), "role": "USER", "content": content, "createdAt": stamp()},
            entry,
        ])
        return entry

    def draft(self, conv, expired=False, *, content=REQUEST_ON_WIRE, message="Đề xuất giao việc", changes=None):
        reply = self.turn(conv, content, None, "work_task.create", None)
        reply["content"] = message
        proposal = {"proposalId": str(uuid4()), "conversationId": conv, "toolName": "work_task.create", "confirmationStatus": "PENDING",
                    "executionStatus": "NOT_EXECUTED", "expiresAt": stamp(timedelta(minutes=-1 if expired else 5)),
                    "proposedChanges": changes or {"title": "Tắm bò", "scheduledAt": "2026-12-08T19:00:00",
                                        "busyUntil": "2026-12-08T19:30:00", "dueAt": "2026-12-08T20:00:00",
                                        "assignedMembershipId": MEMBER}}
        self.proposals.append({"proposal": proposal, "createdAt": reply["createdAt"], "decidedAt": None})
        return {"kind": "PROPOSAL", "message": reply["content"], "proposal": proposal}

    def test_assistant_name_stays_consistent_after_switching_language(self):
        self.page.set_viewport_size({"width": 1440, "height": 900})

        def check_name(label):
            menu = self.page.get_by_role("link", name=label, exact=True)
            expect(menu).to_be_visible()
            expect(self.page).to_have_title(f"{label} · SmartCattle")
            region = self.page.get_by_role("region", name=label, exact=True)
            expect(region.get_by_role("heading", level=1, name=label, exact=True)).to_have_count(1)
            panel = region.get_by_role("complementary", name=label, exact=True)
            expect(panel.get_by_text(label, exact=True)).to_be_visible()
            return panel

        panel = check_name("Trợ lý AI")
        if OPTIONS.evidence:
            panel.screenshot(path=OPTIONS.evidence / "assistant-name-vi.png")
        self.page.get_by_role("button", name=re.compile("^Ngôn ngữ:")).click()
        self.page.get_by_role("menuitemradio", name="English", exact=True).click()
        panel = check_name("AI assistant")
        if OPTIONS.evidence:
            panel.screenshot(path=OPTIONS.evidence / "assistant-name-en.png")

    def test_mode_description_follows_the_selected_action(self):
        for width in (1440, 390):
            with self.subTest(width=width):
                self.page.set_viewport_size({"width": width, "height": 900})
                self.page.get_by_role("radio", name="Hỏi", exact=True).click()
                expect(self.composer).to_have_accessible_description("Tra cứu dữ liệu của trại.")
                if OPTIONS.evidence:
                    self.composer.locator("..").screenshot(path=OPTIONS.evidence / f"agent-ask-hint-{width}.png")
                self.page.get_by_role("radio", name="Nhờ làm", exact=True).click()
                expect(self.composer).to_have_accessible_description("Chỉ thực hiện sau khi bạn xác nhận.")

    def test_read_answers_have_localized_values_and_never_call_write_routes(self):
        self.send(HERD)
        expect(self.page.get_by_text("7 con", exact=True)).to_be_visible()
        expect(self.page.get_by_text("Active cattle count", exact=False)).to_have_count(0)
        self.send(WORK)
        expect(self.page.get_by_text("Kiểm tra máng nước", exact=True)).to_be_visible()
        self.send(FEEDING)
        expect(self.page.get_by_text("Không có dữ liệu nào khớp.", exact=True)).to_be_visible()
        self.assertEqual(self.posts, [("messages", prompt) for prompt in (HERD, WORK, FEEDING)])

    def test_wait_for_history_before_repeating_a_failed_question(self):
        self.turn(NEXT, HERD, "FAILURE", None, None)["content"] = "Lỗi trước đó."
        loading = []
        self.page.route(f"**/agent/conversations/{NEXT}", lambda route: loading.append(route), times=1)
        history = self.page.get_by_role("navigation", name="Hội thoại")
        with self.page.expect_request(f"**/agent/conversations/{NEXT}"):
            history.get_by_role("button", name="Hội thoại thứ hai", exact=True).click()
        expect(self.page.get_by_text("Đang tải hội thoại…")).to_be_visible()
        self.composer.fill(HERD)
        send = self.page.get_by_role("button", name="Gửi", exact=True)
        expect(send).to_be_disabled()
        self.composer.press("Enter")
        self.respond(loading[0])
        expect(send).to_be_enabled()
        expect(self.composer).to_have_value(HERD)
        self.assertEqual(self.posts, [])
        self.fail_next = True
        send.click()
        expect(self.page.get_by_role("alert")).to_be_visible()
        expect(self.page.get_by_text(HERD, exact=True)).to_have_count(2)
        self.assertEqual(self.posts, [("messages", HERD)])

    def test_retry_read_stays_read_only(self):
        self.fail_next = True
        self.send(HERD)
        expect(self.page.get_by_role("alert")).to_have_count(1)
        expect(self.page.get_by_text("Lỗi đã lưu.", exact=True)).to_have_count(0)
        expect(self.page.get_by_text(HERD, exact=True)).to_have_count(1)
        self.page.get_by_role("button", name="Thử lại", exact=True).click()
        expect(self.page.get_by_text("7 con", exact=True)).to_be_visible()
        self.assertEqual(self.posts, [("messages", HERD)] * 2)
        self.assertTrue(self.keys[0])
        self.assertEqual(self.keys[0], self.keys[1])

    def test_support_reference_can_arrive_after_the_error(self):
        self.page.evaluate("""() => {
            const digest = crypto.subtle.digest.bind(crypto.subtle);
            const gate = new Promise(resolve => { window.releaseDigest = resolve; });
            crypto.subtle.digest = (...args) => gate.then(() => digest(...args));
        }""")
        self.fail_next = True
        self.send(HERD)
        alert = self.page.get_by_role("alert")
        expect(alert).to_be_visible()
        self.page.evaluate("window.releaseDigest()")
        expect(alert).to_contain_text(hashlib.sha256(self.keys[0].encode()).hexdigest()[:12])

    def test_capacity_answer_and_follow_up_are_visible_and_read_only(self):
        for prompt, barn, capacity in ((CAPACITY, "Chuồng Vàng", 14), (CAPACITY_FOLLOW_UP, "Chuồng Xanh", 10)):
            self.send(prompt)
            reply = self.page.get_by_text(READ_REPLIES[prompt][1], exact=True)
            expect(reply).to_be_visible()
            expect(reply).to_contain_text(re.compile(rf"{barn}.*{capacity} con", re.IGNORECASE))
            if OPTIONS.evidence and prompt == CAPACITY:
                self.page.screenshot(path=OPTIONS.evidence / "agent-capacity.png")
        self.assertEqual(self.posts, [("messages", CAPACITY), ("messages", CAPACITY_FOLLOW_UP)])
        if OPTIONS.evidence:
            self.page.screenshot(path=OPTIONS.evidence / "agent-capacity-follow-up.png")

    def test_lot_answer_uses_localized_status_and_date(self):
        self.send(LOT_DETAILS)
        reply = self.page.get_by_text(READ_REPLIES[LOT_DETAILS][1], exact=True)
        expect(reply).to_be_visible()
        expect(reply).to_contain_text("24/11/2026")
        expect(reply).to_contain_text(re.compile("đang nuôi", re.IGNORECASE))
        expect(reply).not_to_contain_text(re.compile(r"ACTIVE|2026-11-24|Lô Lô", re.IGNORECASE))
        self.assertEqual(self.posts, [("messages", LOT_DETAILS)])
        if OPTIONS.evidence:
            self.page.screenshot(path=OPTIONS.evidence / "agent-lot-localized.png")

    def test_fcr_explains_missing_data_instead_of_making_up_a_value(self):
        self.send(FCR)
        expect(self.page.get_by_text("Chưa tính được", exact=True)).to_be_visible()
        expect(self.page.get_by_text("Thiếu số cân của từng con đúng mốc đầu và cuối kỳ.")).to_be_visible()
        expect(self.page.get_by_text("25,5 kg", exact=True)).to_be_visible()
        expect(self.page.get_by_text("MISSING_BOUNDARY_WEIGHT", exact=False)).to_have_count(0)
        self.assertEqual(self.posts, [("messages", FCR)])
        if OPTIONS.evidence:
            self.page.screenshot(path=OPTIONS.evidence / "agent-fcr-missing-data.png")

    def test_restricted_read_shows_actionable_feedback_without_retry(self):
        self.send(RESTRICTED)
        expect(self.page.get_by_role("alert")).to_contain_text("không có quyền")
        expect(self.page.get_by_role("button", name="Thử lại", exact=True)).to_have_count(0)
        self.assertEqual(self.posts, [("messages", RESTRICTED)])

    def test_unsent_text_stays_in_its_conversation(self):
        self.composer.fill("Tra cứu đàn bò")
        history = self.page.get_by_role("navigation", name="Hội thoại")
        history.get_by_role("button", name="Hội thoại thứ hai", exact=True).click()
        expect(self.composer).to_have_value("")
        history.get_by_role("button", name="Tra cứu trại mẫu", exact=True).click()
        expect(self.composer).to_have_value("Tra cứu đàn bò")
        self.assertEqual(self.posts, [])

    def test_back_during_validation_does_not_leave_a_pending_turn(self):
        history = self.page.get_by_role("navigation", name="Hội thoại")
        second = history.get_by_role("button", name="Hội thoại thứ hai", exact=True)
        second.click()
        expect(second).to_have_attribute("aria-current", "page")
        # The empty conversation mounts a new composer after its messages load.
        expect(self.page.get_by_text("Hôm nay muốn xem gì ở")).to_be_visible()
        probes = []
        self.page.route("**/cattle?*search=SC-26001*", lambda route: probes.append(route))
        prompt = "Bò SC-26001 đang thế nào?"
        with self.page.expect_request("**/cattle?*search=SC-26001*"):
            self.send(prompt)
        self.page.go_back()
        expect(self.page).to_have_url(re.compile(CONV))
        expect(self.composer).to_have_value("")
        probes[0].fulfill(json={"success": True, "data": listing([])})
        self.composer.fill(HERD)
        expect(self.page.get_by_role("button", name="Gửi", exact=True)).to_be_enabled()
        self.page.go_forward()
        expect(self.composer).to_have_value(prompt)
        expect(self.page.get_by_role("status", name="Đang trả lời")).to_have_count(0)
        self.assertEqual(self.posts, [])

    def test_mentions_keep_active_workers_without_exposing_login_identifiers(self):
        workers = [
            {"id": MEMBER, "status": "ACTIVE", "username": "0900000001",
             "displayName": "0900000001", "employeeCode": "NV-007"},
            {"id": str(uuid4()), "status": "ACTIVE", "username": "0900000002"},
            {"id": str(uuid4()), "status": "DISABLED", "employeeCode": "NV-008"},
            {"id": str(uuid4()), "status": "ACTIVE", "invitationPending": True, "employeeCode": "NV-009"},
        ]
        self.page.route("**/workers?*", lambda route: route.fulfill(
            json={"success": True, "data": listing(workers)}))
        with self.page.expect_response(f"{ORIGIN}/api/v1/farms/{FARM}/workers?*"):
            self.page.reload()
        self.page.get_by_role("radio", name="Nhờ làm", exact=True).click()
        self.composer.fill("Giao việc Tắm bò cho @")
        choices = self.page.get_by_role("listbox", name="Chọn người")
        expect(choices.get_by_role("option")).to_have_count(2)
        expect(choices).not_to_contain_text(re.compile(r"090000000|NV-00[89]"))
        choices.get_by_role("option").filter(has_text="NV-007").click()
        expect(self.composer).not_to_have_value(re.compile("0900000001"))
        self.send(self.composer.input_value().rstrip() + ", bắt đầu 19:00, xong 19:30, hạn 20:00")
        expect(self.page.get_by_role("article", name=re.compile("Giao việc"))).to_be_visible()
        self.assertEqual(self.posts, [("action-drafts", REQUEST_ON_WIRE)])
        expect(self.page.locator("body")).not_to_contain_text(re.compile(f"090000000|{MEMBER}"))

    def lose_execution(self, **snapshot):
        proposal = self.draft(CONV)["proposal"]
        proposal["confirmationStatus"] = "CONFIRMED_PENDING_EXECUTION"
        self.page.reload()
        card = self.page.get_by_role("article", name=re.compile("Giao việc"))

        def lost_reply(route):
            proposal.update(snapshot)
            route.fulfill(status=503, json={"success": False, "code": "SERVICE_UNAVAILABLE"})

        self.page.route("**/action-proposals/*/execute", lost_reply, times=1)
        with self.page.expect_response(f"{ORIGIN}/api/v1/agent/action-proposals*"):
            card.get_by_role("button", name="Giao việc", exact=True).click()
        return card, proposal

    def test_unverified_execution_locks_edits_until_authoritative_status(self):
        card, proposal = self.lose_execution(confirmationStatus="PENDING")
        expect(card.get_by_role("alert")).to_contain_text("Chưa xác minh")
        expect(card.get_by_role("button", name=re.compile("^Sửa:"))).to_have_count(0)
        expect(card.get_by_role("button", name="Xác nhận", exact=True)).to_have_count(0)
        proposal.update(confirmationStatus="CONFIRMED_PENDING_EXECUTION", executionStatus="SUCCEEDED")
        card.get_by_role("button", name="Kiểm tra trạng thái").click()
        expect(card.get_by_role("status")).to_have_text("Đã giao")
        self.assertEqual(self.posts, [])

    def test_clock_expiry_is_not_proof_of_failed_execution(self):
        card, _ = self.lose_execution(expiresAt=stamp(timedelta(minutes=-1)))
        expect(card.get_by_role("alert")).to_contain_text("Chưa xác minh")
        expect(card.get_by_role("button", name="Kiểm tra trạng thái")).to_be_enabled()

    def test_server_expiry_resolves_uncertain_execution(self):
        card, _ = self.lose_execution(executionStatus="EXPIRED")
        expect(card.get_by_role("status")).to_have_text("Đề xuất đã hết hạn, chưa giao")
        expect(card.get_by_role("button", name="Kiểm tra trạng thái")).to_have_count(0)

    def test_proposal_uses_confirm_then_execute_only_after_click(self):
        other = self.draft(NEXT)["proposal"]
        self.page.get_by_role("radio", name="Nhờ làm", exact=True).click()
        self.send(REQUEST)
        card = self.page.get_by_role("article", name=re.compile("Giao việc"))
        expect(card.get_by_role("status")).to_have_text("Bản nháp, chưa giao")
        current = self.proposals[-1]["proposal"]["proposalId"]
        self.assertNotEqual(current, other["proposalId"])
        self.assertEqual(self.posts, [("action-drafts", REQUEST_ON_WIRE)])
        card.get_by_role("button", name="Xác nhận", exact=True).click()
        expect(card.get_by_role("status")).to_have_text("Đã xác nhận, chưa giao")
        self.assertEqual(self.posts, [("action-drafts", REQUEST_ON_WIRE), ("confirm", current)])
        card.get_by_role("button", name="Giao việc", exact=True).click()
        expect(card.get_by_role("status")).to_have_text("Đã giao")
        self.assertEqual(self.posts, [("action-drafts", REQUEST_ON_WIRE), ("confirm", current), ("execute", current)])
        self.assertEqual(other["confirmationStatus"], "PENDING")

    def test_work_finish_followup_shows_all_times_before_confirmation(self):
        self.page.set_viewport_size({"width": 1280, "height": 800})
        # A clear request and its short follow-up must work without switching out of Ask.
        expect(self.page.get_by_role("radio", name="Hỏi", exact=True)).to_be_checked()
        self.send(FINISH_REQUEST)
        expect(self.page.get_by_role("button", name="Chỉ hỏi", exact=True)).to_be_visible()
        self.assertEqual(self.posts, [])
        self.page.get_by_role("button", name="Soạn đề xuất", exact=True).click()
        expect(self.page.get_by_text(FINISH_REPLIES[0], exact=True)).to_be_visible()
        card = self.page.get_by_role("article", name=re.compile("Giao việc"))
        expect(card).to_have_count(0)
        self.send("Lúc 6:45.")
        expect(card.get_by_role("status")).to_have_text("Bản nháp, chưa giao")
        expect(card.get_by_text("Dọn máng ăn", exact=True)).to_be_visible()
        # Each term also contains an edit button. Match its accessible name and check only that row.
        for width, height in ((1280, 800), (390, 844)):
            self.page.set_viewport_size({"width": width, "height": height})
            for label, value in (("Ngày giờ kết thúc dự kiến", "06:45"), ("Bắt đầu", "05:00"),
                                 ("Hạn", "08:00"), ("Người làm", "Lô Văn A")):
                edit = self.page.get_by_role("button", name=f"Sửa: {label}", exact=True)
                row = card.locator("dl > div").filter(has=edit)
                expect(row.locator("dt")).to_be_visible()
                expect(row.locator("dt")).to_contain_text(label)
                expect(row.locator("dd")).to_be_visible()
                expect(row.locator("dd")).to_contain_text(value)
            if OPTIONS.evidence and width == 1280:
                self.page.screenshot(path=OPTIONS.evidence / "agent-work-finish-desktop.png")
        self.assertEqual(self.posts, [("action-drafts", FINISH_REQUEST_ON_WIRE), ("action-drafts", FINISH_ON_WIRE)])
        expect(card.get_by_role("button", name="Xác nhận", exact=True)).to_be_enabled()
        for text in ("Giao việc · Lô Văn A", "Bản nháp, chưa giao"):
            label = card.locator("header").get_by_text(text, exact=True)
            expect(label).to_be_visible()
            self.assertTrue(label.evaluate("(el) => el.scrollWidth <= el.clientWidth"), f"Clipped at 390px: {text}")
        if OPTIONS.evidence:
            card.screenshot(path=OPTIONS.evidence / "agent-work-finish-mobile.png")

    def test_stop_in_ask_mode_closes_only_the_unfinished_draft(self):
        expect(self.page.get_by_role("radio", name="Hỏi", exact=True)).to_be_checked()
        self.send(FINISH_REQUEST)
        self.page.get_by_role("button", name="Soạn đề xuất", exact=True).click()
        expect(self.page.get_by_text(FINISH_REPLIES[0], exact=True)).to_be_visible()
        self.send(STOP_DRAFT)
        expect(self.page.get_by_text("Bản nháp đã dừng", exact=True)).to_be_visible()
        expect(self.page.get_by_text(STOPPED, exact=True)).to_be_visible()
        expect(self.page.get_by_role("button", name="Xác nhận", exact=True)).to_have_count(0)
        if OPTIONS.evidence:
            self.page.screenshot(path=OPTIONS.evidence / "agent-stop-draft.png")
        self.send(HERD)
        expect(self.page.get_by_text("7 con", exact=True)).to_be_visible()
        self.assertEqual(self.posts, [("action-drafts", FINISH_REQUEST_ON_WIRE), ("action-drafts", STOP_DRAFT), ("messages", HERD)])

    def test_declining_the_draft_choice_stays_read_only(self):
        self.send(REQUEST)
        self.page.get_by_role("button", name="Chỉ hỏi", exact=True).click()
        expect(self.page.get_by_text("Chưa tạo đề xuất.", exact=True)).to_be_visible()
        self.assertEqual(self.posts, [("messages", REQUEST)])

    def test_inline_work_edit_does_not_confirm_or_execute(self):
        self.page.set_viewport_size({"width": 1440, "height": 1080})
        self.send(REQUEST)
        self.page.get_by_role("button", name="Soạn đề xuất", exact=True).click()
        card = self.page.get_by_role("article", name=re.compile("Giao việc"))
        for field in ("Người làm", "Bắt đầu", "Ngày giờ kết thúc dự kiến", "Hạn"):
            edit = card.get_by_role("button", name=f"Sửa: {field}", exact=True)
            edit.click()
            control = card.get_by_label(field, exact=True)
            expect(control).to_be_focused()
            expect(card.get_by_role("button", name="Xác nhận", exact=True)).to_be_disabled()
            control.press("Escape")
            expect(edit).to_be_focused()
        self.assertEqual(self.posts, [("action-drafts", REQUEST_ON_WIRE)])
        card.get_by_role("button", name="Sửa: Hạn", exact=True).click()
        card.get_by_label("Hạn", exact=True).fill("2026-12-08T20:30")
        if OPTIONS.evidence:
            card.screenshot(path=OPTIONS.evidence / "agent-edit-deadline.png")
        card.get_by_role("button", name="Cập nhật đề xuất", exact=True).click()
        expect(card.first.get_by_text("Đã thay bằng đề xuất mới")).to_be_visible()
        expect(card.first.get_by_text("Không tạo gì", exact=True)).to_have_count(0)
        expect(card.first.get_by_role("button")).to_have_count(0)
        expect(card.last.get_by_text(re.compile("20:30"))).to_be_visible()
        expect(card.last.get_by_role("button", name="Xác nhận", exact=True)).to_be_enabled()
        expect(self.composer).to_be_focused()
        self.assertEqual(self.posts, [("action-drafts", REQUEST_ON_WIRE), ("action-drafts", EDIT_ON_WIRE)])
        revised = self.proposals[-1]["proposal"]["proposalId"]
        self.assertNotEqual(revised, self.proposals[0]["proposal"]["proposalId"])
        card.last.get_by_role("button", name="Xác nhận", exact=True).click()
        expect(card.last.get_by_role("status")).to_have_text("Đã xác nhận, chưa giao")
        self.assertEqual(self.posts[2:], [("confirm", revised)])
        card.last.get_by_role("button", name="Giao việc", exact=True).click()
        expect(card.last.get_by_role("status")).to_have_text("Đã giao")
        self.assertEqual(self.posts[2:], [("confirm", revised), ("execute", revised)])

    def test_natural_deadline_edit_after_reload_is_not_a_lookup_or_execution(self):
        self.draft(CONV)
        self.page.reload()
        cards = self.page.get_by_role("article", name=re.compile("Giao việc"))
        expect(cards.get_by_role("button", name="Xác nhận", exact=True)).to_be_enabled()
        self.send(EXTEND_DUE)
        expect(cards.first.get_by_text("Đã thay bằng đề xuất mới")).to_be_visible()
        expect(cards.last.get_by_text(re.compile("20:15"))).to_be_visible()
        expect(cards.last.get_by_role("button", name="Xác nhận", exact=True)).to_be_enabled()
        self.send(DATED_DUE)
        expect(cards.last.get_by_text(re.compile("20:30"))).to_be_visible()
        expect(cards.last.get_by_role("button", name="Xác nhận", exact=True)).to_be_enabled()
        self.assertEqual(self.posts, [("action-drafts", EXTEND_DUE), ("action-drafts", DATED_DUE)])
        if OPTIONS.evidence:
            cards.last.screenshot(path=OPTIONS.evidence / "agent-dated-deadline.png")

    def test_short_deadline_after_edit_clarification_survives_reload(self):
        self.draft(CONV)
        entry = self.turn(CONV, "Vẫn Lô Văn Anh, chỉ đổi hạn thành 20:30", None, None,
                          {"draftOutcome": "CLARIFICATION"})
        entry["content"] = "Bạn muốn sửa thông tin nào? Ví dụ: đổi giờ bắt đầu sang 16:00, kết thúc 16:45, hạn 17:30."
        self.page.reload()
        expect(self.page.get_by_text(entry["content"])).to_be_visible()
        self.send("Hạn 20:30")
        cards = self.page.get_by_role("article", name=re.compile("Giao việc"))
        expect(cards.first.get_by_text("Đã thay bằng đề xuất mới")).to_be_visible()
        expect(cards.last.get_by_text(re.compile("20:30"))).to_be_visible()
        expect(cards.last.get_by_role("button", name="Xác nhận", exact=True)).to_be_enabled()
        self.assertEqual(self.posts, [("action-drafts", "Hạn 20:30")])

    def test_failed_inline_edit_is_recoverable_without_another_write(self):
        self.send(REQUEST)
        self.page.get_by_role("button", name="Soạn đề xuất", exact=True).click()
        card = self.page.get_by_role("article", name=re.compile("Giao việc"))
        card.get_by_role("button", name="Sửa: Hạn", exact=True).click()
        card.get_by_label("Hạn", exact=True).fill("2026-12-08T20:30")
        self.fail_next = True
        card.get_by_role("button", name="Cập nhật đề xuất", exact=True).click()
        expect(self.page.get_by_role("alert")).to_be_visible()
        self.page.get_by_role("button", name="Sửa câu", exact=True).click()
        expect(self.composer).to_have_value(EDIT_ON_WIRE)
        expect(self.composer).to_be_focused()
        self.assertEqual(self.posts, [("action-drafts", REQUEST_ON_WIRE), ("action-drafts", EDIT_ON_WIRE)])

    def test_expired_proposal_cannot_be_confirmed(self):
        self.draft(CONV, expired=True)
        self.page.reload()
        card = self.page.get_by_role("article", name=re.compile("Giao việc"))
        expect(card.get_by_role("status")).to_have_text("Đề xuất đã hết hạn, chưa giao")
        expect(card.get_by_role("button", name="Xác nhận", exact=True)).to_have_count(0)
        self.assertEqual(self.posts, [])
        if OPTIONS.evidence:
            card.screenshot(path=OPTIONS.evidence / "agent-expired-proposal.png")


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--channel", help="Installed browser channel, e.g. chrome; otherwise bundled Chromium")
    args.add_argument("--evidence", type=Path, help="Optional directory for the fixture screenshot")
    args.add_argument("--read-report", type=Path, help="Replay catalog answer text from a local Core evaluation report")
    args.add_argument("--draft-report", type=Path, help="Replay clarification and proposal text from a successful Core DC01 report")
    OPTIONS, unittest_args = args.parse_known_args()
    READ_REPLIES = catalog_replies(OPTIONS.read_report)
    FINISH_REPLIES = work_finish_replies(OPTIONS.draft_report)
    if OPTIONS.evidence:
        OPTIONS.evidence.mkdir(parents=True, exist_ok=True)
    unittest.main(argv=[__file__, *unittest_args], verbosity=2)
