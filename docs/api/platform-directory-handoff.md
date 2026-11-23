# Platform directory and overview: handoff

Added 2026-11-23 for the Super Admin console. The dashboard ran on sample fixtures (`api/admin/fixtures/dashboard.ts`, now deleted), and the "Người dùng" tab had no page. Everything here is read-only and additive: there are no new migrations and no changes to existing fields or behaviour. Every endpoint is SUPER_ADMIN only.

## Endpoints

| Endpoint | Contract | Code |
| --- | --- | --- |
| `GET /admin/users/{id}/farms` | `openapi-platform-accounts-v1.yaml` (`AccountFarm`) | `domain/platform/account` (`PlatformUserFarmView`, `PlatformAccountRepository.farmsOf`) |
| `GET /admin/users`, `GET /admin/users/{id}` add `ownedFarms`, `workerFarms` | `Account` | `PlatformAccountRepository.COLUMNS` (scalar subqueries; the lock query is `FOR UPDATE OF users`) |
| `GET /admin/farms`, `GET /admin/farms/{id}` add `ownerId`, `ownerName`, `ownerEmail`, `memberCount`, `planName`, `planPaid` | `PlatformFarm` | `PlatformFarmRepository` (lateral joins) |
| `GET /admin/stats/overview?from&to` | `PlatformOverview` | `domain/platform/stats/PlatformOverview*` |
| `GET /admin/payments?page&size` | `PlatformOrder` | `domain/platform/payment/PlatformOrder*` |

## Definitions

- **Owner:** the farm's earliest ACTIVE `FARM_OWNER` membership. **Members:** ACTIVE memberships of any role.
- **Plan:** the farm's latest ACTIVE `farm_subscriptions` row. It counts as paid when `service_plans.price > 0`.
- **Paying farms:** distinct farms with an ACTIVE, unexpired subscription on a paid plan. **Free farms:** all farms minus paying farms.
- **MRR:** the sum of `price / billing_period_months` over those subscriptions, rounded.
- **Revenue:** the gross VND of APPLIED `subscription_payment_settlements`, grouped by Vietnam calendar month (`Asia/Ho_Chi_Minh`) of `applied_at`. This is the same source as `/admin/stats/regions`. It is not net accounting revenue and does not include farm sales.
- **Pending orders:** orders whose status is `CREATING` or `PENDING` and whose settlement has not been applied. **Reconciliation orders:** orders in `RECONCILIATION_REQUIRED`.
- **Order `state`:** `APPLIED` once the settlement has been applied or credit covered the order; otherwise the stored status.
- **Overview window:** `[from, to)` in ISO dates, at most 366 days. Leaving both out means the six months up to the end of the current month.

## Tests

`PlatformDirectoryIntegrationTest` (schema `platform_directory_verify`) covers the new reads. `PlatformFarmReadIntegrationTest` now expects 15 farm fields instead of 9, still with no operational data.

On 2026-11-23, 17 classes and 70 tests in `Platform*`, `Payment*Operator*` and `Subscription*Admin*` passed against the test Postgres.

The rate-limited routes (regional export, worker entitlement) need the SmartCattle Redis. Run them with `REDIS_PORT=6380`: `.env`'s 6379 belongs to another project on this machine, and pointing at it returns 503 `SERVICE_UNAVAILABLE`.

## Frontend

- `api/admin/users.ts`, `api/admin/stats.ts`, and the farm status calls in `api/admin/farms.ts`.
- Hooks are in `hooks/queries/admin/useAccounts.ts` and `useDashboard.ts`.
- The page is `modules/platform/users` (routes `/users/:accountId?` and `/users/farms/:farmId?`).
- The dashboard is `modules/platform/dashboard/pages/DashboardPage.tsx`.
- The "Sắp mở rộng" (expansion) countries were sample-only. They have been removed until a real source exists.
- `GET /admin/payments` has no screen yet.
