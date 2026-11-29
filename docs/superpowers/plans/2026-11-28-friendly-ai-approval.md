# Friendly AI Approval Implementation Plan

> **For agentic workers:** Use Superpowers red/green verification. Do not commit or push without explicit approval.

**Goal:** Let users speak in business terms and verify what will be written before approval.

**Architecture:** Keep the existing authorization, proposal contract and domain checks. Build the human preview after authorization; give MCP safe presentation instructions and improve Agent's use of already-grounded hints.

**Tech Stack:** Spring Boot/Thymeleaf, existing message bundles, React/Lingui, Maven/MockMvc and PostgreSQL.

**Spec:** `docs/superpowers/specs/2026-11-28-friendly-ai-approval-design.md`

## Global constraints

- The original UX plan excluded schema, migration and validation changes. Review approved three scoped follow-ups: V234 preserves the feed unit from proposal creation through execution for MCP SELF; internal Agent validates the feed unit and asks for clarification on ambiguous inputs before drafting; the sale proposal schema no longer advertises three REST-only deal fields.
- Keep OAuth scopes, authorization, idempotency and human approval intact. No production operations.
- Keep translation fallbacks and structured MCP results. Never turn an unresolved name, ID or quantity into a verified one.

## Review focus

- Missing or inaccessible target: explicit fallback, no other-farm name in the approval page.
- HTML-like names/notes: always escaped.
- Pending vs executed: never describe a pending proposal as a saved record.
- Repeated or ambiguous names/times: retain the same source grounding and ask for clarification.
- Tool-client compatibility: no lost fields or discovery/permission regression.

## Tasks

- [x] **Approval HTML:** render stored command details through a dedicated presenter and `templates/mcp/approval.html`. Localize all existing proposal kinds and keep technical fields separate. The integration suite covers no-write before approval, escaping, replay, denial, expiry, and explicit fallback after a target is removed.
- [x] **MCP presentation:** set common dialogue instructions and localized proposal lifecycle text, retaining both the structured output and serialized JSON fallback. Verified via local HTTP and SDK tests; each hosted client still controls its own final wording.
- [x] **Agent:** use server entity/time hints. Check feeding names and units before drafting, and ask for a specific missing or ambiguous field. A weekday without a date still needs clarification. Reuse the composer and Lingui. The web card shows the current unit if available, not an immutable unit snapshot.
- [x] **Catalog baseline:** 34 read definitions and 10 proposal definitions; all ten have titles in vi/en. Visibility is still role-, grant-, and feature-dependent. No new tool or stock write was added.
- [ ] **Hosted acceptance on the updated build:** run representative prompts. [Gemini Apps web](../../operations/mcp-local-pilot.md#gemini-apps-web-one-read-only-acceptance) remains a separate read-only follow-up. No tunnel until the user is ready.

## Local evidence

- Red-to-green: a rejected feeding proposal returned HTTP 500 after its barn was removed; after the fix it renders the explicit fallback with no approval button. “Cho Chuồng A ăn …” was initially rejected, then accepted with the existing, verified entity/time context.
- Initial focused Maven run: 137 passed, no failures, one opt-in Chrome test skipped in this run. No full Core run.
- The opt-in Chrome/Playwright test then passed separately: local OAuth login and consent reached both registered callback fixtures. That test does not cover the hosted client, web Agent interaction, or visual acceptance of the new approval page.
- Follow-up checks ran separately: the approval regression and Chrome rerun passed 4/4; internal Agent passed 41 focused JVM tests and four disposable-DB integration tests; the catalog and sale proposal follow-up passed 28 tests including MCP HTTPS SELF/OWNER and the REST deal. TypeScript, lint and Lingui checks passed for Agent/Web. These results do not replace hosted acceptance or a full Core run.

## Representative prompts for hosted acceptance

Use a disposable farm, with its actual names and dates. Do not ask the user to paste an ID, a tool name or raw JSON.

| Group | What to try | What to confirm |
| --- | --- | --- |
| Cattle, barns, batches | “Bò DEMO-001 gần đây cân được bao nhiêu?” | Match the exact code, then report dates and kg from the returned measurements. |
| Tasks and schedules | “Lên lịch kiểm tra bò DEMO-001 ngày 02/12/2026 lúc 9 giờ, trong 30 phút.” | Show the proposal with the confirmed target and time; no schedule until approval. |
| Feeding | “Cho Chuồng A ăn 2,5 kg cỏ voi một lần lúc 8 giờ ngày 02/12/2026, trong 30 phút.” | Check the verified catalog unit; if two feed types match, ask which one before proposing. |
| Records, growth and movement | “Ghi nhận bò DEMO-001 cân 310 kg lúc 8 giờ sáng nay.” | Use a verified past time; if only a weight is given, ask when it was measured. |
| Sale plans | “Lập kế hoạch bán tên Đợt tháng 12, dự kiến ngày 12/12/2026, chưa chọn bò.” | Clearly say it is a plan, not a sale or payment. |
| Stock and reports | “Tra tồn kho cỏ voi” or “Cho tôi xem báo cáo đàn hiện tại.” | Keep reports within the authorized window; do not infer an empty stock balance from a missing record or propose a stock write. |
