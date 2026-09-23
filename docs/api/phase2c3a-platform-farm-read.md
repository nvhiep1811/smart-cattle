# Phase 2C.3a — Platform farm metadata read (UC40)

## Scope

Read-only platform administration. Both controller and service require `SUPER_ADMIN`.
Existing JWT authentication checks the current database role, so a token issued before
admin-role revocation does not retain platform access. Farm membership alone grants no access.

This slice reuses `farms`; it adds no migration and no farm-status mutation.
It does not grant access to cattle, health, feeding, finance, membership details or internal chat.

## API contract

Base path includes the application's `/api/v1` context path.

| Method | Path | Result in `ApiResponse.data` |
|---|---|---|
| GET | `/api/v1/admin/farms` | `PageResponse<PlatformFarmView>` |
| GET | `/api/v1/admin/farms/{id}` | `PlatformFarmView` |

`PlatformFarmView` contains only `id`, `name`, `address`, `status`, `createdAt`, `version`.
`address` may be null; `createdAt` is a UTC instant. No JPA entity is exposed.

List query parameters:

- `query`: optional name substring, at most 150 characters before trimming. Leading/trailing
  whitespace is trimmed. Search is case-insensitive; `%` and `_` are literal characters.
  Omitted/blank query means no name filter.
- `status`: optional, exactly `ACTIVE`, `SUSPENDED` or `CLOSED`; omitted/empty means all statuses.
- `page`: zero-based integer, default `0`, minimum `0`.
- `size`: integer from `1` to `50`, default `20`.

Order: `created_at DESC, id ASC`. Offset arithmetic uses `long`; out-of-range pages return
an empty `items` list. Page metadata: `page`, `size`, `totalElements`, `totalPages`.
Count and rows are read in one repeatable-read transaction. Separate page requests are
not a persistent snapshot and may reflect intervening changes.

Errors: anonymous `401`; authenticated non-admin `403`; malformed UUID, invalid filters or
pagination `400 / INVALID_INPUT`; missing farm `404 / FARM_NOT_FOUND`.

## Verification and handoff

`PlatformFarmReadIntegrationTest` covers admin access to suspended metadata, explicit field
whitelist, role rejection, direct service authorization, revoked-role tokens, filtering,
pagination defaults/bounds/large offset, and missing IDs. Run alongside
`FoundationIntegrationTest` and `ServicePlanAdminIntegrationTest` using the existing local
disposable PostgreSQL/Redis test environment, not application data.

Verified on 2026-09-14: Maven exited `0`; 7 platform-farm tests, 13 foundation tests and
5 service-plan administration tests passed (25 total, no failures/errors/skips).
Runtime: Spring Boot 4.1.1, Java 23.0.2, existing local PostgreSQL 16.14 and Redis test
containers. This evidence covers the current working tree, not an isolated historical commit
or the entire Phase 2 regression suite.

Review this slice as one logical change: the `domain/platform/farm` package, its integration
test, this contract and roadmap checkpoint. Do not automatically include other staged work.

## Remaining work

UC40 status transitions and their audit trail are a separate slice. Completing this read
slice or the payment checkpoint does not complete Phase 2: remaining roadmap groups include
support/chat, platform administration/audit, offline sync and Web/Mobile integration.
