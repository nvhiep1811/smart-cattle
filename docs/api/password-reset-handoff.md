# Password reset: owner (web) and worker (field app)

Added 2026-11-23. No migrations.

## The gaps this closes

- **Web login:** "Quên mật khẩu?" did nothing (`preventDefault`). Reset emails link to `{PASSWORD_RESET_URL}#token=…` (default `/reset-password`), but no such page existed.
- **Field app:** "Quên mật khẩu?" told the worker to ask for a new activation code. Activation codes are refused for activated accounts: issuing one returns 409, and redeeming one requires a not-yet-enabled account. Workers had no way back in, and workers who sign in by phone have no email to fall back on.

## Owner (web)

- `/forgot-password` calls `POST /auth/forgot-password`. The answer is the same whether or not an email was sent. The limit is 3 requests per 15 minutes.
- `/reset-password#token=…` calls `POST /auth/reset-password`. It reads the token once and removes it from the address bar. A spent or expired link shows "Liên kết không còn dùng được" with a link to request a new one.

## Worker (owner-issued code)

### Issuing a code

`POST /farms/{farmId}/workers/{membershipId}/password-reset-code`. FARM_OWNER only. Limited to 5 requests per 15 minutes. It returns `{ code: "XXXX-XXXX-XXXX", expiresAt }`.

- **The code itself:** 12 characters from the activation-code alphabet (about 60 bits), valid for 24 hours. It is stored as a normal reset token in `PasswordResetRedisService`, single use and bound to the account's current password. A new code deletes the previous one; the key `auth:worker_reset_code:{userId}` points to the newest code.
- **Refused with 409 when:**
  - the worker is not activated yet (issue an activation code instead);
  - the worker has left;
  - the account is shared, meaning it has a platform role or any other ACTIVE membership. Another farm relies on that identity, so this owner must not be able to take it over. That worker resets by email.
- **Module boundary:** the farm module reaches auth only through `auth.api.AuthWorkerPasswordResets`, implemented by `WorkerPasswordResetCodes`.

### Redeeming a code

The worker uses the existing `POST /auth/reset-password` with the code as `resetToken`.

- `AuthService.resetPassword` accepts lower case, dashes and spaces in a 12-character code. Emailed tokens never reduce to 12 characters, so they are untouched.
- A successful reset ends every session, as before.
- `/auth/reset-password` is now limited to 10 attempts per 15 minutes per client (429). Before this change it had no limit.

### Field app

"Quên mật khẩu?" opens `/reset-password` (`ResetPasswordScreen`).

- **Default:** the worker enters the owner's code, a new password and the confirmation, then signs in again.
- **"Không có mã? Nhận liên kết qua email":** calls `/auth/forgot-password`. This works for workers who activated through an emailed invitation; the link opens the web page above.

### Web staff page

"Mã đặt lại mật khẩu" appears for ACTIVE workers in two places: the "…" menu on the profile page and the panel on the staff list. It opens `ResetCodeDialog`, which issues and shows the code (with a copy button).

## Tests

- `WorkerPasswordResetCodeIntegrationTest` covers:
  - an issued code works;
  - only the newest code works;
  - a code can be used once;
  - the code is accepted in lower case and with spaces;
  - the old password stops working and the new one works;
  - the old refresh token is revoked;
  - every issue is audited;
  - the code is refused for a pending account, a shared account, the worker themselves, or another farm's owner.
- `FarmDiagnosisRemainingSqlExtractionFarmTest` builds `FarmWorkerService` by hand, so it now passes a mock for the new port.
- Run on 2026-11-23 against the test Postgres with `REDIS_PORT=6380`: `*Worker*Test`, `*Auth*Test`, `*Password*Test` and `*Invitation*Test` passed 321 tests, with 0 failures and 10 skipped.
