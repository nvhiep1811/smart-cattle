# UC25 — platform account administration

Contract: [OpenAPI](openapi-platform-accounts-v1.yaml). All three endpoints require
SUPER_ADMIN; no farm header is needed.

- `GET /admin/users?query=&enabled=&page=0&size=20`: case-insensitive literal
  substring search in username/email/displayName. `enabled` is an optional boolean.
  Pagination max size 50, stable ordering by createdAt descending then ID.
- `GET /admin/users/{id}`: metadata and version; no membership/domain data,
  password, credential material or token version.
- `PATCH /admin/users/{id}/status`: `enabled`, `expectedVersion`, `reason` only.
  The reason is required, max 500 characters, without control characters.

Status changes lock actor and target in ID order, check live administrator status,
then update atomically with refresh-session revocation and `USER_STATUS` audit.
Self-disable, no-op and stale version return 409; reload rather than blindly
retrying. Missing user returns 404. A disabled account cannot use old access tokens;
reactivating the account still requires a new login. Ordinary logout behavior is
unchanged. This API cannot assign roles, edit another user's profile or manage
farm membership; those are distinct UC03/self-profile responsibilities.

Migration V56 adds an audit table only, without changing existing users or sessions.
The shared `/admin/audit-logs?source=USER_STATUS` exposes event metadata, not reason
contents or credential data.

## FE acceptance still needed

- Search, enabled filter, stable pagination and empty/loading/error states.
- Show status-change confirmation with a required reason.
- Submit the latest version from GET; on 409, reload and show the current state.
- Test disabled-account behavior across open browser/mobile screens.
- Hide self-disable and role-changing controls; backend remains authoritative.

Backend test evidence is maintained in the completion plan. FE checks are not
claimed complete by passing backend HTTP/database/concurrency tests.
