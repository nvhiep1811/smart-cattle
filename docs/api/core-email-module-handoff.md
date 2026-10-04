# Core email module — FE integration handoff

The Core service owns transactional email. SMTP is the initial transport behind `EmailSender`; no frontend calls SMTP or the outbox directly. Email delivery is asynchronous and at-least-once: a request succeeds when its business state and outbox record commit, not when a mailbox receives the message. Provider failures retry and can end in `DEAD`; they do not create an extra payment or ticket. No public outbox-admin API exists.

Each delivery worker leases one message immediately before sending; `EMAIL_OUTBOX_BATCH_SIZE` bounds attempts per scan, not messages leased ahead of a slow send. Lease-token fencing protects database results. SMTP acceptance followed by a worker crash or a send exceeding its lease can still cause redelivery: this remains at-least-once, not exactly-once. Template values are literal; `%{...}`, dollar signs and backslashes in a plan/farm name are not interpreted as new placeholders.

## FE flows

| Action | Endpoint | Client behavior |
| --- | --- | --- |
| Register farm | `POST /api/v1/onboarding/farms` | `202 EMAIL_VERIFICATION_REQUIRED`, data `{status}`. Do not store a session or show the farm as active yet. |
| Confirm owner email | `POST /api/v1/auth/email/verification/confirm` with `{token}` | Creates owner, farm, membership and default subscription; returns the normal auth session. Token is single-use and valid for 24 hours. |
| Resend verification | `POST /api/v1/auth/email/verification/resend` with `{email}` | Generic `200` response regardless of whether a draft exists. A new link invalidates the previous token. |
| Create worker | `POST /api/v1/farms/{farmId}/workers` | Supply username, email and optional displayName—**no password**. Worker remains unable to log in while `invitationPending=true`. |
| Resend worker invitation | `POST /api/v1/farms/{farmId}/workers/{membershipId}/invitation` | Owner-only; replaces the former token with a new 24-hour link. |
| Accept worker invitation | `POST /api/v1/auth/worker-invitations/accept` with `{token,password}` | Activates/verifies the worker; then sign in separately. The password is chosen by the worker, never sent by email. |

Use the URL fragment token in the verification/invitation links only in the corresponding FE page; do not put it in analytics or logs. The current paths are `/verify-email#token=...` and `/worker-invitation#token=...` under `APP_PUBLIC_WEB_ORIGIN`. Confirm those pages on web/mobile handoff. Existing accounts were migrated to `email_verified=true`.

The verification confirm/resend and invitation accept endpoints share the authentication JSON body cap (16 KiB by default), including requests without Content-Length. HTTP 413 uses `REQUEST_TOO_LARGE`; HTTP 429 uses `TOO_MANY_REQUESTS`. Do not retry either response in a tight loop.

## Compatibility and migration

Password reset links remain single-use with a 15-minute TTL and are bound to the credential
present when issued. Changing/resetting the password or accepting a worker invitation invalidates
previously issued links. Logout-all alone does not invalidate them. Pre-upgrade UUID-only Redis
reset entries fail closed: request a new link after deploying this change. No database migration
or reset-token value is exposed to FE; the existing `INVALID_RESET_TOKEN` response is unchanged.

The current user response has no `mustChangePassword` or legacy account `role` field. Authorization uses `platformRole` and `memberships[].role`; ordinary password change/reset and token-version revocation remain available. There is no public `/auth/register` route, standalone `AuthService.register`/Auth `RegisterRequest`, or owner-assigned temporary password. `SyncDeviceDtos.RegisterRequest` remains a separate, valid device-registration contract.

V70 drops `users.must_change_password` and the unused `users.role` column without changing passwords, platform rights or memberships. It deliberately refuses to migrate if any account still has `must_change_password=true`: resolve those accounts through the previous application's password-change/reset flow before upgrading. Do not merely clear the flag. V1/V2/V64 and other applied migrations remain unchanged for upgrade history. Upgrade with the old Core instances stopped; rolling mixed-version deployments are not compatible with these removed columns.

V71 adds `subscription_payment_settlements.last_attempt_at` and a pending-retry ordering index. Failed applications move behind older unattempted settlements rather than occupying the first 50 rows forever; no paid evidence is deleted or rejected based on retry count. Apply migrations before running the new Core binary. Existing retryable records retain their state and sort by their original creation time until retried.

## Other email events

- Password reset remains Redis-token based; its raw token never enters the SQL outbox. A completed reset and password/Passkey changes queue security notices where applicable.
- A successfully applied PayOS settlement queues one VND receipt with plan, amount, provider reference and effective date. Payment replay does not queue a second receipt; scheduled changes take effect only at their recorded date. This is **not** a tax invoice.
- A paid-term cancellation queues an end-of-term notice; applied/superseded cancellation and applied plan change queue final-state notices. A 7-day or 1-day expiry reminder is keyed per subscription and window, expires with the paid term, and is suppressed by a committed future paid term. Nothing implies automatic charging or refund.
- A newly accepted support ticket queues creator receipt and platform notice. Admin reply/status transition queues a creator update; member replies, assignment, classification and request replays do not. Email contains ticket ID/link/update type, never ticket title, body or reply text. The in-app inbox remains unchanged.

## Deployment and manual acceptance

Set `EMAIL_PROVIDER=smtp`, `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM`, `SUPPORT_EMAIL_TO`, `APP_PUBLIC_WEB_ORIGIN`, and `EMAIL_OUTBOX_ENCRYPTION_KEY` (Base64 for 32 random bytes). Production also requires `EMAIL_OUTBOX_DELIVERY_ENABLED=true`, SMTP STARTTLS enabled/required and HTTPS public origin. Dev defaults delivery to `false`: outbox records remain queued; it does **not** mean email was delivered. Expired secret-bearing records are purged independently even when sending is disabled. Never reuse JWT or SMTP secrets as the outbox encryption key; keep the encryption key stable across restarts and backups while pending encrypted messages exist.

Automated tests use the existing isolated PostgreSQL/Redis test services and a fake sender; they do not prove delivery to a real inbox. Before handoff acceptance, exercise owner verification, invite acceptance, reset, one real paid settlement and webhook replay, ticket notices, unsubscribed/no-auto-charge wording, disabled-SMTP retry, and responsive web/mobile deep links against a controlled mailbox. See `openapi-core-v1.yaml`, `openapi-farm-workers-v1.yaml`, `openapi-subscription-lifecycle-v1.yaml`, and `openapi-support-v1.yaml` for request/response shapes.

## Backend verification evidence — 2026-09-30

- The complete Core regression suite passed with zero failures/errors, including verification/invitation single-use tokens, resend rotation, password reset, outbox encryption/lease/retry/concurrency, and payment/support/subscription email events. The package build and dev/prod Compose configuration checks also passed.
- A controlled live Gmail SMTP smoke passed required STARTTLS authentication and one send through the actual Core template renderer and selected `SmtpEmailSender`. The recipient was the configured SMTP account itself. The message was explicitly labeled `[SMTP TEST]`; it created no business ticket. Provider acceptance: `SMTP-SMOKE-3b46a956`.
- Smoke coverage was renderer → selected sender → SMTP provider. Outbox delivery behavior was covered by the PostgreSQL integration tests. SMTP provider acceptance is recorded separately from arrival in the recipient's inbox, which the backend cannot observe.
- The running dev Core container reported email delivery enabled and STARTTLS required; the dev outbox contained no records at the inspection point. SMTP credentials and `.env` contents were kept out of logs and handoff artifacts.
- FE acceptance remains pending handoff: `/verify-email`, `/worker-invitation`, reset-password navigation and mobile deep-link handling. The current web/mobile code in this repository remains the earlier authentication demo and does not contain the verification/invitation pages.
- The approved legacy-auth cleanup passed full Core regression; after removing the unused standalone registration service/DTO, a final 83-test regression across 11 auth/worker/email/OpenAPI/migration suites also passed with zero failures/errors/skips. Core package and whitespace checks passed. V70 was tested only on isolated test schemas; the running dev deployment is not automatically upgraded by these checks.
