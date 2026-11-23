# Core transactional email module design

Status: Design approved; implementation plan updated for review. No application code or API has been changed.

## 1. Goal and scope

Add a shared transactional email capability inside `core-service` for account
verification/security, payment, support, and account onboarding. Keep business
decisions in their existing domains; the shared module owns provider-neutral
message/template handling, provider adapters/configuration, delivery attempts,
and sanitized operational status. The design must allow changing providers
without changing domain services or business templates; it does not promise
zero configuration work or automatic provider failover.

The initial integrations covered by this design are:

1. Password-reset instructions and post-reset security notice.
2. Email verification for a new farm registration before granting full access.
3. Security notices after a password change and Passkey add/removal.
4. Payment confirmation after a verified settlement has been applied, together
   with subscription lifecycle notices and paid-term expiry reminders.
5. Support-ticket receipt and platform notification, plus customer notification
   when support changes ticket status or replies.
6. Farm-worker account invitation using a one-time link for the worker to set
   their own password.

This does not create a separately deployed email microservice. SMTP is the
initial provider adapter. A later SMTP or transactional-email API provider can
be selected behind the same port/configuration boundary; provider-specific
credentials, sender-domain verification, rate limits, and delivery-feedback
setup still need to be configured and tested. No failover or provider-specific
webhook integration is included initially.

## 2. Current backend evidence

- `spring-boot-starter-mail` is already present. `PasswordResetDelivery` and
  `SmtpPasswordResetDelivery` currently serve only Auth; the SMTP adapter is
  located in the Auth domain. Password reset uses an expiring Redis token and
  invalidates it when delivery fails.
- Mail sending is asynchronous through the existing `mailExecutor`; there is no
  durable email outbox or retry record.
- PayOS events are deduplicated and verified, and subscription entitlement
  application is a separate idempotent step. Email must not be sent merely when
  checkout is created or when an unverified webhook arrives.
- Support-ticket changes already create in-app notifications. No email sender is
  currently called from support flows.
- Farm-worker creation currently requires a password and sets
  `mustChangePassword=true`. The approved direction for this email onboarding
  slice is now a one-time invitation link instead of sending a password through
  email. This replaces the prior temporary-password onboarding choice for new
  worker accounts. Follow-up approved 2026-09-30: retire the legacy flag through
  guarded V70; resolve any remaining temporary-password accounts before upgrade.
- Farm registration currently creates an enabled user, owner membership, farm,
  and default subscription and returns an authenticated response. There is no
  persisted email-verification state or verification endpoint. The proposed
  change requires new owner registrations to verify before full access; existing
  accounts will be grandfathered as verified during migration to avoid
  unexpectedly locking out current users.
- Password change/reset and Passkey add/remove currently do not send post-event
  security notices. These notices must remain supplementary: delivery/provider
  failure must not undo an already committed credential or Passkey change.
- Subscription lifecycle supports scheduled paid-plan changes and end-of-term
  cancellation; there is no automatic provider charge. Email must reflect
  persisted lifecycle state and must not imply an automatic renewal or charge.
- Email templates need Vietnamese and English content. The current `User` model
  has no persisted language preference; default locale will therefore be a
  configurable Vietnamese locale until a user preference is added separately.

## 3. Architecture options considered

### A. Keep per-domain SMTP implementations

Smallest immediate change, but each domain would duplicate templates, SMTP
configuration, retries, localization, and delivery logging. Rejected because
the requested use cases span multiple domains.

### B. Shared email module inside Core API — recommended

Provide one provider-neutral typed application boundary, an SMTP adapter, and
durable outbox-backed delivery for business notifications. Auth, subscription,
support, onboarding, and farm domains request named templates and provide
bounded data; they do not use `JavaMailSender` or provider SDKs directly. This
gives reuse and provider replacement without introducing another deployable
service.

### C. Separate email microservice

Would isolate deployment and provider load, but currently adds service
authentication, network failure modes, deployment/configuration, and a separate
operational surface for a low-volume application. Reconsider only if email
volume, ownership, or scaling becomes independently significant.

## 4. Proposed module boundary

Use a package such as `integration.email` for transport and template concerns:

- `EmailSender`: provider-neutral port accepting a typed message/template
  request and returning a normalized delivery result; business domains do not
  depend on Spring Mail or provider SDK types.
- `SmtpEmailSender`: initial adapter using the existing Spring Boot mail
  dependency and TLS-validated configuration. Future adapters implement the
  same port and translate provider-specific errors to bounded internal results.
- `EmailProviderConfiguration`: selects one configured adapter (initial value
  `smtp`) and validates only that provider's required settings. Switching
  provider must not require changing domain event producers, template IDs, or
  outbox semantics. Adapter selection is deployment configuration, not dynamic
  per-message failover.
- `EmailTemplateRenderer`: named templates with Vietnamese/English variants,
  safe variable interpolation, and plain-text output initially. No user-supplied
  content is interpreted as HTML.
- `EmailOutbox`: durable delivery for business events that must survive process
  restarts, with idempotency key, attempt count, next-attempt time, bounded
  error metadata, and sent/dead-letter state.
- A scheduled worker claims small batches safely across multiple Core instances,
  sends outside the database transaction, then records the result. Delivery is
  at-least-once; event idempotency prevents duplicate jobs, but SMTP cannot
  guarantee exactly-once delivery after an ambiguous network timeout.

Outbox records must contain only the minimum recipient/template data needed.
Password-reset, email-verification, and account-invitation secrets must never
appear in logs or plaintext outbox fields. If a secret must cross the outbox
boundary, its payload must be encrypted at rest with an independently
configured key and erased after successful delivery/expiry. Token hashes remain
the validation source of truth.

Configuration includes selected provider, sender identity, provider-specific
endpoint/credentials/TLS policy, support destination, public web origin, default
locale, verification/invitation token TTLs, paid-term reminder offsets, outbox
polling/batch/retry bounds, and the encryption key for secret-bearing queued
mail. Production startup must fail closed when the selected provider's required
settings are absent or insecure. Secrets remain environment/secret-manager
values, never source-controlled.

## 5. Event and security behavior

### Password reset

Keep the generic API response and existing short-lived, single-use Redis token
semantics. Render a locale-specific reset message through the shared module. Do
not persist the raw reset token in SQL or logs. Delivery failure continues to
invalidate the token; rate limits and account-enumeration protections remain
unchanged.

After a password reset succeeds, enqueue a separate minimal security notice to
the account's verified address. A failed notice must not restore the old
password or otherwise reverse the reset. Never include the new password, reset
token, or full request metadata.

### Farm-owner email verification

- A new `/onboarding/farms` registration creates only a pending registration
  draft; it does not create a user, visible farm, membership, or default
  subscription and does not return an authenticated session. This avoids
  granting access, reserving an inactive account indefinitely, or counting an
  unverified farm in platform operations. The draft reserves normalized email
  and username only while it is pending.
- Persist the submitted password only as the normal one-way password hash in
  the draft; never store the raw password. On verification, atomically create
  the user, farm, owner membership, and default subscription from the draft.
- Send a random, single-use verification link valid for 24 hours. Store only a
  token hash for validation; encrypt the raw token in the outbox payload with
  the separately configured key and clear it after delivery or expiry. Reissue
  invalidates prior outstanding links. Pending registration data expires and
  is purged 7 days after initial registration; resending does not extend that
  limit, and a token must not remain valid beyond the draft's expiry. The email
  address is then available for a fresh registration.
- The 24-hour token validity and 7-day draft retention are SmartCattle policy
  choices, not durations mandated by a standard. They follow OWASP's guidance
  for random, single-use, time-limited verification tokens and no activation
  before verification: [Email Validation and Verification Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Email_Validation_and_Verification_Cheat_Sheet.html).
- A public verification operation consumes the token and draft atomically,
  creates the verified user, farm, owner membership, and default subscription,
  then issues the normal authenticated session. Preserve the existing
  all-or-nothing farm-onboarding guarantee.
- Provide a rate-limited resend operation with a generic response that does not
  reveal whether an address is registered or pending. Email delivery failure
  leaves the draft pending and safely resendable. Expired drafts are purged so
  their reserved email and username can be used in a fresh registration.
- Existing accounts are grandfathered as verified during migration so this
  rollout does not unexpectedly lock out current users. Worker invitation
  acceptance also establishes ownership of the invited address and marks that
  worker's email verified.

### Post-event security notices

- Enqueue a minimal notice after a successful password change, successful
  password reset, and successful Passkey registration or deletion. Send only to
  the account's verified address and only after the state change commits.
- Notices identify the event and give a safe route to account support; they
  contain no credential, token, Passkey material, or sensitive device details.
  Provider outages do not roll back a committed security change; durable retries
  are handled by the outbox.
- Do not email every login, routine farm operation, or notification-inbox event
  as part of this slice.

### Payment confirmation

Create a notification only after settlement application and entitlement update
have succeeded, in the same database transaction as the applied-state change.
Use the settlement identity as the deduplication key. Include a minimal receipt
summary (plan, amount/currency, reference, and timestamp when available); do not
include bank/account secrets, webhook payloads, or payment credentials. Replayed
PayOS events must not create a second logical email.

### Subscription lifecycle notices

- Send confirmation only after a scheduled plan change or end-of-term
  cancellation has been committed. For a paid plan change, combine the receipt
  with its effective date rather than sending a duplicate schedule email.
- Send a follow-up when a scheduled lifecycle transition is actually applied or
  superseded, using the final persisted status. A cancellation notice must state
  that access remains until the effective date, the farm then returns to the
  default plan, and no refund or automatic charge occurs.
- Send paid-term expiry reminders 7 days and 1 day before expiry when the
  persisted subscription state still warrants a reminder. Deduplicate by
  subscription and reminder offset; suppress a reminder if a committed paid
  renewal/change already preserves paid access beyond that expiry. A scheduled
  cancellation may receive a reminder that clearly states the downgrade date.
  Make the offsets configurable, with 7 and 1 days as initial defaults.
- All messages are driven from committed, idempotent state transitions—not
  checkout creation, unverified webhooks, or speculative client state. Do not
  imply that a payment method will be charged automatically.

### Support tickets

- On accepted ticket creation, enqueue a message to the configured support
  mailbox and a receipt to the requesting member.
- On an accepted admin reply or status change, notify the ticket creator with a
  minimal message and an authenticated link back to SmartCattle. Existing in-app
  notifications remain canonical; email is supplementary.
- Do not email full ticket/conversation bodies by default. Avoid notifying on
  idempotent replay or rejected commands.
- The initial slice targets the existing support-ticket workflow. The separate
  support-conversation flow remains out of scope; it must not be silently
  double-notified if both workflows represent the same customer issue.

### Worker invitation and password setup

- Creating a worker creates a pending invitation, not an immediately usable
  password credential. Since the current `users.password` column is non-null,
  persist a per-account cryptographically random placeholder only through the
  existing password encoder, discard its raw value, and replace the hash when
  the worker accepts the invitation; the account stays disabled in the interim.
  The invitation token is random, single-use, expiring (24 hours), stored as a
  hash for validation, and sent only in the HTTPS link to the configured public
  web origin.
- The new user remains unable to authenticate until the invitation is accepted.
  Acceptance sets a user-chosen password, consumes the token atomically, enables
  the account. The retired temporary-password flag is not part of the new flow.
- Re-invitation invalidates prior outstanding tokens; expired/replayed tokens
  fail uniformly. Apply rate limits to create/resend/accept operations.
- Remove the password from the worker-create request; add a resend invitation
  operation and a public activation/initial-password endpoint. Update OpenAPI
  and FE contract. Do not send a plaintext or temporary password by email.

## 6. Data/API impact and boundaries

Expected backend changes include Flyway migrations for email outbox,
verification/invitation token state, persisted email-verification status, and
pending farm-registration drafts; provider-selectable email configuration with
SMTP as the initial adapter; public verification/resend and
invitation-acceptance contracts; and integrations in Auth, onboarding,
subscription, support-ticket, and farm-worker services. Exact table and route
names will be specified in the implementation plan after this updated design
is approved.

No email is sent from inside an open database transaction. Domains enqueue
messages transactionally; the worker performs external SMTP I/O afterward.
Password reset remains a security-special short-lived path and must not be
forced into the general outbox if doing so requires storing its secret without
the defined encryption boundary.

Not in scope: bulk marketing/newsletters, SMS/push delivery, a standalone email
microservice, user language-preference UI/API, provider failover, HTML-heavy
template infrastructure, or changing existing farm-owner/platform-admin
credentials.

## 7. Verification criteria

- Unit tests cover template locale/fallback, escaping, required variables,
  provider configuration, and sanitized failure handling.
- PostgreSQL integration tests cover outbox atomic enqueue, deduplication,
  competing workers, retries/dead-letter transitions, and no external send
  inside the transaction.
- Auth tests cover reset token secrecy/failure invalidation and invitation
  expiry, replay, revocation, rate limits, disabled-before-acceptance, and
  enabled-after-acceptance; registration tests cover pending owner access,
  verification expiry/replay/resend, draft cleanup, and session issuance only
  after verification.
- Security-notice tests prove only successful committed password/Passkey events
  enqueue sanitized messages and provider failure does not undo the event.
- Payment/subscription tests prove only applied settlements enqueue one receipt,
  reminders are deduplicated/suppressed against extended terms, and lifecycle
  notices reflect applied/superseded persisted outcomes.
- Support tests prove only accepted ticket/reply/status changes enqueue the
  intended recipients and existing in-app notification behavior remains.
- Production configuration tests require TLS and required sender/support
  settings. Docker configuration passes only required values and never embeds
  credentials.
- OpenAPI and FE handoff identify the new farm-registration verification and
  worker-invitation endpoints, changed onboarding response, and changed
  worker-create payload. FE/browser acceptance remains a separate integration
  check.

## 8. Decisions for review

1. Shared module in Core (not a microservice), provider-neutral port, SMTP first,
   provider selection by configuration, and durable outbox for business notices
   are the recommendation. Provider replacement is supported by adding/selecting
   an adapter; automatic failover is not included.
2. Newly registered farm owners must verify email before full access; existing
   accounts are grandfathered as verified to preserve access.
3. Payment email is sent only after settlement is applied; lifecycle notices
   use committed subscription states and existing no-auto-charge semantics.
4. Post-event security email is sent after successful password/Passkey changes
   and remains supplementary; delivery failure never reverses those changes.
5. Support email is supplementary to the in-app inbox and targets ticket flows,
   not the separate support-conversation flow.
6. New worker onboarding uses a one-time invitation link and user-set password,
   replacing temporary-password delivery for new accounts.
7. Vietnamese is the initial default locale; language preference persistence
   remains a separate feature. Support messages use a configured platform
   mailbox and minimal authenticated links rather than full ticket bodies.

These approved decisions are now reflected in the implementation plan. Review
that plan before implementation. No code, dependency, migration, Docker
configuration, API, or commit has been changed by this design update.
