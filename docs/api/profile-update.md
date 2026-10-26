# UC24 — personal profile

`PATCH /api/v1/auth/me`, bearer authentication, no farm header.

```json
{"displayName":"Nguyễn Văn An"}
```

Returns the same `UserEnvelope` as GET `/auth/me`, with code
`USER_PROFILE_UPDATED`. Leading/trailing whitespace is removed; blank, null,
non-string, control-character or names over 150 UTF-16 code units after trimming
are rejected with `400 INVALID_INPUT`. Extra fields are rejected.

The endpoint always targets the authenticated account. FARM_OWNER, FIELD_WORKER
and SUPER_ADMIN have the same self-service permission. Disabled/unauthenticated
accounts receive 401. The DB row is locked and reloaded before checking status and
saving, preventing a stale principal from overwriting security/account state.

Only displayName is editable personal data in the current model. Username and
recovery email remain identity fields; this endpoint cannot change them. Password,
Passkey and administrative status changes remain separate protected workflows.
No token rotation, role change, membership change or password reset is performed.

## FE acceptance (pending integration)

- Load GET `/auth/me`, edit name, PATCH, render the returned canonical name.
- Refresh/relogin: the saved name remains visible.
- Render Unicode names as text, not HTML; show translated success/error messages.
- Validate empty/oversized values and surface server validation without claiming
  success on 400/401/409.
- Do not send the entire UserDto back: submit only displayName.

Backend verification is recorded in the completion plan; UI checks above remain
pending until FE integration, even when backend tests pass.
