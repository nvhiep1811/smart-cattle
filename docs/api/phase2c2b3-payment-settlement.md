# 2C.2b.3 — PayOS payment evidence and subscription settlement

## Current boundary

This slice separates three concerns that must not be conflated:

1. the local subscription order and immutable offer snapshot;
2. PayOS dispatch/reconciliation state (`CREATING`, `PENDING` or
   `RECONCILIATION_REQUIRED`); and
3. verified payment evidence and entitlement application.

The browser return URL, a QR display, a locally `PENDING` dispatch or an
unverified provider observation never activates a paid subscription.

## Provider evidence

`POST /api/v1/webhooks/payos` is public only because PayOS calls it. When the
merchant configuration is enabled, the server:

- verifies the root envelope code, HMAC-SHA256 signature and scalar data shape;
- accepts only safe positive `orderCode` and amount values and bounded provider
  identifiers;
- matches the configured provider channel, local order code, exact integer VND
  amount, payment-link identity and provider reference;
- stores normalized event evidence, state and rejection reason without storing
  raw account/bank fields; and
- returns the same safe result for duplicate delivery. The database `ON CONFLICT
  DO NOTHING` path plus a read-back makes delivery idempotent even when the same
  webhook arrives concurrently.

Events are retained in `subscription_payment_events` with states:

| State | Meaning |
| --- | --- |
| `UNMATCHED` | Signed provider event is retained for audit but has no current local order binding. |
| `REJECTED` | The event is bound or recognized but fails success, amount, currency or link validation. |
| `VERIFIED` | The event satisfies the provider/order binding and has a pending settlement row. |
| `APPLIED` | The corresponding entitlement application completed successfully. |

`subscription_payment_settlements` is a separate one-per-order record. Its
`VERIFIED_PENDING_APPLY` and `RETRYABLE` states are scanned by
`PaymentSettlementWorker`; failures do not erase the payment event. `APPLIED`
is idempotent and does not change the dispatch row from `PENDING`, so payment
evidence remains visible without blocking the next order. V28 adjusts the
unresolved-order index accordingly; farm-locked application logic still blocks
orders while a prior payment is unresolved.

V97 additionally resolves APPLIED orders left in CREATING or
RECONCILIATION_REQUIRED without fabricating a provider link. V98/V99 allow a
replacement checkout after server-validated terminal-unpaid evidence, preserving
the first resolution separately from mutable provider observations. A later
UNDERPAID/PAID observation remains writable and can enter recovery; verified
unapplied money and partial-paid/unknown outcomes still block new preparation.

## Recovery from provider GET

`POST /api/v1/farms/{farmId}/subscription/orders/{orderId}/reconcile` performs
the signed, read-only PayOS GET outside the transaction that locks the local
dispatch identity. The observation is then re-locked and stored. Only a `PAID`
observation with a non-empty provider transaction reference is eligible to enter
the same settlement path as a webhook. The GET observation must still match the
stored order code, amount and payment-link identity; no checkout URL or QR value
is fabricated from GET data.

## Entitlement rules approved for this iteration

- **PURCHASE:** a verified payment replaces the active default/free plan, or
  expires an elapsed paid term, then starts a full new calendar-month term.
  Preparing another purchase is blocked while a previously purchased plan
  change is awaiting activation.
- **RENEW:** the selected plan must equal the current effective paid plan; the
  purchased calendar-month period is appended to the existing expiry in
  `Asia/Ho_Chi_Minh`.
  If application is delayed past the natural expiry of the persisted, still-current
  basis, a full purchased period starts at application time. Previously purchased
  queued changes are shifted without reducing their duration.
- **CHANGE:** a different paid plan is scheduled at the current term end, with
  no prorated credit or deduction. Further paid changes are queued after the
  last scheduled paid term; paying twice for the same target plan extends that
  plan for both purchased terms. `SubscriptionChangeScheduler` activates each
  recorded change only after its effective time.
  For the same naturally expired basis, the new term starts no earlier than
  application time or the end of already purchased queued terms. Neither late
  operation silently replaces a different current paid subscription.

Farm and active-subscription rows are locked before applying the entitlement.
The settlement worker retries failed applications, and a scheduled change has
its own durable state (`SCHEDULED`, `APPLIED`, `RETRYABLE`, `CANCELLED`).

## Owner API and configuration

- `POST /api/v1/farms/{farmId}/subscription/orders/{orderId}/checkout` creates
  or replays a PayOS link and returns only sanitized checkout data.
- `POST /api/v1/farms/{farmId}/subscription/orders/{orderId}/reconcile` returns
  the sanitized local dispatch/provider observation.
- Both routes require an active `FARM_OWNER` and validate `X-Farm-Id` when it is
  supplied.
- The PayOS transport, webhook controller and settlement worker are disabled by
  default. Enabling production use requires merchant credentials, valid HTTPS
  cancel/return URLs, a dedicated channel/order-code coordination decision and
  an authorized merchant test. No invoice issuance, card provider or refund
  flow is included in this slice.

Migrations added by this slice are `V26__subscription_payment_events.sql`,
`V27__scheduled_subscription_changes.sql` and
`V28__settled_payment_orders_unresolved_index.sql`.

## Official contract references

- [PayOS API](https://payos.vn/docs/api/)
- [PayOS webhook data](https://payos.vn/docs/du-lieu-tra-ve/webhook/)
- [PayOS webhook signature verification](https://payos.vn/docs/tich-hop-webhook/kiem-tra-du-lieu-voi-signature/)

The implementation follows the current documented HMAC envelope and retains
the conservative rule that an unknown provider shape is not a payment success.
