# Core email module — FE integration handoff

The Core service owns transactional email. SMTP is the initial transport behind `EmailSender`; no frontend calls SMTP or the outbox directly. Email delivery is asynchronous and at-least-once: a request succeeds when its business state and outbox record commit, not when a mailbox receives the message. Provider failures retry and can end in `DEAD`; they do not create an extra payment or ticket. No public outbox-admin API exists.

Latest live checkpoint (2026-10-08): one synthetic email sent through the actual
Core renderer and `SmtpEmailSender` using Resend SMTP. Authentication, TLS,
plain-text/HTML MIME alternatives and SMTP `250` acceptance passed. Resend
reported `delivered`; the operator confirmed mailbox receipt. No recipient,
credentials or token links are recorded here. This verifies the delivery path,
not every template in every mail client or FE/mobile link handling.

Each delivery worker leases one message immediately before sending; `EMAIL_OUTBOX_BATCH_SIZE` bounds attempts per scan, not messages leased ahead of a slow send. Lease-token fencing protects database results. SMTP acceptance followed by a worker crash or a send exceeding its lease can still cause redelivery: this remains at-least-once, not exactly-once. Template values are literal; `%{...}`, dollar signs and backslashes in a plan/farm name are not interpreted as new placeholders.

## FE flows

| Action | Endpoint | Client behavior |
| --- | --- | --- |
| Register farm | `POST /api/v1/onboarding/farms` | `202 EMAIL_VERIFICATION_REQUIRED`, data `{status}`. Do not store a session or show the farm as active yet. |
| Review farm details | `POST /api/v1/auth/email/verification/preview` with `{token}` | Requires both registration flags, as do registration, confirmation and resend. Never auto-confirm. No session or token consumption. |
| Confirm owner email | `POST /api/v1/auth/email/verification/confirm` with `{token,password,acceptedTerms:true}` | Creates owner, farm, membership and default subscription; returns the normal auth session. Token is single-use and valid for 24 hours. |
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
  Security notice intent now commits in the same SQL transaction as the auth change;
  enqueue failure rolls back that change instead of being swallowed after commit.
  Delivery remains asynchronous. A consumed Redis reset token is not restored if SQL
  rolls back: request a fresh reset link rather than replaying the old token.
  Claiming no longer sweeps the entire outbox. Independent maintenance handles at most
  100 expired, 100 exhausted and 100 retention rows per tick, even when delivery is disabled.
- A successfully applied PayOS settlement queues one VND receipt with plan, amount, provider reference and effective date. Payment replay does not queue a second receipt; scheduled changes take effect only at their recorded date. This is **not** a tax invoice.
- A paid-term cancellation queues an end-of-term notice; applied/superseded cancellation and applied plan change queue final-state notices. A 7-day or 1-day expiry reminder is keyed per subscription and window, expires with the paid term, and is suppressed by a committed future paid term. Nothing implies automatic charging or refund.
- A newly accepted support ticket queues creator receipt and platform notice. Admin reply/status transition queues a creator update; member replies, assignment, classification and request replays do not. Email contains ticket ID/link/update type, never ticket title, body or reply text. The in-app inbox remains unchanged.

## Deployment and manual acceptance

### Resend SMTP and branded templates — 2026-10-08

Resend is selected through the existing SMTP adapter: keep `EMAIL_PROVIDER=smtp`, set
`MAIL_HOST=smtp.resend.com`, `MAIL_PORT=587`, `MAIL_USERNAME=resend`, and use a Resend
API key as `MAIL_PASSWORD`. `MAIL_FROM` must belong to a domain verified in Resend.
Enable SMTP auth and both STARTTLS flags. Keep `SUPPORT_EMAIL_TO` as a monitored
support mailbox: it receives platform notices and is now also the outgoing Reply-To.
Switching the sending provider does not migrate or create an inbound support mailbox.
See [Resend SMTP documentation](https://resend.com/docs/send-with-smtp).

The 13 existing email types now have an HTML alternative and retain plain-text
content for clients that cannot display HTML. Thymeleaf is used independently of MVC;
the shared layout is `services/core-service/src/main/resources/email/transactional.html`,
with per-event Vietnamese/English copy in `email/messages_vi.properties` and
`email/messages_en.properties`. Edit these resources rather than building markup in
domain services. Restart/rebuild the application to load changed classpath templates.

Rendering keeps the existing variable allowlists, token handling and one-pass
interpolation. User text is HTML-escaped, never treated as template expressions.
Only HTTP(S) links without userinfo are accepted for actions; `mailto:` is allowed
only for support links. HTTP remains available for existing local-dev workflows;
production still requires the existing HTTPS origin/reset-link configuration. Empty
optional actions/details are omitted from HTML, and their full optional sentences
are omitted from plain text. Date/time presentation is localized
in both HTML and plain text: Vietnamese `08/10/2026, 17:00:00 (UTC+07:00)`, English
`08 Oct 2026, 17:00:00 (UTC+07:00)`. `EMAIL_DEFAULT_TIME_ZONE` selects one deployment-wide
IANA zone, defaulting to `Asia/Ho_Chi_Minh`, independently of language/JVM timezone.
The displayed UTC offset follows that zone at the event timestamp, including DST;
an invalid zone fails configuration binding. This is **not** automatic detection of
the recipient's country or timezone. There is no per-user/farm timezone preference
yet; `EMAIL_DEFAULT_LOCALE` also remains the deployment's default language. This applies to link
expiration and `appliedAt`, `effectiveAt`, `expiryAt`, `downgradeAt`; stored instants,
token deadlines remain unchanged. ISO date-only legacy values
are localized without inventing a time; unzoned or unparseable legacy values are
preserved rather than guessed. No tracking pixels, external fonts or image dependencies
are added. MIME mail contains UTF-8 text/plain and text/html alternatives; errors and
message `toString()` remain redacted. Migrations, retries and HTTP API contracts are
unchanged. SMTP retry is not a guarantee of exactly-once delivery.

VND payment amounts use localized grouping (`100.000 ₫` / `100,000 VND`) without
changing the recorded amount. Support states use readable VI/EN labels; `ADMIN_REPLY`
is presented as a support reply, not a ticket status. New lifecycle messages carry
optional `changeType` context to distinguish an applied plan change from an applied
end-of-term cancellation. Superseded cancellations show the **previously scheduled**
date, not a current effective date. Legacy outbox messages lacking that context use
neutral wording; they are not guessed to be cancellations.

Verification and invitation mail show the existing token deadline, rather than
promising a new 24-hour window from delivery. Password reset passes its deadline
from token creation to async delivery; Redis retains its existing 15-minute TTL.
The displayed deadline is sampled immediately before Redis storage, so it may be
slightly conservative under storage latency; delivery never grants a fresh TTL.
Missing or already expired reset deadlines fail delivery without sending a link.

`.env.example` now documents Resend defaults with delivery disabled and placeholder
credentials. The actual `.env` and running containers are not changed by this source
update. After setting real credentials, rebuild Core for the new code and recreate
its container; later credential-only changes require recreation, not a new build.
Preserve the existing outbox encryption key and public web/reset URLs. Existing
dev/prod Compose mappings include `EMAIL_DEFAULT_TIME_ZONE`; omit it to retain Vietnam
time, or supply a valid zone such as `America/New_York`. No `RESEND_*` mapping
or separate `EMAIL_PROVIDER=resend` adapter is introduced.

Browser previews use synthetic recipients, tokens and business data. They can verify
layout but do not prove Gmail/Outlook rendering or Resend delivery. Verify a controlled
inbox and monitored Reply-To after deployment; do not confuse SMTP acceptance with
inbox arrival. No real email is sent automatically by regression tests.

Set `EMAIL_PROVIDER=smtp`, `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM`, `SUPPORT_EMAIL_TO`, `APP_PUBLIC_WEB_ORIGIN`, and `EMAIL_OUTBOX_ENCRYPTION_KEY` (Base64 for 32 random bytes). Production also requires `EMAIL_OUTBOX_DELIVERY_ENABLED=true`, SMTP STARTTLS enabled/required and HTTPS public origin. Dev defaults delivery to `false`: outbox records remain queued; it does **not** mean email was delivered. Expired secret-bearing records are purged independently even when sending is disabled. Never reuse JWT or SMTP secrets as the outbox encryption key; keep the encryption key stable across restarts and backups while pending encrypted messages exist.

Automated tests use the existing isolated PostgreSQL/Redis test services and a fake sender; they do not prove delivery to a real inbox. Before handoff acceptance, exercise owner verification, invite acceptance, reset, one real paid settlement and webhook replay, ticket notices, unsubscribed/no-auto-charge wording, disabled-SMTP retry, and responsive web/mobile deep links against a controlled mailbox. See `openapi-core-v1.yaml`, `openapi-farm-workers-v1.yaml`, `openapi-subscription-lifecycle-v1.yaml`, and `openapi-support-v1.yaml` for request/response shapes.

## Backend verification evidence — 2026-09-30

### Additional verification — 2026-10-08

#### Final template usability review

- Reviewed all 13 email types in VI/EN and their lifecycle/support/optional-field
  variants, preserving the existing shared table layout and business rules.
  HTML fallback URLs are now clickable and remain fully copyable, including token
  fragments. Contact fallback links use `mailto:` in `href` but show only the email
  address, with email-app instructions instead of browser instructions. Plain-text
  alternatives remain plain text; no tracking or external assets were added.
- Reset mail places the primary action before the manual code alternative; code-only
  messages remain supported. Links have visible keyboard focus and enlarged fallback
  touch targets. Inbox preheaders explain the purpose instead of repeating subjects,
  including support replies and cancellation/plan-change variants. Generic token/link
  expiry is displayed only for secret-bearing templates: subscription outbox delivery
  deadlines no longer appear as a duplicate expiry line. Dispatch expiry is unchanged.
- Five new tests first failed on those behaviors; after the fixes, the renderer
  regression passed **25/25**, with zero failures/errors/skips.
- The latest complete Core regression, including the Product Design follow-up below,
  finished with **exit 0: 355 classes, 2,333 tests, zero failures/errors,
  26 skipped opt-in tests**. PostgreSQL/Redis
  used the isolated test environment; live email/provider delivery was disabled.
  Skipped tests are not claimed as verified. Current full-run evidence:
  `tmp/email-core-regression-20261008.json`; renderer evidence:
  `tmp/email-focused-regression-20261008.json`.
- Core package build also passed separately (`-DskipTests package`); compiled HTML
  and both locale bundles matched their source SHA256 hashes. Packaging does not
  run tests. Evidence: `tmp/email-package-20261008.json`.
- Regenerated **50 synthetic HTML previews**, including long tokens/farm names,
  reset without an action URL and web-based support contact. Static checks passed.
  Local Chromium checks covered **200 viewport/theme combinations** (320/1024 px,
  light/dark), with no horizontal overflow, missing headings, unnamed links or
  undersized link targets. Minimum contrast of directly rendered text was **6.71:1**;
  layout-only containers were excluded from text contrast measurements.
- Tab/Enter activation was checked for reset, email contact and long-token links;
  navigation was intercepted to verify exact targets without contacting a provider
  or launching an OS mail app. A style-block-stripped invitation preview retained
  its heading, links, touch targets and non-overflowing layout. Mobile light/dark
  screenshots were inspected. Evidence: `tmp/email-uiux-browser-20261008.json`;
  gallery: `tmp/email-template-preview-20261008/index.html`.
- This does not prove real Gmail/Outlook/mobile-mail rendering, OS email handler
  availability, inbox delivery or the FE destination pages. Those acceptance checks
  remain necessary with a controlled mailbox after deployment. No actual `.env`,
  provider credentials, API contract, migration or running deployment was changed.

#### Product Design follow-up

- Security-change and password-reset-completed emails now put the conditional
  support instruction before the contact button, once only. Other templates retain
  their existing action-first order; URLs, token handling and delivery are unchanged.
- Scheduled cancellation refers to the recorded cancellation time rather than a
  date "below" the note. Scheduled/applied cancellation uses context-specific plan
  and date labels. Plan changes, superseded dates and legacy payloads retain their
  existing meaning; no subscription or settlement policy changes were made.
- Three added renderer regression tests failed before the fix, then all **28/28**
  renderer tests passed, including both locales and non-cancellation controls.
- The subsequent complete Core regression passed: **355 classes, 2,333 tests,
  zero failures/errors, 26 skipped opt-in tests**. Only the existing test
  PostgreSQL/Redis containers were used; live email/provider calls were disabled.
  Evidence: `tmp/email-core-regression-20261008.json`.
- A fresh `mvn -q -DskipTests package` passed after the regression. All three
  email resources inside the executable Core JAR matched the source SHA256 hashes;
  packaging itself did not run tests. Verification summary:
  `output/playwright/email-usability-fixes-20261008/verification.json`.
- Fresh synthetic previews: `output/playwright/email-usability-fixes-20261008/previews/index.html`.
  Local Chromium checks passed **200 combinations** (50 pages, 320/1024 px,
  light/dark), with no horizontal overflow, missing heading, unnamed/undersized
  link or unresolved template variables. Mobile screenshots were inspected;
  the contact button retained visible dark-mode keyboard focus. Evidence:
  `output/playwright/email-usability-fixes-20261008/browser-checks.json`.
- No real email was sent. Gmail/Outlook rendering and FE/mobile destination behavior
  remain unverified. Restart/rebuild Core to load the changed classpath resources.

#### Previous presentation verification

- Latest presentation/configuration follow-up: **100/100 tests passed across 18
  classes**, with zero failures/errors/skips, covering renderer, MIME transport,
  reset/auth/security regression, constructor binding, outbox enqueue/cipher/dispatch,
  farm verification, subscription cancellation/reminders and lifecycle publication.
  Tests first reproduced the missing reset deadline, formatting/status/context gaps,
  glued plain-text sentences and superseded legacy date-label issue before their fixes.
  This is a scoped regression, not a new full-backend acceptance run.
- Dev/prod Compose checks passed **6/6** using `.env.example` and synthetic credentials,
  including default/overridden timezone propagation; they do not contact the daemon.
  The initial sandbox attempt failed on temporary-directory cleanup permissions;
  rerunning outside that sandbox passed without changing application behavior.
- The latest package build passed separately with tests skipped. **42 synthetic HTML
  previews** (13 email types in both languages plus lifecycle/support/optional-field
  variants) were regenerated and passed static checks for complete rendering, localized
  dates/statuses/currency and allowed links. The current gallery is
  `tmp/email-template-preview-20261008/index.html`. No new browser/client rendering or
  real inbox delivery is claimed by these static checks. Current test/build evidence:
  `tmp/email-focused-regression-20261008.json`, `tmp/email-package-20261008.json`.
- Date-format follow-up: tests first reproduced five rendering failures; after the
  change, 25/25 tests passed across renderer, SMTP, password reset, outbox, provider
  configuration, properties and post-commit publication. Coverage includes all four
  business date fields, secret-link expiry, both languages, offset/year rollover,
  date-only/legacy inputs and unchanged request/token/link data. All 26 synthetic
  previews were regenerated. A new full Core run was stopped because broad integration
  coverage exceeded this presentation-only task; its owned process tree was stopped.
  This follow-up does not claim a completed new full-suite run or live inbox delivery.
- Renderer/SMTP/reset/outbox selection regression initially passed 19 tests. After
  review, transport-error redaction was also tested for MIME, and invalid-link
  exceptions were checked for generic messages without a retained cause.
- Full Core run completed 354 classes / 2,308 tests / 26 skipped / 0 errors, with
  two failures: the native attachment child JVM did not inherit the parent's test
  schema; the post-commit fixture supplied a relative `/support` URL that is not
  usable as an email action. The runner now passes schema settings through the
  child environment; the fixture now uses an absolute HTTPS URL, without weakening
  its commit/rollback assertions. No attachment production behavior was changed.
- Follow-up regression passed **22/22** across eight classes, covering both failures
  and the latest renderer/MIME/redaction/reset/outbox tests. This is a full run plus
  verified reruns, not a single full Maven invocation with exit 0. Local evidence:
  `tmp/email-core-regression-20261008.json` and
  `tmp/email-focused-regression-20261008.json`. Skipped opt-in tests remain unverified.
- All 26 synthetic HTML previews were rendered with the actual Thymeleaf renderer.
  Browser checks covered 320/390/1024 px in light/dark mode (156 combinations), with
  no horizontal overflow, missing headings or undersized CTAs. Minimum measured
  text/button contrast was 6.71:1. Mobile and dark screenshots were inspected.
  Previews are local artifacts at `tmp/email-template-preview-20261008/index.html`;
  they are not business data, sent messages, or committed application resources.
- Existing Docker tooling tests passed 5/5 with synthetic Compose credentials.
  Focused independent review found no actionable introduced defect; its two
  suggested redaction coverage additions are included in the 22-test rerun.
- Core package build passed (`-DskipTests package`); the resulting application JAR
  contains the shared HTML template, both locale bundles and Thymeleaf 3.1.5.RELEASE.
  Packaging is separate from the regression results above; it does not run tests.
- No actual `.env`, running container, provider credential, API contract or migration
  was changed. No real email was sent. Real Resend delivery, Reply-To reception and
  Gmail/Outlook rendering still require controlled inbox acceptance after deployment.

### Earlier verification — 2026-09-30

- The complete Core regression suite passed with zero failures/errors, including verification/invitation single-use tokens, resend rotation, password reset, outbox encryption/lease/retry/concurrency, and payment/support/subscription email events. The package build and dev/prod Compose configuration checks also passed.
- A controlled live Gmail SMTP smoke passed required STARTTLS authentication and one send through the actual Core template renderer and selected `SmtpEmailSender`. The recipient was the configured SMTP account itself. The message was explicitly labeled `[SMTP TEST]`; it created no business ticket. Provider acceptance: `SMTP-SMOKE-3b46a956`.
- Smoke coverage was renderer → selected sender → SMTP provider. Outbox delivery behavior was covered by the PostgreSQL integration tests. SMTP provider acceptance is recorded separately from arrival in the recipient's inbox, which the backend cannot observe.
- The running dev Core container reported email delivery enabled and STARTTLS required; the dev outbox contained no records at the inspection point. SMTP credentials and `.env` contents were kept out of logs and handoff artifacts.
- FE acceptance remains pending handoff: `/verify-email`, `/worker-invitation`, reset-password navigation and mobile deep-link handling. The current web/mobile code in this repository remains the earlier authentication demo and does not contain the verification/invitation pages.
- The approved legacy-auth cleanup passed full Core regression; after removing the unused standalone registration service/DTO, a final 83-test regression across 11 auth/worker/email/OpenAPI/migration suites also passed with zero failures/errors/skips. Core package and whitespace checks passed. V70 was tested only on isolated test schemas; the running dev deployment is not automatically upgraded by these checks.
