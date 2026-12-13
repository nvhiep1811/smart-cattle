# Hỗ trợ (farm portal) — `/app/support`

Design: https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN · API: `docs/api/openapi-support-v1.yaml`,
handoff `docs/api/phase2c4g-ticket-rating-autoclose-quota.md`.

## Screens

- `/app/support` — list (left, 400px) + empty state.
- `/app/support/:ticketId` — ticket detail: header, `TicketStepper`, `TicketActionBar` (state-dependent),
  then the exchange (`TicketTimeline`, the only part that scrolls, pinned to the newest entry) with the reply
  box, the "Chưa ổn" reason form or a read-only note fixed at its bottom. `⋮` opens `TicketInfoMenu`.
- `/app/support/new` — `NewTicketPane`: points to open tickets first, then category, impact, title, description.

## Rules

- Data: `hooks/queries/tenant/useSupportTickets.ts` → `api/tenant/supportTickets.ts`. Every call sends the farm
  from `useFarmSession()` as `X-Farm-Id`; query keys start with `tenant` so switching farm drops them.
- Accept/reopen send `expectedVersion`; a 409 (support changed it, or it auto-closed) refetches the ticket.
- Quota comes from `GET /support-tickets/quota`; the create button and form lock at the limit.
- `TicketStepper`, `TicketTimeline`, `ticketLabels` live in `components/domain` for reuse by the admin desk.
- Desktop first; below `lg` the list and the detail show one at a time.
- The create form uses a SUPPORT_TICKET_CREATE draft. Replies use SUPPORT_TICKET_MESSAGE with the ticket ID.
  Only READY files can be sent. Sequence 0 holds opening files, not a separate reply.
  See docs/api/core-attachments-handoff.md for limits and permission checks.
