# 2C.2b.2b — Durable payment dispatch (internal)

> Historical checkpoint: the implementation has since added the explicitly
> enabled PayOS checkout/reconciliation boundary and the separate settlement
> worker. The statements below describe the dispatch slice at the time it was
> isolated; current payment-evidence behavior is documented in
> `phase2c2b3-payment-settlement.md`.

## Current boundary

This step connects the existing create-link transport boundary to a durable local dispatch intent. `PaymentDispatchCoordinator` is deliberately not a Spring bean or public endpoint. No merchant credentials are loaded and no real payOS call is enabled. GET reconciliation and recovery workers/configuration remain 2C.2b.2c; settlement and subscription application remain 2C.2b.3.

## Behavior

1. Owner authorization is checked on every begin/replay. The service locks the farm, checks the local order and commits its provider order code, channel identifier, dispatch token, time and full immutable request.
2. The coordinator requires no ambient transaction. Only the caller obtaining a fresh intent invokes the provider, after the intent transaction returns. Concurrent/repeated calls return stored state without sending again.
3. Successful create results are bound to persisted order code and amount and stored as PENDING in a separate transaction. This means a link exists, not that money was received.
4. Provider exceptions retain RECONCILIATION_REQUIRED. Process termination or result-persistence failure can leave CREATING. Neither state is permission to retry create. A late failure cannot overwrite PENDING.
5. Internal completion validates dispatch token/channel and uses persisted request values. It deliberately persists the provider result even if owner access changes during HTTP. These methods must never be exposed as client-supplied ticket endpoints.

V23 expands the unresolved-order unique guard to PREPARED, CREATING, PENDING and RECONCILIATION_REQUIRED and adds nullable provider fields without rewriting existing orders. V24 widens the original status column to accommodate RECONCILIATION_REQUIRED. Only never-dispatched PREPARED rows are locally expired; remote states continue blocking replacement orders.

Provider codes use a non-cycling PostgreSQL sequence within the JavaScript safe-integer range. Gaps after rollback are expected. Before live configuration, reserve a dedicated merchant channel/environment or establish a collision-free starting range with any existing merchant orders; this sequence alone cannot coordinate unrelated systems sharing the same channel. Channel identifiers are server configuration, not credentials or caller input. Changing channels does not permit redispatch of an existing order.

Callback URLs are supplied by trusted server configuration and frozen in the request. Description is SMARTCATT (within the conservative 9-character transport limit). Price/VND and expiry come from the local immutable offer/order, not a client-supplied amount. Current owner-only API order reads expose remote status but not the internal dispatch token or provider credentials.

## Not yet enabled

- Provider GET reconciliation, recovery scheduling and operator resolution of ambiguous outcomes.
- Public checkout route, lifecycle-managed provider bean and disabled-by-default merchant configuration.
- Receipt of money, verified webhook, cancellation, refunds, invoice issuance and subscription application.
- UI must not label CREATING/PENDING/RECONCILIATION_REQUIRED as paid. The order DTO's expiresAt is the local preparation expiry and does not automatically terminate remote states.

Tests use an isolated PostgreSQL schema and an in-process provider double. HTTP signing/response verification remain covered separately by HttpPayOsClientTest. Detailed test results and limitations are in the phase plan checkpoint.
