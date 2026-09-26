# Ticket resolution — FE integration update (2026-09-25)

Base path `/api/v1`. Source of truth: [OpenAPI support](openapi-support-v1.yaml). This update supersedes the `RESOLVED` member-reply and list-order sections of the older 2C.4a/2C.4b checkpoint notes.

## Member workflow

- Member = the ticket creator in the selected active farm. Guest users have no ticket API.
- At `RESOLVED`, a **new** member reply returns `409 CONFLICT`. Show two actions instead of a message composer: **Đã ổn** and **Chưa ổn**. A replay of an already accepted message `Idempotency-Key` can still return its original 201 result.
- `POST /support-tickets/{id}/accept`, `X-Farm-Id`, body `{"expectedVersion":2}`: `RESOLVED → CLOSED`, returns `200 ApiResponse<TicketDetail>`. CLOSED is read-only and terminal.
- `POST /support-tickets/{id}/reopen`, `X-Farm-Id`, body `{"expectedVersion":2,"reason":"Vẫn gặp lỗi"}`: `RESOLVED → IN_PROGRESS`, persists the reason as a visible member message, returns `200 ApiResponse<TicketDetail>`.
- Fetch the latest ticket detail before decisions; a stale `expectedVersion` or wrong state returns 409. Invalid/missing reason returns 400. Another farm member cannot decide on behalf of the creator (404).

## Admin inbox

- Ticket lists now sort by `updatedAt DESC, id DESC`, so a recently updated ticket rises to the top.
- Ticket summary/detail adds nullable `lastMessageBy` (`MEMBER` or `ADMIN`) and `lastMessageAt` (UTC instant). Both are `null` if the ticket has no messages. Use `lastMessageBy=MEMBER` to label a recent member follow-up.
- Existing status, assignment, classification, reply, and tenant boundaries remain unchanged. `lastMessageBy` is derived from the latest persisted message; it is not a separate unread indicator.

## Not in this handoff

No rating, automatic closure/reminder, hard reopen limit, title-based duplicate blocker, account suspension or per-account ticket quotas. Existing admin status transition `RESOLVED → CLOSED` remains available. No real-time admin push notification is promised; admin UI should refresh/poll the ticket list.
