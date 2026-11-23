# Ticket rating, auto-close and creation quota — FE integration update (2026-09-26)

Base path `/api/v1`. Source of truth: [OpenAPI support](openapi-support-v1.yaml). Design: `docs/superpowers/specs/2026-09-26-support-ticket-rating-autoclose-quota-design.md`. Extends [2C.4f ticket resolution](phase2c4f-ticket-resolution.md).

## Database

No new Flyway migration (team rule while phase branches overlap): new columns were added to `V30__support_tickets.sql` and the `AUTO_CLOSE` audit action to `V32__support_ticket_classification_audit.sql`. **Reset your dev database** after pulling (`docker compose -p docker --env-file .env down -v`, then `up`); an existing database fails Flyway validation on the changed checksums.

## Member

- `POST /support-tickets/{id}/accept` accepts optional `rating` (1–5) and `comment` (≤1000, needs a rating): `{"expectedVersion":2,"rating":4,"comment":"Xử lý nhanh"}`. Omit both to close without a rating. The rating cannot be changed later.
- Ticket summary/detail add `resolvedAt`, `autoCloseAt`, `closedAt`, `closeReason` (`MEMBER_ACCEPTED`, `AUTO`, `ADMIN`); detail adds `rating`, `ratingComment`. Show the countdown from `autoCloseAt` while `RESOLVED`; it is null in every other state. `resolvedAt` stays set after the ticket closes (accepted, auto or admin) and is cleared only when the ticket is reopened.
- A `RESOLVED` ticket the member does not confirm is closed by the server after 72h (`closeReason=AUTO`, no rating) and the member gets an inbox notification "Yêu cầu hỗ trợ đã tự đóng". A late accept/reopen then returns 409 — refetch the ticket.
- Creation limits per member per farm: 3 active tickets (`OPEN`, `IN_PROGRESS`, `RESOLVED`) and 5 new tickets per local day (Asia/Ho_Chi_Minh). Over the limit, `POST /support-tickets` returns 409 with `code=SUPPORT_TICKET_QUOTA_EXCEEDED`.
- `GET /support-tickets/quota` → `{activeCount, activeLimit, createdToday, dailyLimit, dailyResetsAt}` for the "2/3 đang mở · còn 4/5 lượt hôm nay" bar. Refetch it after create, accept, reopen.

## Admin

- Admin ticket detail shows `rating`, `ratingComment`, `closeReason`. Admin close records `closeReason=ADMIN`.
- Platform audit rows for `AUTO_CLOSE` have `actorId=null`.

## Configuration

`app.support.active-limit` (3), `daily-limit` (5), `auto-close-after` (PT72H), `zone` (Asia/Ho_Chi_Minh), `auto-close.enabled` (true), `auto-close.scan-delay` (PT5M); env `SUPPORT_*` overrides in `application.yaml`.

## Not in this handoff

Attachments, a reminder before auto-close, reopen limits, rating aggregates for admins.
