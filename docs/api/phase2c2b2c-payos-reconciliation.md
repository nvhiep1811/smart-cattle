# 2C.2b.2c — payOS reconciliation (transport checkpoint)

> This page records the transport/recovery checkpoint before public checkout
> wiring. The current implementation also exposes the owner-scoped checkout
> and reconciliation routes, accepts signed webhook events, and applies
> verified settlement asynchronously. See
> `phase2c2b3-payment-settlement.md` for the current boundary and states.

## Implemented boundary: read-only GET transport

`PayOsQueryClient.lookup(orderCode, expectedAmount)` is implemented by the existing
`HttpPayOsClient`. The separate query interface preserves the existing create-only
dispatch contract. No Spring bean, public endpoint, scheduler or live credentials
are enabled by this change.

- GET `/v2/payment-requests/{orderCode}` uses the already persisted numeric provider
  identity; it sends no request body and does not create or cancel a payment link.
- Only HTTP 200 JSON with application code `00` and valid BODY HMAC is accepted.
  Canonicalization sorts root keys and keys inside transaction objects, preserves
  transaction array order and JSON scalar types, and converts root nulls to empty
  strings. Unexpected nested structures are rejected conservatively.
- Response order code and amount must match the supplied durable request. The GET
  model has no required currency field; callers must bind the expected amount to
  the persisted VND order and the correct merchant channel. If a payment link ID is
  already known, the future reconciliation service must also compare that ID.
- Returns only an observation: provider link ID, order/amount, provider status,
  amountPaid and amountRemaining. Recognized provider statuses include PENDING,
  PROCESSING, UNDERPAID, PAID, CANCELLED, EXPIRED and FAILED. Amounts must be integer,
  nonnegative and JavaScript-safe. Unsupported shapes/ranges remain unresolved.
- The observation does not infer settlement from a status or enforce a guessed
  arithmetic relationship between provider totals. In particular, `PAID` with
  inconsistent totals and cancellation with partial payment are not authorization
  to grant benefits or release the unresolved-order guard.
- HTTP/business errors (including 404), invalid signatures, mismatched identities,
  unknown statuses, malformed/oversized data and timeouts yield UNKNOWN_OUTCOME.
  None authorizes a second create attempt. The application performs no retry or
  redirect. Java's standard HTTP client may retry a failed idempotent GET at its
  connection layer; that read-only retry cannot create or cancel a payment link
  and is intentionally not used as a settlement signal.
- GET shares the client's two-request concurrency cap, 64 KiB streamed body limit,
  full-response deadline, close/cancellation lifecycle and transaction guard.
- Transactions participate in signature verification and the normalized provider
  reference is retained for settlement matching; raw provider account fields are
  not persisted or exposed. The settlement details are documented in the current
  2C.2b.3 page.

## Durable observation and recovery boundary

- Migration `V25__subscription_payment_reconciliation.sql` adds a JSONB provider
  observation and `reconciliation_checked_at`. The observation is bound to the
  existing farm/order/provider token under the farm lock.
- `PaymentReconciliationCoordinator` performs the provider GET only after the
  transaction that reads/locks the durable identity has committed. It then records
  a valid observation in a new transaction. Provider `PAID`, `CANCELLED`,
  `UNDERPAID` or other statuses never change the local dispatch state and never
  activate a subscription at this stage.
- A provider-link ID must match an already recorded POST link when one exists. For
  a lost POST response, GET may recover an observation by order code, but it does
  not fabricate a checkout URL or QR code that the GET contract did not return.
- Unknown provider results only update the checked timestamp; the existing
  `CREATING`, `PENDING` or `RECONCILIATION_REQUIRED` state remains durable and
  blocks a replacement order. An invalid observation is rejected and not stored.
- The owner authorization check applies when reconciliation is requested through
  the domain boundary. Trusted settlement/recovery workers can be added later with
  a separate internal entry point; they must not reuse an owner-facing endpoint.

## Configuration gate

`PayOsProperties` and `PayOsConfiguration` are disabled by default. The HTTP
transport and public payment boundaries are created only when `PAYOS_ENABLED=true`,
valid HTTPS callbacks and all three credentials are present; the provider origin
is restricted to the official `api-merchant.payos.vn` host and credentials are
redacted from configuration output. Tests do not load live credentials or call
payOS.

## Official contract cross-check (2026-09-14)

- [payOS API](https://payos.vn/docs/api/): GET path, authentication, envelope and fields.
- [SDK GET service](https://github.com/payOSHQ/payos-lib-java/blob/main/src/main/java/vn/payos/service/blocking/v2/paymentRequests/PaymentRequestsServiceImpl.java): BODY response signing.
- [SDK client](https://github.com/payOSHQ/payos-lib-java/blob/main/src/main/java/vn/payos/core/Client.java): BODY invokes `createSignatureFromObj`.
- [SDK crypto](https://github.com/payOSHQ/payos-lib-java/blob/main/src/main/java/vn/payos/crypto/CryptoProviderImpl.java): root sorting and sorted transaction-object serialization.
- [SDK model](https://github.com/payOSHQ/payos-lib-java/blob/main/src/main/java/vn/payos/model/v2/paymentRequests/PaymentLink.java) and [statuses](https://github.com/payOSHQ/payos-lib-java/blob/main/src/main/java/vn/payos/model/v2/paymentRequests/PaymentLinkStatus.java).

The API example shows `transactions: {}`, whereas the SDK explicitly declares
`List<Transaction>`. This adapter follows the SDK array contract; an object-shaped
response is retained as unknown, not silently treated as an empty transaction list.
These are current `main` source checks, not a claim to have executed SDK artifact
2.0.1. No SDK dependency or Spring Boot version was changed.

## Historical gates before checkout wiring

1. Persist a reconciliation observation bound to farm/order/channel/dispatch token;
   verify current owner access for externally requested reconciliation.
2. Commit/read intent, perform GET outside a transaction, then re-lock and compare
   persisted identity before applying the observation. Handle concurrent/late
   results without losing payment evidence or downgrading newer state.
3. Preserve uncertain/not-found, partial payment and paid-but-not-applied states;
   never derive a new create attempt merely from local expiry or provider errors.
4. Resolve lost-create-response checkout recovery explicitly: GET does not promise
   the QR/checkout URL fields returned by POST. Do not invent missing signed fields.
5. Wire a public owner API only after recovery tests and a sanitized response DTO;
   this gate is now closed by the checkout/reconciliation controller and tests.
   Use a dedicated merchant channel or coordinated order-code range before live use.
6. Verified settlement, entitlement snapshots and application are implemented in
   `phase2c2b3-payment-settlement.md`. No electronic invoice issuance is included.
