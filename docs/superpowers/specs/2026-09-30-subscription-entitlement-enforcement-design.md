# Subscription entitlement enforcement — design for review

Status: written design and research-backed recommendations approved by the user on 2026-09-30, including preservation of already-paid coverage. Commercial policy values, reviewed legacy coverage and operational activation remain prerequisites before enforcement is enabled. No entitlement code or restriction was activated by the preceding cleanup patch.

## Why change

Source currently stores `features` as free-form display text and `limits` as arbitrary nonnegative-number metadata; only catalog/admin/order snapshots consume them. `SubscriptionEntitlementService` applies purchased terms, not feature authorization. Existing tenant/RBAC, rate limits and AI ingestion safeguards still work, but they do not enforce a purchased package's capabilities or capacity.

Do not parse marketing text or infer policy from package name/price. Preserve those response fields for FE compatibility while adding a typed, versioned policy as the authoritative source.

## Approved first scope

- Capabilities: `AI_AGENT`, `AI_VISION` for new AI execution. Reading existing conversations/diagnosis history remains subject to ordinary farm/role access, not a destructive subscription lock.
- Capacity: `activeCattle`, `workerSeats`. Cattle in ACTIVE status count; SOLD/EXITED records remain readable and do not occupy an active-cattle seat. An active worker or valid pending invitation occupies one worker seat; acceptance must not double-count its reservation.
- Keep core care, feeding, vaccination, health recording and access to already-owned data usable. A smaller/expired package does not delete data or deactivate accounts automatically; reject only capacity-increasing operations while usage is over the new cap.
- Tenant/RBAC and global AI-enabled/configured checks always run independently. A package never grants another tenant's data or overrides worker permissions.

## Policy contract

Proposed shape: `policy = {schemaVersion: 1, capabilities: [...], limits: {activeCattle: integer-or-null, workerSeats: integer-or-null}}`.

Allowed capability identifiers and quota keys come from a backend registry. Unknown keys/versions are invalid. Zero forbids new capacity; null means explicitly unlimited. Missing/unconfigured policy is **not** silently interpreted as unlimited or inferred from the old metadata. Distinguish it from an explicit policy in admin and FE responses.

Admin can configure policy separately from marketing text and default-plan pricing constraints, using optimistic version checks and audit logging. FE receives effective capabilities/usage/limits from a tenant-scoped entitlement endpoint; hiding a control is UX only, never the enforcement boundary.

## Runtime and purchase stability

- A shared server-owned resolver derives current policy from farm subscription, current time and immutable entitlement snapshot, not a plan ID from a request.
- Snapshot validated policy/version into prepared purchase offers and the applied/scheduled subscription term. Later catalog edits do not revoke or enlarge rights during a purchased term.
- Scheduled paid changes take effect at their recorded date; a paid term's expiry/cancellation resolves to the explicit default policy even if the background scheduler is late.
- Capacity checks and increments share a transaction and farm-level serialization or equivalent atomic reservation. Cover HTTP, bulk creation, sync replay, invitation acceptance/reactivation and agent tools; do not rely only on controller checks.
- AI capability checks happen before external work. Existing AI byte/pixel/concurrency/rate controls stay active; per-month AI usage billing is not silently added to this first scope.
- Define stable `FEATURE_NOT_INCLUDED`/`SUBSCRIPTION_LIMIT_EXCEEDED` errors and an explicit unavailable-policy error. Preserve existing ApiResponse envelopes and Vietnamese/English FE formatting.

## Migration and activation decisions still needed

1. Explicit capability/capacity policies for the default plan and every paid offer; no arbitrary hardcoded prices or quota numbers.
2. Backfill current purchased terms without retroactively reducing promised rights. Old metadata cannot reconstruct a trustworthy entitlement snapshot. Proposed migration distinguishes legacy terms until a reviewed policy is assigned; a blanket unlimited or blanket deny backfill is not assumed.
3. Enable enforcement only once default/current/offered policies and legacy handling are validated. Do not make stale/unconfigured offers purchasable with ambiguous rights.

## Verification gate

Required tests: free/paid/legacy/default resolution; paid-term policy freeze on catalog edits; expiry/cancellation and delayed scheduling; direct AI calls and agent-tool bypass; two concurrent cattle/intake/worker creates at the last slot; pending invitation/resend/accept/expiry accounting; sync retry idempotency; smaller-package overage preserves reads and care operations; tenant BOLA; invalid admin policy; FE entitlement/error contract; full Core regression. Production quota values require operator/product confirmation, not a passing unit test.

## Platform research and recommendations — 2026-09-30

This section records official documentation reviewed to inform the outstanding decisions. Recommendations below are SmartCattle design choices, not claims that all platforms behave identically. No provider integration, quota value, migration or enforcement is enabled by this research.

### Relevant external evidence

- **Livestock capacity:** [Farmbrite active animal accounting](https://help.farmbrite.com/help/how-are-active-animals-counted-for-my-farmbrite-subscription-plan) counts designated active statuses and excludes historical statuses such as Sold and Off Farm. [CattleMax animal status](https://help.cattlemax.com/article/519-animal-status) also excludes Sold, Dead and Reference from its subscription animal count while retaining records. This supports an active-inventory cap rather than charging capacity for every historical row. SmartCattle keeps its own ACTIVE/SOLD/EXITED vocabulary; do not import another product's statuses or quota values.
- **Machine-readable capabilities:** [Stripe Entitlements](https://docs.stripe.com/billing/entitlements?dashboard-or-api=api) defines unique feature lookup keys, product-feature associations and active customer entitlements. Its documentation says product-feature changes for existing subscriptions create active entitlements at the next billing period. This supports explicit capability identifiers and effective-date handling; it does not supply SmartCattle's numeric quotas or require adopting Stripe.
- **Existing subscriber protection:** [Chargebee item entitlement grandfathering](https://www.chargebee.com/docs/billing/2.0/entitlements/item-entitlements-grandfathering) explicitly offers applying a new entitlement version to new subscriptions only, preserving existing subscriptions, or applying changes to both. Preservation is a deliberate policy, not an automatic consequence of editing catalog metadata. SmartCattle's immutable purchased-term snapshot is its own implementation of this principle.
- **Change timing differs:** [GitHub plan changes](https://docs.github.com/en/billing/concepts/impact-of-plan-changes) apply downgrades/cancellation at cycle end, but upgrades immediately with proration. [CattleMax plan changes](https://help.cattlemax.com/article/362-changing-your-plan) also prorate immediate upgrades and handle downgrade credit by extending renewal dates. Neither is identical to SmartCattle's approved no-proration, end-of-term paid-plan changes; retain the existing rules unless separately reconsidered.
- **Invitation seats are a policy choice:** [GitHub license accounting](https://docs.github.com/en/enterprise-cloud@latest/billing/reference/github-license-users) counts some pending invitations, with exceptions depending on account/billing type; usage-based Enterprise billing does not count pending invitations. SmartCattle should reserve a worker seat for a valid pending invitation to avoid promising a seat that cannot be activated, without presenting this as a universal SaaS rule.
- **AI capability is not a cost budget:** [GitHub Copilot budget requests](https://docs.github.com/en/copilot/how-tos/administer-copilot/manage-budget-requests) describes blocking credit-consuming features after a member exhausts their budget. This demonstrates a separate consumption-control layer. SmartCattle's boolean AI capabilities plus technical rate/concurrency limits do not alone guarantee a monthly spending ceiling.

### Alternatives for legacy paid terms

| Criterion | Preserve until already-paid coverage ends — recommended | Apply new policy immediately | Preserve old behavior indefinitely |
| --- | --- | --- | --- |
| Purchased-right continuity | Keeps current paid coverage stable | Can unexpectedly remove capabilities/capacity mid-term | Stable, but never converges |
| New policy adoption | At the next newly purchased term, after disclosure | Immediate, including old purchases | Legacy customers may never adopt |
| Operational consequence | Requires explicit legacy mode and effective dates | Simplest switch, highest customer disruption | Long-lived exceptions and uncontrolled legacy cost exposure |

The user approved the recommended preservation approach on 2026-09-30. Do not fabricate a historical quota from descriptive metadata. A narrowly scoped, audited legacy-compatibility marker can preserve pre-enforcement behavior only for already-paid coverage; this is not a missing-policy default and does not bypass RBAC or technical abuse controls. Inventory current terms, prepaid extensions, scheduled paid changes and unresolved paid settlements before activation so already-purchased future rights are not silently reduced. Do not assume the current displayed expiry is the complete purchased-coverage boundary.

### Additional design consequences to carry into the plan

- Enforce worker capacity on unique worker membership/reservation pairs; exclude the owner from `workerSeats`. Resend/accept must not consume a second seat, and expiration/revocation releases a reservation. Acceptance with an existing reservation is capacity-neutral even after a downgrade; reactivation without a reservation is capacity-increasing.
- A smaller package blocks capacity increases, not editing existing records, care work, reducing usage, or accessing/exporting existing data under ordinary authorization. ACTIVE restoration, import, sync replay and agent-created cattle must use the same quota boundary as direct creation.
- Snapshot the purchased policy separately for each newly purchased term, including same-plan renewals. If contiguous renewal periods currently share one subscription row, the resolver must still preserve the earlier policy until its boundary; merely replacing that row's snapshot would change rights retroactively. Previously paid scheduled rights also need their own reviewed legacy treatment.
- Keep operational AI resource safeguards independent of commercial policy. Before marketing AI as unlimited or claiming cost protection, measure provider token/request cost and local Vision workload. A per-farm usage/spend budget would require a separate approved metering contract (units, window, retries/refunds, reservation and reconciliation); it is not silently included in the current capability-only scope.
- Roll out in stages: configure and validate explicit policies; review legacy coverage; run non-blocking usage comparisons; enable enforcement; expose usage and machine-readable errors to FE. Missing policy prevents selling a new ambiguous offer, rather than becoming implicit unlimited access.
- Choose actual limits from intended customer segments, current farm sizes and resource/cost measurements. Competitor limits are useful context, not justification for copying their numbers. Prices, quotas, AI budgets and the free-plan transition remain product/operator decisions.
