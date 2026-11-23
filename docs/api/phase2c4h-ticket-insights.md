# Ticket insights: sender, reopen history, lifecycle, admin search and stats — FE integration update (2026-09-29)

Base path `/api/v1`. Source of truth: [OpenAPI support](openapi-support-v1.yaml). Extends [2C.4g rating, auto-close and quota](phase2c4g-ticket-rating-autoclose-quota.md). Tests: `SupportTicketInsightsIntegrationTest`.

## Database

No Flyway change. Every new field is read from existing data: `users.display_name`/`username` (V1), `farm_memberships.farm_role` (V2), `support_tickets.rating` (V30), the status audit rows in `support_ticket_audit_logs` (V31, `detail` = `{fromStatus,toStatus}`) and the `reopen:` command key on the reason message (V31). No database reset is needed.

## Tickets (member and admin)

Summary and detail add:

| Field | Meaning |
| --- | --- |
| `createdByName` | Sender's display name, else their username. |
| `createdByRole` | `FARM_OWNER` / `FIELD_WORKER` in the ticket's farm; `null` once they leave it. |
| `rating` | Now on the summary too (was detail-only), so lists can show stars. |
| `acceptedAt` | First `OPEN → IN_PROGRESS` ("Nhận xử lý"); `null` while `OPEN`. |
| `reopenCount`, `lastReopenedAt` | How often, and when last, the sender pressed "Chưa ổn" (`RESOLVED → IN_PROGRESS` by the creator). An admin "Mở lại xử lý" does not count. |

Messages add `kind` (`REPLY`, or `REOPEN_REASON` for the text sent with "Chưa ổn") and `attachments` (always `[]` for now; see below).

A reply whose `Idempotency-Key` starts with `reopen:` is refused with 400 `INVALID_INPUT`: the prefix is reserved so a reply can never pose as a reopen reason.

## Admin

- `GET /admin/support-tickets` adds filters `closeReason`, `closedFrom` (inclusive), `closedTo` (exclusive), both ISO instants, and `q` (≤100 chars): case-insensitive match on title, farm name or ticket code (id without dashes; a leading `#` is ignored; `%` and `_` match literally).
- `GET /admin/support-tickets/stats?farmId&closedFrom&closedTo` → `{closedCount, avgRating, avgHandleMinutes, byCloseReason: {MEMBER_ACCEPTED, AUTO, ADMIN}}` over tickets closed in the period. `avgRating` covers rated tickets only (one decimal); both averages are `null` with no data. `closedFrom` must be before `closedTo`, else 400.
- `GET /admin/support-tickets/{id}/events` → lifecycle steps, oldest first: `{type, at, actorId, actorRole, reason, closeReason}` with `type` in `ACCEPTED`, `RESOLVED`, `REOPENED`, `CLOSED`, `AUTO_CLOSED` and `actorRole` in `MEMBER`, `ADMIN`, `SYSTEM` (`actorId=null`). `reason` is set on a member `REOPENED`; `closeReason` on the close step. 404 for an unknown ticket. Every step bumps the ticket `version`, so key the query on it instead of polling.
- Admin conversations (`/admin/support-conversations`) and member conversations add `openedByName` and `openedByRole`, with the same rules as the ticket sender.

All admin endpoints stay `SUPER_ADMIN` only (403 otherwise); `/stats` is limited to 60 requests/min.

## Attachments (reserved, not built)

Files on tickets:

- Replies and new tickets carry real files since the attachments module (`core-attachments-handoff.md`): `attachmentIds` up to 5 uploaded file ids; `ATTACHMENTS_NOT_SUPPORTED` is gone.
- `TicketMessage.attachments` and `TicketDetail.attachments` are `FileSummary[]` (`id, fileName, mediaType, sizeBytes, state, downloadPath`) from `openapi-attachments-v1.yaml`.
- web-admin still shows the paperclip as "sắp có" until the upload flow is wired; the timeline renders `attachments` when present.

## Not in this handoff

Real file uploads and storage, the sender's phone number (no column in `users`), SLA/first-response fields that would need a new migration.
