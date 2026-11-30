# Phiên đăng nhập web bằng cookie HttpOnly (Bước 3) — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Chuyển phiên đăng nhập trình duyệt (`app.*`, `admin.*`) sang cookie `HttpOnly; Secure; SameSite=Strict` host-only kèm chống CSRF 3 lớp và giữ nguyên 100% tương thích ngược cho mobile/client Bearer, có thể bật/tắt không cần build lại qua `authTransport`.

**Architecture:** Backend thêm migration `V232__refresh_token_persistent.sql` để giữ trạng thái `remember=false` qua các lần xoay vòng refresh token; công bố `AuthCookieTransport` trong `domain.auth.api` (đúng ranh giới ArchUnit cho cả `AuthController`, `AccountRegistrationController` và `FarmEmailVerificationController`); cập nhật `JwtAuthenticationFilter` đọc cookie khi không có `Authorization: Bearer` và thêm `WebCookieCsrfFilter` chỉ chạy trong chuỗi REST stateless (`WebSecurityConfig`). Web tách `getApiBaseUrl()` buộc same-origin `/api/v1` cho `portal` khi `authTransport === 'cookie'` (trong khi `marketing` giữ `apiBaseUrl`), thay token lưu cục bộ bằng gợi ý không bí mật `sc_session_hint`, và chống race refresh đa tab bằng `navigator.locks`.

**Tech Stack:** Spring Boot 4.1.1 (Java 21+), PostgreSQL + Flyway, Spring Security, JUnit 5 + MockMvc + ArchUnit; React 19 + TypeScript 5.9 + TanStack Query + Vite 8 + Node 24 (`node --test`) + Playwright.

**Spec:** `docs/superpowers/specs/2026-11-26-web-cookie-session-design.md`

## Global Constraints

- **Quy trình bắt buộc (Superpowers + SmartCattle Engineering):**
  - Trước khi sửa bất kỳ hàm/lớp có sẵn nào: chạy GitNexus `impact` (MCP `impact({target, direction: "upstream"})` hoặc CLI `npx -y gitnexus@1.6.12 impact "<Symbol>" --direction upstream --repo .`). Báo cảnh báo nếu `HIGH`/`CRITICAL`; nếu `UNKNOWN` phải xác nhận chéo bằng `grep`.
  - **TDD bắt buộc (`test-driven-development`):** viết test trước → chạy thấy **ĐỎ đúng lý do** → viết code tối thiểu → chạy thấy **XANH** (kèm test cũ vẫn xanh) → refactor nếu cần. Không viết production code trước test.
  - **Không commit / push / PR** khi người dùng chưa yêu cầu. Mỗi task kết thúc ở bước **Chờ duyệt diff** thay vì `git commit`. Trước khi commit (nếu được bảo), chạy `detect_changes({scope: "all"})`.
- **Ranh giới phạm vi:**
  - **Được sửa:** `services/core-service/**`, `docs/api/openapi-core-v1.yaml`, `apps/web-admin/**`, `infrastructure/nginx/**`, `infrastructure/docker/docker-compose.prod.yml`, `infrastructure/docker/docker-compose.dev.yml`, `infrastructure/docker/.env.prod.example`.
  - **KHÔNG sửa:** `.env` (file bí mật local), migration cũ `V1..V231`, `apps/mobile-field/**` (chỉ chạy test regression).
  - **Không dùng** `git stash`, `git reset`, `git checkout -- <file>` (nhánh `feature/landing-scroll-effects` có nhiều thay đổi thật chưa commit).
  - **Không thêm thư viện** mới vào `pom.xml` hay `package.json`.
  - **Không in bí mật/token/mật khẩu** ra log hay báo cáo.
  - **Không tạo tài khoản/dữ liệu thử trên DB dev** cho tới khi người dùng đồng ý ở Task 11.
- **Lệnh kiểm tra chuẩn của repo:**
  - Backend (trên PG test / DB test cấu hình sẵn):
    `cd services/core-service && ./mvnw -o -q test -Dtest='<TestClass>' -Dsurefire.failIfNoSpecifiedTests=false`
    (Lưu ý: khởi động container `smartcattle-test-pg` hoặc cung cấp env DB test `SPRING_DATASOURCE_URL` + `POSTGRES_PASSWORD` qua môi trường chạy test, `APP_AI_ENABLED=false`, không sửa `.env`).
  - Web (Node 24.22.1: `source ~/.nvm/nvm.sh && nvm use 24.22.1`):
    - Unit test helper: `cd apps/web-admin && node --test "src/**/__tests__/*.test.ts"`
    - Typecheck & lint & i18n: `cd apps/web-admin && pnpm exec tsc -b --noEmit && pnpm exec eslint <files> && pnpm run i18n:check`
  - Gateway Nginx & Compose:
    `python3 infrastructure/nginx/tests/test_gateway_scripts.py && python3 infrastructure/nginx/tests/compose_contract_test.py && python3 infrastructure/nginx/tests/gateway_smoke.py`
  - Mobile regression: `cd apps/mobile-field && pnpm test && pnpm run typecheck`

## File Structure

| Hành động | Đường dẫn | Trách nhiệm |
|---|---|---|
| Create | `services/core-service/src/main/resources/db/migration/V232__refresh_token_persistent.sql` | Thêm cột `persistent BOOLEAN NOT NULL DEFAULT TRUE` trên `refresh_tokens` |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/entity/RefreshToken.java` | Map trường `persistent` (mặc định `true`) |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/JwtService.java` | Thêm `@Getter` cho `jwtExpirationMs` |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/api/VerifiedAccountSessions.java` | Thêm overload mặc định `issue(UUID verifiedUserId, boolean persistent)` |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/AuthService.java` | Hỗ trợ `persistent` khi tạo & xoay vòng refresh token (`RefreshedSession`) |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/service/FarmEmailVerificationService.java` | Thêm overload `confirm(String token, boolean persistent)` |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/AccountRegistrationService.java` | Thêm overload `confirm(String rawToken, boolean persistent)` |
| Create | `services/core-service/src/main/java/com/smartcattle/core_service/config/properties/AuthCookieProperties.java` | `@ConfigurationProperties(prefix = "app.auth.cookie")` cho `secure`, `accessName`, `refreshName` |
| Modify | `services/core-service/src/main/resources/application.yaml` | Khai báo cấu hình `app.auth.cookie.*` (mặc định `secure=true`, `__Secure-sc_at`, `__Secure-sc_rt`) |
| Modify | `services/core-service/src/test/resources/application.properties` | Đặt `app.auth.cookie.secure=false`, `access-name=sc_at`, `refresh-name=sc_rt` cho môi trường test |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/config/ProductionTransportValidator.java` | Bắt buộc `secure=true` và tiền tố `__Secure-` ở `@Profile("prod")` |
| Create | `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/api/AuthCookieTransport.java` | Interface công khai xử lý header/cookie auth (ArchUnit-safe cho cả `farm` và `auth`) |
| Create | `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/WebAuthCookieTransport.java` | Cài đặt `AuthCookieTransport`: ghi 2 cookie `HttpOnly; SameSite=Strict`, thu hồi cookie A khi cấp B, xoá cookie |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/config/JwtAuthenticationFilter.java` | Đọc `Authorization: Bearer` trước, chỉ fallback cookie access khi không có Bearer, gắn `AUTH_SOURCE` |
| Create | `services/core-service/src/main/java/com/smartcattle/core_service/config/WebCookieCsrfFilter.java` | Chống CSRF 3 lớp cho request cookie / `X-Auth-Transport: cookie` / `/auth/refresh` & `/auth/logout` mang `sc_rt` |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/config/WebSecurityConfig.java` | Đăng ký `WebCookieCsrfFilter` sau `JwtAuthenticationFilter` và tắt servlet auto-registration cho 2 filter này |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/controller/AuthController.java` | Nối `AuthCookieTransport` cho `login`, `verifyLogin`, `refreshToken`, `logout`, `logoutAll`, `changePassword` |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/controller/FarmEmailVerificationController.java` | Nối `AuthCookieTransport` cho `/auth/email/verification/confirm` |
| Modify | `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/controller/AccountRegistrationController.java` | Nối `AuthCookieTransport` cho `/auth/registrations/verify` |
| Test | `services/core-service/src/test/java/com/smartcattle/core_service/config/ProductionTransportValidatorTest.java` | Test chặn `secure=false` và tên cookie sai tiền tố ở prod |
| Test | `services/core-service/src/test/java/com/smartcattle/core_service/config/JwtAuthenticationFilterTest.java` | Test ưu tiên Bearer > Cookie, Bearer sai không fallback Cookie, `AUTH_SOURCE` |
| Test (Create) | `services/core-service/src/test/java/com/smartcattle/core_service/config/WebCookieCsrfFilterTest.java` | Unit test đầy đủ ma trận CSRF (Origin allowlist/same-origin/null, Sec-Fetch-Site, `/auth/refresh` & `/auth/logout`, Bearer exempt) |
| Test (Create) | `services/core-service/src/test/java/com/smartcattle/core_service/integration/auth/WebCookieSessionIntegrationTest.java` | Integration test đầy đủ (MockMvc + schema riêng) cho login, remember=false qua refresh, đổi phiên A→B, CSRF, logout/logout-all/change-password, cách ly `/approvals/**` |
| Modify | `docs/api/openapi-core-v1.yaml` | Tài liệu hoá `X-Auth-Transport`, `X-Auth-Remember`, `AuthResponse` nullable token/refreshToken, body tuỳ chọn cho `/auth/refresh` |
| Modify | `apps/web-admin/src/config/runtime.ts`, `apps/web-admin/public/runtime-config.js` | Thêm `authTransport?: 'bearer' \| 'cookie'`, `AUTH_TRANSPORT`, `isCookieTransport()` |
| Create | `apps/web-admin/src/config/cookieTransport.ts` | Helper thuần (không dùng `window`): `resolveApiBaseUrl`, `buildAuthTransportHeaders`, `wasRecentlyRefreshed` |
| Create | `apps/web-admin/src/config/apiBase.ts` | `getApiBaseUrl()` nối `resolveApiBaseUrl` với `getAppSurface()` và `isCookieTransport()` |
| Test (Create) | `apps/web-admin/src/config/__tests__/cookieTransport.test.ts` | Unit test `node --test` (Node 24, không cần DOM) cho `cookieTransport.ts` |
| Modify | `apps/web-admin/src/types/api.ts` | Cho phép `token: string \| null`, `refreshToken: string \| null` trên `AuthResponse` |
| Modify | `apps/web-admin/src/api/apiClient.ts` | Thêm `SESSION_HINT_KEY`, `hasSessionMarker()`, `credentials: 'same-origin'`, `X-Auth-Transport: cookie`, khoá `navigator.locks` chống race refresh đa tab |
| Modify | `apps/web-admin/src/api/http.ts` | Dùng `getApiBaseUrl()`, hỗ trợ `cookieSession` + `remember` trên `anonymous` requests |
| Modify | `apps/web-admin/src/api/authApi.ts`, `apps/web-admin/src/api/passkeyApi.ts` | Gắn `cookieSession: true` + `remember`; `logoutSession()` luôn gửi POST ở chế độ cookie |
| Modify | `apps/web-admin/src/contexts/AuthContext.tsx`, `apps/web-admin/src/contexts/PlatformSessionContext.tsx` | Dùng `hasSessionMarker()`, đổi thứ tự dọn phiên A→B cho chế độ cookie, đồng bộ đa tab qua `SESSION_HINT_KEY` |
| Modify | `infrastructure/nginx/docker-entrypoint.d/14-render-gateway-roles.sh` | Đổi `GATEWAY_APP_DOMAIN`, `GATEWAY_ADMIN_DOMAIN` sang vai trò `portal`; giữ `web` cho `GATEWAY_WEB_DOMAIN` và `api` cho `GATEWAY_API_DOMAIN` |
| Modify | `infrastructure/nginx/nginx.prod.conf` | Thêm luật `portal:/(api/v1/\|health$\|ready$) 0;` và `portal:/api(/\|$) 1;` trong `$role_reject` |
| Modify | `infrastructure/nginx/docker-entrypoint.d/17-render-runtime-config.sh` | Ghi thêm `tenantPortalUrl`, `websiteUrl`, `authTransport` (validate `bearer\|cookie`); không thoát sớm khi `GATEWAY_PUBLIC_API_URL` rỗng |
| Modify | `infrastructure/docker/docker-compose.prod.yml`, `docker-compose.dev.yml`, `.env.prod.example` | Truyền `AUTH_COOKIE_*` cho `core-service` và `GATEWAY_AUTH_TRANSPORT` (mặc định `bearer`), `GATEWAY_TENANT_PORTAL_URL`, `GATEWAY_WEBSITE_URL` cho `gateway` |
| Test (Create/Modify) | `infrastructure/nginx/tests/test_gateway_scripts.py`, `gateway_smoke.py`, `fixtures/core.conf`, `compose_contract_test.py` | Test script sinh roles & runtime-config, test role `portal` vs `web` vs `api` + chuyển tiếp `Set-Cookie` qua Nginx thật, test hợp đồng Compose |

---

### Task 1: Cấu hình `AuthCookieProperties` và ràng buộc `ProductionTransportValidator`

**Files:**
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/config/properties/AuthCookieProperties.java`
- Modify: `services/core-service/src/main/resources/application.yaml` (dưới khối `app:`)
- Modify: `services/core-service/src/test/resources/application.properties`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/config/ProductionTransportValidator.java:16-69`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/config/ProductionTransportValidatorTest.java:12-104`

**Interfaces:**
- Produces: `AuthCookieProperties(boolean secure, String accessName, String refreshName)` (`@ConfigurationProperties(prefix = "app.auth.cookie")`).
- Produces: `ProductionTransportValidator` từ chối khởi động trên profile `prod` nếu `!secure`, tên cookie rỗng/trùng nhau, hoặc không bắt đầu bằng `"__Secure-"`.

- [ ] **Step 0: Impact**

Chạy GitNexus MCP `impact({target: "ProductionTransportValidator", direction: "upstream"})` (và `grep` nếu `UNKNOWN`).

- [ ] **Step 1: Write the failing test**

Bổ sung vào `ProductionTransportValidatorTest.java` (và cập nhật helper `validator(...)` truyền `validAuthCookies()`):

```java
@Test
void rejectsInsecureOrUnprefixedAuthCookiesInProduction() {
    var insecure = new AuthCookieProperties(false, "sc_at", "sc_rt");
    assertThatThrownBy(() -> validator(insecure).afterPropertiesSet())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("app.auth.cookie.secure");

    var unprefixed = new AuthCookieProperties(true, "sc_at", "__Secure-sc_rt");
    assertThatThrownBy(() -> validator(unprefixed).afterPropertiesSet())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("__Secure-");

    var duplicate = new AuthCookieProperties(true, "__Secure-sc", "__Secure-sc");
    assertThatThrownBy(() -> validator(duplicate).afterPropertiesSet())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("distinct");
}

private ProductionTransportValidator validator(AuthCookieProperties cookies) {
    return new ProductionTransportValidator(
            appProperties("https://app.example.test/reset-password"),
            webAuthnProperties("https://app.example.test"),
            validEmail(), cookies, "smtp.example.test", "sender", "password", true, true);
}

private AuthCookieProperties validAuthCookies() {
    return new AuthCookieProperties(true, "__Secure-sc_at", "__Secure-sc_rt");
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest=ProductionTransportValidatorTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL compile (`cannot find symbol: class AuthCookieProperties`).

- [ ] **Step 3: Write minimal implementation**

1. Tạo `AuthCookieProperties.java`:

```java
package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.auth.cookie")
public record AuthCookieProperties(
        boolean secure,
        String accessName,
        String refreshName
) {
    public AuthCookieProperties {
        if (accessName == null || accessName.isBlank()) {
            accessName = secure ? "__Secure-sc_at" : "sc_at";
        }
        if (refreshName == null || refreshName.isBlank()) {
            refreshName = secure ? "__Secure-sc_rt" : "sc_rt";
        }
    }
}
```

2. Thêm vào `application.yaml` (dưới `app:`):

```yaml
  auth:
    cookie:
      secure: ${AUTH_COOKIE_SECURE:true}
      access-name: ${AUTH_COOKIE_ACCESS_NAME:__Secure-sc_at}
      refresh-name: ${AUTH_COOKIE_REFRESH_NAME:__Secure-sc_rt}
```

3. Thêm vào `services/core-service/src/test/resources/application.properties`:

```properties
app.auth.cookie.secure=false
app.auth.cookie.access-name=sc_at
app.auth.cookie.refresh-name=sc_rt
```

4. Cập nhật `ProductionTransportValidator.java`: inject `AuthCookieProperties authCookieProperties` và thêm kiểm tra trong `afterPropertiesSet()`:

```java
if (authCookieProperties == null || !authCookieProperties.secure()) {
    throw new IllegalStateException("app.auth.cookie.secure must be true in production");
}
String accessName = authCookieProperties.accessName();
String refreshName = authCookieProperties.refreshName();
if (accessName == null || !accessName.startsWith("__Secure-")
        || refreshName == null || !refreshName.startsWith("__Secure-")) {
    throw new IllegalStateException("app.auth.cookie names must use the __Secure- prefix in production");
}
if (accessName.equals(refreshName)) {
    throw new IllegalStateException("app.auth.cookie access-name and refresh-name must be distinct in production");
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest=ProductionTransportValidatorTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS (tất cả test trong `ProductionTransportValidatorTest` xanh).

- [ ] **Step 5: Chờ duyệt diff (không tự commit)**

---

### Task 2: Migration `V232` + lưu `persistent` trên `RefreshToken` và giữ qua rotation

**Files:**
- Create: `services/core-service/src/main/resources/db/migration/V232__refresh_token_persistent.sql`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/entity/RefreshToken.java:40-50`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/JwtService.java:20-29`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/api/VerifiedAccountSessions.java:1-9`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/AuthService.java:53-188`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/service/FarmEmailVerificationService.java:105-135`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/AccountRegistrationService.java:60-78`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/integration/auth/RefreshRotationIntegrationTest.java`

**Interfaces:**
- Consumes: `RefreshTokenRepository`, `JwtService.getJwtExpirationMs()`.
- Produces:
  - `AuthService.RefreshedSession(AuthResponse response, boolean persistent)`
  - `AuthService.passwordLogin(PasswordLoginRequest, HttpServletRequest, boolean persistent)`
  - `AuthService.createAuthResponse(User, boolean persistent)`
  - `AuthService.refreshSession(String rawRefreshToken)` → `RefreshedSession`
  - `VerifiedAccountSessions.issue(UUID verifiedUserId, boolean persistent)`
  - `FarmEmailVerificationService.confirm(String token, boolean persistent)`
  - `AccountRegistrationService.confirm(String rawToken, boolean persistent)`

- [ ] **Step 0: Impact**

Chạy GitNexus MCP `impact` cho `AuthService`, `RefreshToken`, `VerifiedAccountSessions`, `FarmEmailVerificationService`, `AccountRegistrationService`, `JwtService`. Báo nếu có `HIGH`/`CRITICAL`.

- [ ] **Step 1: Write the failing test**

Thêm test vào `RefreshRotationIntegrationTest.java`:

```java
@Test void rotatedRefreshTokenPreservesNonPersistentFlag() {
    String name = "persist_" + UUID.randomUUID().toString().replace("-", "");
    var first = registerVerified(new OnboardingRequest(name, name + "@example.test",
            "StrongPass!123", name, "Persist farm", null));
    UUID userId = first.getUser().getId();
    UUID farmId = first.getUser().getMemberships().getFirst().farmId();
    try {
        var sessionOnly = auth.createAuthResponse(users.findById(userId).orElseThrow(), false);
        Boolean storedBefore = jdbc.queryForObject(
                "select persistent from refresh_tokens where token=?", Boolean.class, sessionOnly.getRefreshToken());
        assertThat(storedBefore).isFalse();

        var rotated = auth.refreshSession(sessionOnly.getRefreshToken());
        assertThat(rotated.persistent()).isFalse();
        Boolean storedAfter = jdbc.queryForObject(
                "select persistent from refresh_tokens where token=?", Boolean.class, rotated.response().getRefreshToken());
        assertThat(storedAfter).isFalse();
    } finally {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("delete from refresh_tokens where user_id=?", userId);
            jdbc.update("delete from farm_subscriptions where farm_id=?", farmId);
            jdbc.update("delete from farm_memberships where farm_id=?", farmId);
            jdbc.update("delete from farms where id=?", farmId);
            jdbc.update("delete from users where id=?", userId);
            jdbc.update("delete from email_outbox where idempotency_key like ?", "farm-verify:" + name + ":%");
        });
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest=RefreshRotationIntegrationTest#rotatedRefreshTokenPreservesNonPersistentFlag -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL compile (`cannot find symbol: method createAuthResponse(User,boolean)` / `refreshSession(String)`).

- [ ] **Step 3: Write minimal implementation**

1. Kiểm tra lại số `V` cao nhất trước khi tạo: tạo `services/core-service/src/main/resources/db/migration/V232__refresh_token_persistent.sql`:

```sql
-- Preserves whether a browser session opted into "remember me" across refresh token rotations.
ALTER TABLE refresh_tokens
    ADD COLUMN persistent BOOLEAN NOT NULL DEFAULT TRUE;
```

2. `RefreshToken.java`: thêm trường:

```java
@Builder.Default
@Column(nullable = false)
private boolean persistent = true;
```

3. `JwtService.java`: thêm `@Getter` trên `jwtExpirationMs`.

4. `VerifiedAccountSessions.java`:

```java
public interface VerifiedAccountSessions {
    AuthResponse issue(UUID verifiedUserId);

    default AuthResponse issue(UUID verifiedUserId, boolean persistent) {
        return issue(verifiedUserId);
    }
}
```

5. `AuthService.java`:
- Thêm `public record RefreshedSession(AuthResponse response, boolean persistent) {}`.
- Overload `passwordLogin(PasswordLoginRequest request, HttpServletRequest httpRequest, boolean persistent)` → `createAuthResponse(verifyPassword(request), persistent)` (giữ nguyên 2 hàm cũ delegate `true`).
- Overload `createAuthResponse(User user, boolean persistent)` (hàm cũ delegate `true`) truyền `persistent` vào `createRefreshToken(currentUser, UUID.randomUUID(), generation, persistent)`.
- Override `issue(UUID verifiedUserId, boolean persistent)` (hàm `issue(UUID)` delegate `issue(verifiedUserId, true)`).
- Chuyển thân `refreshToken(RefreshTokenRequest)` sang `public RefreshedSession refreshSession(String rawRefreshToken)` sao chép `boolean persistent = refreshToken.isPersistent()` vào bản ghi `RefreshToken` mới và trả `new RefreshedSession(response, persistent)`; hàm `refreshToken(RefreshTokenRequest request)` cũ giữ nguyên chữ ký, gọi `return refreshSession(request.getRefreshToken()).response();`.

6. `FarmEmailVerificationService.java` và `AccountRegistrationService.java`: thêm overload `confirm(String token, boolean persistent)` gọi `sessions.issue(user.getId(), persistent)`; hàm 1 tham số delegate `confirm(token, true)`.

- [ ] **Step 4: Run test to verify it passes**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest='RefreshRotationIntegrationTest,MigrationUpgradeIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS cả `RefreshRotationIntegrationTest` (gồm test mới) và `MigrationUpgradeIntegrationTest`.

- [ ] **Step 5: Chờ duyệt diff (không tự commit)**

---

### Task 3: `JwtAuthenticationFilter` đọc access cookie và gắn `AUTH_SOURCE`

**Files:**
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/config/JwtAuthenticationFilter.java:25-81`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/config/JwtAuthenticationFilterTest.java`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/config/JwtAuthenticationSingleParseTest.java`

**Interfaces:**
- Consumes: `AuthCookieProperties`, `JwtService`, `UserRepository`.
- Produces:
  - `JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE`
  - `JwtAuthenticationFilter.AUTH_SOURCE_BEARER = "BEARER"`
  - `JwtAuthenticationFilter.AUTH_SOURCE_COOKIE = "COOKIE"`
  - Thứ tự ưu tiên: `Authorization: Bearer ` thắng tuyệt đối (không fallback cookie kể cả khi Bearer lỗi); chỉ đọc cookie `accessName` khi không có Bearer header.

- [ ] **Step 0: Impact**

Chạy GitNexus MCP `impact({target: "JwtAuthenticationFilter", direction: "upstream"})`.

- [ ] **Step 1: Write the failing test**

Thêm các test case vào `JwtAuthenticationFilterTest.java`:

```java
@Test
void authenticatesFromAccessCookieWhenBearerHeaderIsAbsent() throws Exception {
    UUID userId = UUID.randomUUID();
    User user = User.builder().id(userId).enabled(true).tokenVersion(3).build();
    JwtService jwt = mock(JwtService.class);
    UserRepository users = mock(UserRepository.class);
    Claims claims = mock(Claims.class);
    when(jwt.getClaimsFromToken("cookie-jwt")).thenReturn(claims);
    when(claims.getSubject()).thenReturn(userId.toString());
    when(claims.get("ver", Number.class)).thenReturn(3L);
    when(users.findById(userId)).thenReturn(Optional.of(user));

    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth/me");
    request.setCookies(new jakarta.servlet.http.Cookie("sc_at", "cookie-jwt"));
    JwtAuthenticationFilter filter = new JwtAuthenticationFilter(
            jwt, users, new AuthCookieProperties(false, "sc_at", "sc_rt"));

    filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isSameAs(user);
        assertThat(req.getAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE))
                .isEqualTo(JwtAuthenticationFilter.AUTH_SOURCE_COOKIE);
    });
}

@Test
void bearerHeaderWinsOverCookieAndInvalidBearerDoesNotFallbackToCookie() throws Exception {
    UUID bearerId = UUID.randomUUID();
    UUID cookieId = UUID.randomUUID();
    User bearerUser = User.builder().id(bearerId).enabled(true).tokenVersion(1).build();
    User cookieUser = User.builder().id(cookieId).enabled(true).tokenVersion(1).build();
    JwtService jwt = mock(JwtService.class);
    UserRepository users = mock(UserRepository.class);
    Claims bearerClaims = mock(Claims.class);
    Claims cookieClaims = mock(Claims.class);
    when(jwt.getClaimsFromToken("bearer-jwt")).thenReturn(bearerClaims);
    when(bearerClaims.getSubject()).thenReturn(bearerId.toString());
    when(bearerClaims.get("ver", Number.class)).thenReturn(1L);
    when(jwt.getClaimsFromToken("cookie-jwt")).thenReturn(cookieClaims);
    when(cookieClaims.getSubject()).thenReturn(cookieId.toString());
    when(cookieClaims.get("ver", Number.class)).thenReturn(1L);
    when(jwt.getClaimsFromToken("bad-bearer")).thenThrow(new io.jsonwebtoken.MalformedJwtException("bad"));
    when(users.findById(bearerId)).thenReturn(Optional.of(bearerUser));
    when(users.findById(cookieId)).thenReturn(Optional.of(cookieUser));

    var filter = new JwtAuthenticationFilter(jwt, users, new AuthCookieProperties(false, "sc_at", "sc_rt"));

    // 1. Valid Bearer + Cookie -> Bearer wins
    var both = new MockHttpServletRequest("GET", "/auth/me");
    both.addHeader("Authorization", "Bearer bearer-jwt");
    both.setCookies(new jakarta.servlet.http.Cookie("sc_at", "cookie-jwt"));
    filter.doFilter(both, new MockHttpServletResponse(), (req, res) -> {
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isSameAs(bearerUser);
        assertThat(req.getAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE))
                .isEqualTo(JwtAuthenticationFilter.AUTH_SOURCE_BEARER);
    });

    SecurityContextHolder.clearContext();

    // 2. Invalid Bearer + valid Cookie -> stays unauthenticated (never falls back to cookie)
    var badBearer = new MockHttpServletRequest("GET", "/auth/me");
    badBearer.addHeader("Authorization", "Bearer bad-bearer");
    badBearer.setCookies(new jakarta.servlet.http.Cookie("sc_at", "cookie-jwt"));
    filter.doFilter(badBearer, new MockHttpServletResponse(), (req, res) -> {
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    });
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest='JwtAuthenticationFilterTest,JwtAuthenticationSingleParseTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL compile (`AUTH_SOURCE_ATTRIBUTE` và constructor 3 tham số chưa có).

- [ ] **Step 3: Write minimal implementation**

Cập nhật `JwtAuthenticationFilter.java`:
- Thêm hằng `AUTH_SOURCE_ATTRIBUTE`, `AUTH_SOURCE_BEARER`, `AUTH_SOURCE_COOKIE`.
- Thêm `private final AuthCookieProperties cookieProperties;` với `@Autowired public JwtAuthenticationFilter(JwtService jwtService, UserRepository userRepository, AuthCookieProperties cookieProperties)` và constructor package-private 2 tham số `JwtAuthenticationFilter(JwtService, UserRepository)` gọi `this(jwtService, userRepository, new AuthCookieProperties(false, "sc_at", "sc_rt"))`.
- Trong `doFilterInternal`:
  - Nếu `authHeader != null && authHeader.startsWith("Bearer ")`: `jwt = authHeader.substring(7)`, `source = AUTH_SOURCE_BEARER`.
  - Ngược lại: tìm cookie có tên bằng `cookieProperties.accessName()`; nếu có và không blank thì `jwt = cookieValue`, `source = AUTH_SOURCE_COOKIE`.
  - Nếu `jwt == null`: `filterChain.doFilter(request, response); return;`.
  - Khi xác thực hợp lệ: gọi `request.setAttribute(AUTH_SOURCE_ATTRIBUTE, source)` trước `SecurityContextHolder.getContext().setAuthentication(authToken)`.

- [ ] **Step 4: Run test to verify it passes**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest='JwtAuthenticationFilterTest,JwtAuthenticationSingleParseTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 5: Chờ duyệt diff (không tự commit)**

---

### Task 4: `WebCookieCsrfFilter` và đấu dây trong `WebSecurityConfig`

**Files:**
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/config/WebCookieCsrfFilter.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/config/WebSecurityConfig.java:30-86`
- Test (Create): `services/core-service/src/test/java/com/smartcattle/core_service/config/WebCookieCsrfFilterTest.java`

**Interfaces:**
- Consumes: `JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE`, `AuthCookieProperties`, `app.cors.allowed-origins`, `ObjectMapper`.
- Produces: `WebCookieCsrfFilter` chặn `403` (`ErrorCode.FORBIDDEN`) cho mọi request không an toàn dùng cookie / `X-Auth-Transport: cookie` / `/auth/refresh` & `/auth/logout` có `sc_rt` khi thiếu `X-Auth-Transport: cookie` hoặc sai `Origin`/`Sec-Fetch-Site`.
- Produces: `FilterRegistrationBean` với `setEnabled(false)` cho `JwtAuthenticationFilter` và `WebCookieCsrfFilter` để cả hai chỉ chạy trong `WebSecurityConfig` (không lọt sang `/approvals/**` hay `/mcp/**`).

- [ ] **Step 0: Impact**

Chạy GitNexus MCP `impact({target: "WebSecurityConfig", direction: "upstream"})`.

- [ ] **Step 1: Write the failing test**

Tạo `WebCookieCsrfFilterTest.java`:

```java
package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.config.properties.AuthCookieProperties;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class WebCookieCsrfFilterTest {
    private final WebCookieCsrfFilter filter = new WebCookieCsrfFilter(
            new ObjectMapper(),
            new AuthCookieProperties(false, "sc_at", "sc_rt"),
            List.of("https://app.smartcattle.id.vn", "https://admin.smartcattle.id.vn"));

    @Test void safeMethodsAlwaysPassEvenWithCookieAuth() throws Exception {
        var req = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        req.setContextPath("/api/v1");
        req.setAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE, JwtAuthenticationFilter.AUTH_SOURCE_COOKIE);
        assertAllowed(req);
    }

    @Test void pureBearerUnsafeRequestBypassesCsrfChecks() throws Exception {
        var req = new MockHttpServletRequest("POST", "/api/v1/cattle");
        req.setContextPath("/api/v1");
        req.addHeader("Authorization", "Bearer mobile-jwt");
        req.setAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE, JwtAuthenticationFilter.AUTH_SOURCE_BEARER);
        assertAllowed(req);
    }

    @Test void cookieAuthenticatedPostRequiresTransportHeaderAndAllowedOrigin() throws Exception {
        var missingHeader = cookiePost("/api/v1/cattle");
        missingHeader.addHeader("Origin", "https://app.smartcattle.id.vn");
        assertForbidden(missingHeader);

        var evilOrigin = cookiePost("/api/v1/cattle");
        evilOrigin.addHeader("X-Auth-Transport", "cookie");
        evilOrigin.addHeader("Origin", "https://evil.example");
        assertForbidden(evilOrigin);

        var nullOrigin = cookiePost("/api/v1/cattle");
        nullOrigin.addHeader("X-Auth-Transport", "cookie");
        nullOrigin.addHeader("Origin", "null");
        assertForbidden(nullOrigin);

        var allowedOrigin = cookiePost("/api/v1/cattle");
        allowedOrigin.addHeader("X-Auth-Transport", "cookie");
        allowedOrigin.addHeader("Origin", "https://app.smartcattle.id.vn");
        assertAllowed(allowedOrigin);
    }

    @Test void sameOriginMatchesRequestHostForSingleHostStaging() throws Exception {
        var staging = cookiePost("/api/v1/cattle");
        staging.setScheme("https");
        staging.setServerName("staging.example.test");
        staging.setServerPort(443);
        staging.addHeader("X-Auth-Transport", "cookie");
        staging.addHeader("Origin", "https://staging.example.test");
        assertAllowed(staging);
    }

    @Test void absentOriginRequiresSecFetchSiteSameOrigin() throws Exception {
        var devProxySameOrigin = cookiePost("/api/v1/auth/login");
        devProxySameOrigin.addHeader("X-Auth-Transport", "cookie");
        devProxySameOrigin.addHeader("Sec-Fetch-Site", "same-origin");
        assertAllowed(devProxySameOrigin);

        var crossSite = cookiePost("/api/v1/auth/login");
        crossSite.addHeader("X-Auth-Transport", "cookie");
        crossSite.addHeader("Sec-Fetch-Site", "cross-site");
        assertForbidden(crossSite);

        var missingBoth = cookiePost("/api/v1/auth/login");
        missingBoth.addHeader("X-Auth-Transport", "cookie");
        assertForbidden(missingBoth);
    }

    @Test void refreshAndLogoutWithRefreshCookieCannotBypassCsrfByOmittingTransportHeader() throws Exception {
        for (String uri : List.of("/api/v1/auth/refresh", "/api/v1/auth/logout")) {
            var forged = new MockHttpServletRequest("POST", uri);
            forged.setContextPath("/api/v1");
            forged.setCookies(new Cookie("sc_rt", "victim-rt"));
            forged.addHeader("Origin", "https://evil.example");
            assertForbidden(forged);
        }
    }

    private MockHttpServletRequest cookiePost(String uri) {
        var req = new MockHttpServletRequest("POST", uri);
        req.setContextPath("/api/v1");
        req.setAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE, JwtAuthenticationFilter.AUTH_SOURCE_COOKIE);
        return req;
    }

    private void assertAllowed(MockHttpServletRequest req) throws Exception {
        var res = new MockHttpServletResponse();
        var reached = new AtomicBoolean(false);
        filter.doFilter(req, res, (r, s) -> reached.set(true));
        assertThat(reached).isTrue();
        assertThat(res.getStatus()).isEqualTo(200);
    }

    private void assertForbidden(MockHttpServletRequest req) throws Exception {
        var res = new MockHttpServletResponse();
        var reached = new AtomicBoolean(false);
        filter.doFilter(req, res, (r, s) -> reached.set(true));
        assertThat(reached).isFalse();
        assertThat(res.getStatus()).isEqualTo(403);
        assertThat(res.getContentAsString()).contains("FORBIDDEN");
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest=WebCookieCsrfFilterTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL compile (`cannot find symbol: class WebCookieCsrfFilter`).

- [ ] **Step 3: Write minimal implementation**

1. Tạo `WebCookieCsrfFilter.java` cài đặt đúng luật ở mục 4.5 spec:
   - Bỏ qua `GET`, `HEAD`, `OPTIONS`, `TRACE`.
   - Xác định `requiresCheck`: `AUTH_SOURCE_COOKIE` || `X-Auth-Transport == "cookie"` || (path là `/auth/refresh` hoặc `/auth/logout` && có cookie `refreshName` && không có header `Authorization: Bearer `).
   - Kiểm `X-Auth-Transport: cookie` + kiểm `Origin` (khớp `allowedOrigins` chuẩn hoá hoặc `requestOrigin(request)`, từ chối `"null"`) hoặc `Origin` vắng mặt thì `Sec-Fetch-Site` == `"same-origin"`.
   - Sai → ghi `403` JSON `ApiResponse.error(ErrorCode.FORBIDDEN)`.

2. Cập nhật `WebSecurityConfig.java`:
   - Tạo bean `webCookieCsrfFilter(AuthCookieProperties cookieProperties)` truyền danh sách `allowedOrigins` đã parse.
   - Gắn `.addFilterAfter(webCookieCsrfFilter, JwtAuthenticationFilter.class)` trong `securityFilterChain`.
   - Đăng ký 2 `FilterRegistrationBean` với `setEnabled(false)` cho `jwtAuthenticationFilter` và `webCookieCsrfFilter`.

- [ ] **Step 4: Run test to verify it passes**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest='WebCookieCsrfFilterTest,HumanApprovalSessionSecurityTest,ActuatorProbeSecurityTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS.

- [ ] **Step 5: Chờ duyệt diff (không tự commit)**

---

### Task 5: `AuthCookieTransport` + nối vào `AuthController`, `FarmEmailVerificationController`, `AccountRegistrationController`

**Files:**
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/api/AuthCookieTransport.java`
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/WebAuthCookieTransport.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/controller/AuthController.java:37-95,182-193`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/farm/controller/FarmEmailVerificationController.java:18-35`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/controller/AccountRegistrationController.java:19-40`
- Test (Create): `services/core-service/src/test/java/com/smartcattle/core_service/integration/auth/WebCookieSessionIntegrationTest.java`

**Interfaces:**
- Consumes: `AuthCookieProperties`, `JwtService`, `AuthService`, `WebCookieCsrfFilter`, `JwtAuthenticationFilter`.
- Produces: `AuthCookieTransport` trong `domain.auth.api` (dùng được ở cả `domain.auth.controller` lẫn `domain.farm.controller` mà không vi phạm `IdentityOwnershipBoundaryTest`).

- [ ] **Step 0: Impact**

Chạy GitNexus MCP `impact` cho `AuthController`, `FarmEmailVerificationController`, `AccountRegistrationController`.

- [ ] **Step 1: Write the failing test**

Tạo `WebCookieSessionIntegrationTest.java` (`@SpringBootTest` + `@AutoConfigureMockMvc`, schema riêng `web_cookie_session_verify`, mỗi test dọn DB ở `finally` theo mẫu `RefreshRotationIntegrationTest` và dùng `remoteAddr` riêng để không dính rate limit):

Kiểm tra trọn bộ các ca bắt buộc:
1. `loginWithCookieTransportSetsHttpOnlyCookiesAndOmitsBodyTokens` (kiểm tra `Set-Cookie` của `sc_at` Path `/api/v1`, `sc_rt` Path `/api/v1/auth`, `HttpOnly`, `SameSite=Strict`, không `Domain`, có `Max-Age`; body `token=null, refreshToken=null, tokenType="Cookie", user!=null`; login không có header vẫn trả Bearer + token trong body).
2. `cookieAuthMeWorksAndBearerOverridesCookie` (`GET /auth/me` với cookie `sc_at` → 200; gửi kèm Bearer của user khác → trả user của Bearer).
3. `nonRememberSessionOmitsMaxAgeAcrossLoginAndRefresh` (login với `X-Auth-Remember: false` → 2 cookie không có `Max-Age`; gọi `POST /auth/refresh` không thân kèm cookie `sc_rt` → xoay vòng thành công, 2 cookie mới vẫn **không** có `Max-Age`, RT cũ bị từ chối 401).
4. `csrfRejectsForgedCookiePostAndCookieRefreshWithoutHeader` (`POST /auth/logout-all` hay endpoint POST có auth cookie thiếu `X-Auth-Transport` hoặc `Origin: https://evil.example` → 403; `POST /auth/refresh` có `sc_rt` thiếu `X-Auth-Transport` → 403; `GET /auth/me` chỉ cần cookie → 200).
5. `switchingAccountViaLoginOrEmailConfirmRevokesPriorCookieFamilyAtomically` (đang giữ cookie A, gọi `POST /auth/login` hoặc `/auth/email/verification/confirm` của B với `X-Auth-Transport: cookie` và cookie A đính kèm → B nhận cookie mới, RT của A bị đánh dấu `revoked=true` trong DB; nếu B sai mật khẩu → RT của A vẫn `revoked=false`).
6. `logoutLogoutAllAndChangePasswordRevokeAndClearCookies` (kiểm tra `Max-Age=0` trên cả 2 cookie, RT bị thu hồi, và `sc_at` cũ sau `change-password` bị 401 do `ver` tăng).
7. `authCookieCannotAuthenticateHumanApprovalOrMcpPath` (chứng minh cookie `sc_at` không cấp quyền trên chuỗi ngoài REST).

- [ ] **Step 2: Run test to verify it fails**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest=WebCookieSessionIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL (login vẫn trả token trong body và không có `Set-Cookie`).

- [ ] **Step 3: Write minimal implementation**

1. Tạo `AuthCookieTransport.java` trong `domain.auth.api` với các hàm:
   `isCookieTransport`, `isRememberRequested`, `hasAnyAuthCookie`, `readRefreshCookie`, `writeNewSession`, `writeRefreshedSession`, `clearSessionCookies`.
2. Tạo `WebAuthCookieTransport.java` trong `domain.auth.service`:
   - `writeNewSession`: nếu `!isCookieTransport(request)` trả nguyên `session`. Nếu có: tìm `readRefreshCookie(request)` khác `session.getRefreshToken()` → best-effort `authService.logout(oldRt)` (bắt `RuntimeException` log warn không làm vỡ phiên B); ghi 2 `ResponseCookie` với `contextPath` (fallback `"/api/v1"` nếu `request.getContextPath()` rỗng trong MockMvc không đặt contextPath, hoặc dùng `cookiePath(request)` = `contextPath.isEmpty() ? "/api/v1" : contextPath`); trả `AuthResponse` mới với `token=null, refreshToken=null, tokenType="Cookie", user=session.getUser()`.
   - `writeRefreshedSession`: giống `writeNewSession` nhưng **không** gọi `authService.logout(oldRt)` vì `refreshSession` vừa xoay vòng nó.
   - `clearSessionCookies`: ghi 2 `ResponseCookie` giá trị `""`, `maxAge(Duration.ZERO)`, khớp chính xác `path`, `httpOnly(true)`, `secure(props.secure())`, `sameSite("Strict")`.
3. Nối `AuthCookieTransport` vào:
   - `AuthController`: `login`, `verifyLogin`, `refreshToken` (`@RequestBody(required = false)`, phân nhánh body vs cookie, xoá cookie khi refresh cookie fail), `logout` (ưu tiên body rồi fallback `readRefreshCookie`, xoá cookie nếu cookie transport hoặc có auth cookie), `logoutAll` & `changePassword` (xoá cookie nếu cookie transport hoặc có auth cookie).
   - `FarmEmailVerificationController`: `confirm` nhận `HttpServletRequest`, `HttpServletResponse`, gọi `verification.confirm(request.token(), remember)` và bọc `cookieTransport.writeNewSession(...)`.
   - `AccountRegistrationController`: `verify` trả `ResponseEntity<ApiResponse<AuthResponse>>`, gọi `registrations.confirm(request.token(), remember)` và bọc `cookieTransport.writeNewSession(...)`.

- [ ] **Step 4: Run test to verify it passes**

Run: `cd services/core-service && ./mvnw -o -q test -Dtest='WebCookieSessionIntegrationTest,AccountRegistrationIntegrationTest,BackendArchitectureTest,IdentityOwnershipBoundaryTest,BackendSecurityRegressionIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`
Expected: PASS tất cả test tích hợp, bảo mật và kiến trúc ArchUnit.

- [ ] **Step 5: Chờ duyệt diff (không tự commit)**

---

### Task 6: Cập nhật hợp đồng OpenAPI (`docs/api/openapi-core-v1.yaml`) và sinh lại kiểu web

**Files:**
- Modify: `docs/api/openapi-core-v1.yaml:655-765,2512-2525`
- Modify (generated): `apps/web-admin/src/api/generated/core.ts` (chỉ qua `pnpm --filter web-admin gen:api`, không sửa tay)

**Interfaces:**
- Produces: `AuthResponse.token` và `AuthResponse.refreshToken` đánh dấu `nullable: true`; `/auth/refresh` ghi `requestBody.required: false`; mô tả header tuỳ chọn `X-Auth-Transport` và `X-Auth-Remember` trên các endpoint auth.

- [ ] **Step 1: Update OpenAPI contract**

Cập nhật `docs/api/openapi-core-v1.yaml` theo đúng hợp đồng đã test ở Task 5.

- [ ] **Step 2: Regenerate TypeScript types & check**

Run: `source ~/.nvm/nvm.sh && nvm use 24.22.1 && cd apps/web-admin && pnpm run gen:api && pnpm exec tsc -b --noEmit`
Expected: sinh kiểu sạch, kiểm tra diff không phát sinh thay đổi ngoài ý muốn, `tsc` 0 lỗi (hoặc nếu generated type đổi sang `string | null` thì đi liền với Task 7–8).

- [ ] **Step 3: Chờ duyệt diff (không tự commit)**

---

### Task 7: Web config — `authTransport`, `cookieTransport.ts` thuần và `apiBase.ts` (tách `marketing` vs `portal`)

**Files:**
- Modify: `apps/web-admin/src/config/runtime.ts:1-24`
- Modify: `apps/web-admin/public/runtime-config.js:1-14`
- Create: `apps/web-admin/src/config/cookieTransport.ts`
- Create: `apps/web-admin/src/config/apiBase.ts`
- Test (Create): `apps/web-admin/src/config/__tests__/cookieTransport.test.ts`

**Interfaces:**
- Consumes: `runtimeConfig`, `getAppSurface()` (`src/config/surface.ts`).
- Produces:
  - `RuntimeConfig.authTransport?: 'bearer' | 'cookie'`
  - `AUTH_TRANSPORT: 'bearer' | 'cookie'` & `isCookieTransport(): boolean` (`src/config/runtime.ts`)
  - `resolveApiBaseUrl({ surface, cookieTransport, configuredApiBaseUrl }): string` (`src/config/cookieTransport.ts`)
  - `buildAuthTransportHeaders(cookieTransport: boolean, remember?: boolean): Record<string, string>` (`src/config/cookieTransport.ts`)
  - `wasRecentlyRefreshed(lastRefreshAt: number | null, now: number, windowMs?: number): boolean` (`src/config/cookieTransport.ts`)
  - `getApiBaseUrl(): string` (`src/config/apiBase.ts`)

- [ ] **Step 0: Impact**

Chạy GitNexus MCP `impact` cho `runtimeConfig`, `API_BASE_URL` (xác nhận thêm bằng `grep`).

- [ ] **Step 1: Write the failing test**

Tạo `apps/web-admin/src/config/__tests__/cookieTransport.test.ts` (chỉ import từ `../cookieTransport.ts` thuần — không đụng `window`, chạy thẳng trên Node 24 bằng `node --test`, không thêm dependency):

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildAuthTransportHeaders,
  resolveApiBaseUrl,
  wasRecentlyRefreshed,
} from '../cookieTransport.ts';

test('cookie mode forces same-origin /api/v1 on portal and combined surfaces even when apiBaseUrl is set', () => {
  for (const surface of ['tenant', 'platform', 'combined'] as const) {
    assert.equal(
      resolveApiBaseUrl({
        surface,
        cookieTransport: true,
        configuredApiBaseUrl: 'https://api.smartcattle.id.vn/api/v1',
      }),
      '/api/v1',
    );
  }
});

test('marketing surface keeps configured apiBaseUrl in cookie mode so /service-plans works', () => {
  assert.equal(
    resolveApiBaseUrl({
      surface: 'marketing',
      cookieTransport: true,
      configuredApiBaseUrl: 'https://api.smartcattle.id.vn/api/v1',
    }),
    'https://api.smartcattle.id.vn/api/v1',
  );
});

test('bearer mode keeps configured apiBaseUrl on every surface and falls back to /api/v1', () => {
  assert.equal(
    resolveApiBaseUrl({
      surface: 'tenant',
      cookieTransport: false,
      configuredApiBaseUrl: 'https://api.smartcattle.id.vn/api/v1',
    }),
    'https://api.smartcattle.id.vn/api/v1',
  );
  assert.equal(
    resolveApiBaseUrl({
      surface: 'tenant',
      cookieTransport: false,
      configuredApiBaseUrl: '',
    }),
    '/api/v1',
  );
});

test('builds cookie transport headers and remember=false header only in cookie mode', () => {
  assert.deepEqual(buildAuthTransportHeaders(true, true), { 'X-Auth-Transport': 'cookie' });
  assert.deepEqual(buildAuthTransportHeaders(true, false), {
    'X-Auth-Transport': 'cookie',
    'X-Auth-Remember': 'false',
  });
  assert.deepEqual(buildAuthTransportHeaders(false, false), {});
});

test('skips duplicate cross-tab refresh when sibling tab refreshed within grace window', () => {
  assert.equal(wasRecentlyRefreshed(10_000, 12_000, 3_000), true);
  assert.equal(wasRecentlyRefreshed(10_000, 14_000, 3_000), false);
  assert.equal(wasRecentlyRefreshed(null, 14_000, 3_000), false);
});
```

- [ ] **Step 2: Run test to verify it fails**

Run: `source ~/.nvm/nvm.sh && nvm use 24.22.1 && cd apps/web-admin && node --test "src/config/__tests__/cookieTransport.test.ts"`
Expected: FAIL (`Cannot find module '../cookieTransport.ts'`).

- [ ] **Step 3: Write minimal implementation**

1. Tạo `apps/web-admin/src/config/cookieTransport.ts` (module thuần, không đọc `window` hay `import.meta.env`):

```ts
export type TransportSurface = 'platform' | 'tenant' | 'marketing' | 'combined';

export function resolveApiBaseUrl(input: {
  surface: TransportSurface;
  cookieTransport: boolean;
  configuredApiBaseUrl?: string;
}): string {
  if (input.cookieTransport && input.surface !== 'marketing') {
    return '/api/v1';
  }
  const configured = input.configuredApiBaseUrl?.trim();
  return configured || '/api/v1';
}

export function buildAuthTransportHeaders(
  cookieTransport: boolean,
  remember = true,
): Record<string, string> {
  if (!cookieTransport) return {};
  return remember
    ? { 'X-Auth-Transport': 'cookie' }
    : { 'X-Auth-Transport': 'cookie', 'X-Auth-Remember': 'false' };
}

export function wasRecentlyRefreshed(
  lastRefreshAt: number | null,
  now: number,
  windowMs = 3_000,
): boolean {
  return lastRefreshAt !== null && Number.isFinite(lastRefreshAt) && now - lastRefreshAt >= 0 && now - lastRefreshAt < windowMs;
}
```

2. Cập nhật `apps/web-admin/src/config/runtime.ts`:
   - Thêm `authTransport?: 'bearer' | 'cookie';` vào `RuntimeConfig`.
   - Thêm:
     ```ts
     export type AuthTransport = 'bearer' | 'cookie';
     const rawTransport = runtimeConfig.authTransport || import.meta.env.VITE_AUTH_TRANSPORT;
     export const AUTH_TRANSPORT: AuthTransport = rawTransport === 'cookie' ? 'cookie' : 'bearer';
     export const isCookieTransport = (): boolean => AUTH_TRANSPORT === 'cookie';
     ```
3. Cập nhật `apps/web-admin/public/runtime-config.js`: thêm `authTransport: 'bearer',` kèm comment giải thích.
4. Tạo `apps/web-admin/src/config/apiBase.ts`:
   ```ts
   import { API_BASE_URL, isCookieTransport } from './runtime';
   import { getAppSurface } from './surface';
   import { resolveApiBaseUrl } from './cookieTransport';

   export const getApiBaseUrl = (): string =>
     resolveApiBaseUrl({
       surface: getAppSurface(),
       cookieTransport: isCookieTransport(),
       configuredApiBaseUrl: API_BASE_URL,
     });
   ```

- [ ] **Step 4: Run test to verify it passes**

Run: `source ~/.nvm/nvm.sh && nvm use 24.22.1 && cd apps/web-admin && node --test "src/config/__tests__/cookieTransport.test.ts" && pnpm exec tsc -b --noEmit`
Expected: PASS (5/5 unit test xanh, 0 lỗi `tsc`).

- [ ] **Step 5: Chờ duyệt diff (không tự commit)**

---

### Task 8: Web API layer — `apiClient.ts`, `http.ts`, `authApi.ts`, `passkeyApi.ts`

**Files:**
- Modify: `apps/web-admin/src/types/api.ts:33-38`
- Modify: `apps/web-admin/src/api/apiClient.ts:1-165`
- Modify: `apps/web-admin/src/api/http.ts:30-96`
- Modify: `apps/web-admin/src/api/authApi.ts:1-65`
- Modify: `apps/web-admin/src/api/passkeyApi.ts:87-124`

**Interfaces:**
- Consumes: `isCookieTransport()` (`src/config/runtime.ts`), `getApiBaseUrl()` (`src/config/apiBase.ts`), `buildAuthTransportHeaders`, `wasRecentlyRefreshed` (`src/config/cookieTransport.ts`).
- Produces:
  - `SESSION_HINT_KEY = 'sc_session_hint'`
  - `hasSessionMarker(): boolean`
  - `getSessionHint(): string | null`
  - `setSessionHint(userId: string, remember?: boolean): void`
  - `clearAuthSession(): void` (xoá cả token lẫn `SESSION_HINT_KEY` ở cả `localStorage` và `sessionStorage`)
  - `RequestOptions.cookieSession?: boolean; RequestOptions.remember?: boolean`
  - `loginWithPassword(usernameOrEmail, password, remember = true)`
  - `loginWithPasskey(usernameOrEmail?, remember = true)`
  - `logoutSession()` (luôn gọi `POST /auth/logout` trong chế độ cookie)

- [ ] **Step 0: Impact**

Chạy GitNexus MCP `impact` cho `fetchWithAuth`, `apiRequest`, `setAuthSession`, `clearAuthSession`, `logoutSession`, `loginWithPassword`, `loginWithPasskey`.

- [ ] **Step 1: Write implementation in `types/api.ts`, `apiClient.ts`, `http.ts`, `authApi.ts`, `passkeyApi.ts`**

1. `apps/web-admin/src/types/api.ts`: đổi `token: string | null; refreshToken: string | null;`.
2. `apps/web-admin/src/api/apiClient.ts`:
   - Export `SESSION_HINT_KEY = 'sc_session_hint'`, `REFRESH_STAMP_KEY = 'sc_refresh_at'`.
   - Thêm `getSessionHint()`, `setSessionHint(userId, remember)`, `hasSessionMarker()` (cookie mode → `Boolean(getSessionHint())`; bearer mode → `Boolean(getStoredToken())`).
   - `clearAuthSession()` xoá thêm `SESSION_HINT_KEY` ở cả `localStorage` và `sessionStorage`.
   - `refreshAuthTokens()`:
     - Ở chế độ `cookie`: chạy qua `withCrossTabRefreshLock(...)` (`navigator.locks?.request('sc_auth_refresh', ...)`): trước khi gọi `fetch`, kiểm tra `wasRecentlyRefreshed(lastStamp, Date.now(), 3_000)` — nếu tab khác vừa xoay xong sau thời điểm request bị 401 thì trả về ngay để retry bằng cookie mới; ngược lại gửi `POST ${getApiBaseUrl()}/auth/refresh` với `credentials: 'same-origin'`, `...buildAuthTransportHeaders(true)` và không body; khi thành công ghi `sc_refresh_at = String(Date.now())` (bọc `try/catch` cho private mode).
     - Ở chế độ `bearer`: giữ y hệt hiện tại (gửi `{ refreshToken }`).
   - `fetchWithAuth`:
     - Dùng `getApiBaseUrl()`.
     - Chế độ `cookie`: gắn `credentials: 'same-origin'`, `...buildAuthTransportHeaders(true)`, không gắn `Authorization`; gặp `401` khi `hasSessionMarker()` thì chạy queue/refresh và retry không gắn `Authorization`.
     - Chế độ `bearer`: giữ nguyên.
3. `apps/web-admin/src/api/http.ts`:
   - Dùng `getApiBaseUrl()`.
   - Khi `options.anonymous` là `true`: nếu `isCookieTransport() && options.cookieSession` thì thêm `credentials: 'same-origin'` và `...buildAuthTransportHeaders(true, options.remember)`.
4. `apps/web-admin/src/api/authApi.ts`:
   - `loginWithPassword(u, p, remember = true)` → `{ anonymous: true, cookieSession: true, remember }`.
   - `confirmFarmEmail(token)` → `{ anonymous: true, cookieSession: true, remember: true }`.
   - `logoutSession()`: nếu `isCookieTransport()` gọi `apiRequest<null>('/auth/logout', { method: 'POST', anonymous: true, cookieSession: true })`; nếu Bearer giữ nguyên `if (!refreshToken) return;`.
5. `apps/web-admin/src/api/passkeyApi.ts`:
   - `loginWithPasskey(usernameOrEmail?: string, remember = true)` → truyền `{ anonymous: true, cookieSession: true, remember }` ở `/auth/passkey/login-verify`.

- [ ] **Step 2: Run unit test & typecheck**

Run: `source ~/.nvm/nvm.sh && nvm use 24.22.1 && cd apps/web-admin && node --test "src/config/__tests__/cookieTransport.test.ts" && pnpm exec tsc -b --noEmit`
Expected: unit tests xanh; mọi lỗi type ở `AuthContext`/`PlatformSessionContext` (nếu có do `token: string | null`) được xử lý ngay ở Task 9.

- [ ] **Step 3: Chờ duyệt diff (không tự commit)**

---

### Task 9: Web Contexts — `AuthContext.tsx` và `PlatformSessionContext.tsx` hỗ trợ cả 2 chế độ + đồng bộ đa tab

**Files:**
- Modify: `apps/web-admin/src/contexts/AuthContext.tsx:1-253`
- Modify: `apps/web-admin/src/contexts/PlatformSessionContext.tsx:1-81`

**Interfaces:**
- Consumes: `isCookieTransport()`, `hasSessionMarker()`, `getSessionHint()`, `setSessionHint()`, `SESSION_HINT_KEY`, `TOKEN_KEY`, `loginWithPassword(u, p, remember)`, `loginWithPasskey(u, remember)`.
- Produces:
  - `AuthProvider`: hoạt động thống nhất cả `bearer` và `cookie`; ở chế độ `cookie` không gọi `/auth/logout` sau khi phiên B đã nhận cookie mới (chỉ `endSession({ revoke: false, clearDrafts: true })`), lắng nghe `storage` trên `SESSION_HINT_KEY` (hoặc `TOKEN_KEY` khi bearer).
  - `PlatformSessionProvider`: hỗ trợ đầy đủ `cookie` mode trên `admin.*`, đồng bộ đăng xuất/đổi phiên qua `storage`.

- [ ] **Step 0: Impact**

Chạy GitNexus MCP `impact` cho `AuthProvider`, `PlatformSessionProvider`.

- [ ] **Step 1: Write the failing Playwright verification check (or dry-run assertion script)**

Viết kịch bản Playwright kiểm chứng chế độ cookie (`scratch/verify_step3_cookie.mjs` hoặc cập nhật suite nghiệm thu) kiểm tra:
- Đăng nhập trên `app.localhost:5174` với `VITE_AUTH_TRANSPORT=cookie` → `localStorage.getItem('sc_token') === null`, `localStorage.getItem('sc_refresh_token') === null`, `document.cookie` không chứa `sc_at`/`sc_rt`, `localStorage.getItem('sc_session_hint')` là UUID user, tải lại trang vẫn ở `/app`.
- Đăng nhập `admin.localhost:5174` với `demo.admin` → cookie tách biệt hoàn toàn với `app.localhost`.
- Đăng xuất ở Tab 1 → cookie bị xoá, Tab 2 tự về `/login`.

- [ ] **Step 2: Implement `AuthContext.tsx` and `PlatformSessionContext.tsx`**

1. `AuthContext.tsx`:
   - `ownerSession(auth, remember)`:
     ```ts
     if (isCookieTransport()) {
       setSessionHint(auth.user.id, remember);
     } else {
       setAuthSession(auth.token ?? '', auth.refreshToken ?? undefined, remember);
     }
     if (ownsAFarm(auth.user)) return auth.user;
     await logoutSession();
     clearAuthSession();
     throw new NotOwnerError();
     ```
   - Thay `getStoredToken()` bằng `hasSessionMarker()` trong `useState` `isLoading`, `endSession`, `useEffect` khôi phục phiên.
   - Đổi `activeTokenRef` thành `activeSubjectRef` (giữ `getSessionHint()` ở chế độ cookie, `jwtSubject(getStoredToken())` ở chế độ bearer).
   - Trong `login`, `loginPasskey`, `confirmEmail`:
     - Truyền `remember` vào `loginWithPassword(usernameOrEmail, password, remember)` và `loginWithPasskey(usernameOrEmail, remember)`.
     - Nếu `hasSessionMarker()`:
       - Chế độ cookie: chạy `await endSession({ revoke: false, clearDrafts: true })` (vì server đã thu hồi cookie A nguyên tử khi cấp cookie B).
       - Chế độ bearer: chạy `await endSession({ revoke: true, clearDrafts: true })` như cũ.
   - `storage` event listener:
     - `const syncKey = isCookieTransport() ? SESSION_HINT_KEY : TOKEN_KEY;`
     - `const toSubject = (val: string | null) => (isCookieTransport() ? val : jwtSubject(val));`
     - Cùng logic 80ms chống nhấp nháy clear-then-write khi đổi phiên, giữ nguyên thông báo `"Phiên đã chuyển sang tài khoản khác"`.
2. `PlatformSessionContext.tsx`:
   - Dùng `hasSessionMarker()` cho khởi tạo `status` và `useEffect`.
   - `signIn`: gọi `loginWithPassword(usernameOrEmail, password, remember)`; ở chế độ cookie gọi `setSessionHint(auth.user.id, remember)` thay `setAuthSession`; nếu không phải `SUPER_ADMIN` gọi `logoutSession()` + `clearAuthSession()`.
   - Thêm listener `storage` cho `syncKey` để tab admin thứ 2 tự đăng xuất khi tab 1 đăng xuất.

- [ ] **Step 3: Static verification**

Run:
```bash
source ~/.nvm/nvm.sh && nvm use 24.22.1 && cd apps/web-admin \
  && node --test "src/config/__tests__/cookieTransport.test.ts" \
  && pnpm exec tsc -b --noEmit \
  && pnpm exec eslint src/config/runtime.ts src/config/apiBase.ts src/types/api.ts src/api/apiClient.ts src/api/http.ts src/api/authApi.ts src/api/passkeyApi.ts src/contexts/AuthContext.tsx src/contexts/PlatformSessionContext.tsx \
  && pnpm run i18n:check
```
Expected: 0 errors, `i18n:check` PASS.

- [ ] **Step 4: Chờ duyệt diff (không tự commit)**

---

### Task 10: Gateway Nginx (`portal` role + `runtime-config.js`) & Docker Compose

**Files:**
- Modify: `infrastructure/nginx/docker-entrypoint.d/14-render-gateway-roles.sh:1-51`
- Modify: `infrastructure/nginx/nginx.prod.conf:54-74`
- Modify: `infrastructure/nginx/docker-entrypoint.d/17-render-runtime-config.sh:1-33`
- Modify: `infrastructure/docker/docker-compose.prod.yml:95-105,388-396`
- Modify: `infrastructure/docker/docker-compose.dev.yml:68-75`
- Modify: `infrastructure/docker/.env.prod.example:21-38,58-65`
- Test (Create): `infrastructure/nginx/tests/test_gateway_scripts.py`
- Test (Modify): `infrastructure/nginx/tests/gateway_smoke.py:383-448`, `infrastructure/nginx/tests/fixtures/core.conf`, `infrastructure/nginx/tests/compose_contract_test.py`

**Interfaces:**
- Consumes: `apps/web-admin/public/runtime-config.js` template (`apiBaseUrl`, `tenantPortalUrl`, `websiteUrl`, `authTransport`).
- Produces:
  - Role `portal` trong `nginx.prod.conf` mở `/api/v1/`, `/health`, `/ready` và chặn `404` các đường `/api` khác; giữ nguyên `web` (chặn sạch `/api`) và `api` (chặn sạch giao diện).
  - `17-render-runtime-config.sh` xuất đủ `apiBaseUrl`, `tenantPortalUrl`, `websiteUrl`, `authTransport` (mặc định `bearer`, chỉ nhận `bearer` hoặc `cookie`).
  - `docker-compose.prod.yml` mặc định `GATEWAY_AUTH_TRANSPORT=bearer` và `AUTH_COOKIE_SECURE=true` (an toàn tuyệt đối khi merge trước khi bật cookie trên VPS).

- [ ] **Step 1: Write the failing tests**

1. Tạo `infrastructure/nginx/tests/test_gateway_scripts.py` chạy trực tiếp `sh 14-render-gateway-roles.sh` và `sh 17-render-runtime-config.sh` với thư mục tạm:
   - `14-render-gateway-roles.sh`: kiểm `GATEWAY_APP_DOMAIN=app.smartcattle.id.vn` và `GATEWAY_ADMIN_DOMAIN=admin.smartcattle.id.vn` ra role `portal`, `GATEWAY_WEB_DOMAIN=smartcattle.id.vn` ra `web`, `GATEWAY_API_DOMAIN=api.smartcattle.id.vn` ra `api`, `GATEWAY_EXTRA_DOMAINS=staging.example.test` ra `combined`.
   - `17-render-runtime-config.sh`:
     - Khi cấu hình split-domain (`GATEWAY_PUBLIC_API_URL=https://api.smartcattle.id.vn`, `GATEWAY_APP_DOMAIN=app.smartcattle.id.vn`, `GATEWAY_WEB_DOMAIN=smartcattle.id.vn`, `GATEWAY_AUTH_TRANSPORT=cookie`) → sinh đủ `apiBaseUrl: 'https://api.smartcattle.id.vn/api/v1'`, `tenantPortalUrl: 'https://app.smartcattle.id.vn'`, `websiteUrl: 'https://smartcattle.id.vn'`, `authTransport: 'cookie'`.
     - Khi staging 1 host (`GATEWAY_PUBLIC_API_URL=''`, chỉ đặt `GATEWAY_AUTH_TRANSPORT=cookie`) → **không** bỏ qua script, cập nhật `authTransport: 'cookie'` và giữ nguyên `apiBaseUrl: ''`, `tenantPortalUrl: ''`, `websiteUrl: ''`.
     - Khi `GATEWAY_AUTH_TRANSPORT=invalid` → thoát mã lỗi khác 0.
2. Cập nhật `infrastructure/nginx/tests/fixtures/core.conf` (thêm `location = /api/v1/auth/login` trả `Set-Cookie: __Secure-sc_at=fixture; Path=/api/v1; HttpOnly; Secure; SameSite=Strict`) và `ProductionGatewayHostRoles` trong `gateway_smoke.py`:
   - `roles.conf` dùng `app.example.test portal;`, `admin.example.test portal;`, `example.test web;`.
   - `example.test` (`web`) vẫn 404 mọi biến thể `/api`, `//api/v1/cattle`, `/%61pi/v1/cattle`, `/x/../api/v1/cattle`.
   - `app.example.test` và `admin.example.test` (`portal`): `/` → 200, `/api/v1/cattle` → 200, `POST /api/v1/auth/login` → 200 và header `Set-Cookie` giữ nguyên `HttpOnly; Secure; SameSite=Strict` không bị thêm `Domain=`, trong khi `/api`, `/api/`, `/api/v2/cattle`, `/api/anything`, `/api/v1/ai/ready`, `/api/v1/actuator/health/readiness` → 404 và `/api/v1/mcp`, `/api/v1/approvals/login` → 426.
   - `api.example.test` (`api`) vẫn 404 với `/`, `/login`, `/runtime-config.js` và 200 với `/api/v1/cattle`.
3. Thêm test trong `compose_contract_test.py` kiểm `GATEWAY_AUTH_TRANSPORT` mặc định `'bearer'`, `AUTH_COOKIE_SECURE` mặc định `'true'` trên prod (`'false'` trên dev), và override truyền đúng vào `gateway` + `core-service`.

- [ ] **Step 2: Run tests to verify they fail**

Run:
```bash
python3 infrastructure/nginx/tests/test_gateway_scripts.py
python3 infrastructure/nginx/tests/compose_contract_test.py
```
Expected: FAIL (script `14` vẫn xuất `web` cho `app`/`admin`, script `17` chưa ghi `authTransport`/`tenantPortalUrl`/`websiteUrl`, Compose chưa truyền các biến mới).

- [ ] **Step 3: Write minimal implementation**

1. `14-render-gateway-roles.sh`: đổi dòng 34–35 sang `add_host portal "${GATEWAY_APP_DOMAIN:-}"` và `add_host portal "${GATEWAY_ADMIN_DOMAIN:-}"`; cập nhật comment đầu file mô tả role `portal`.
2. `nginx.prod.conf`: trong `map "$gateway_role:$uri" $role_reject`, thêm:
   ```nginx
   ~^portal:/(api/v1/|health$|ready$) 0;
   ~^portal:/api(/|$) 1;
   ```
   (đặt giữa luật `api` và `web`, giữ nguyên 100% luật `api`, `web`, `unknown`).
3. `17-render-runtime-config.sh`:
   - Validate `GATEWAY_PUBLIC_API_URL` (nếu có), `GATEWAY_TENANT_PORTAL_URL` (hoặc suy `https://$GATEWAY_APP_DOMAIN` khi có `GATEWAY_PUBLIC_API_URL` và `GATEWAY_APP_DOMAIN`), `GATEWAY_WEBSITE_URL` (hoặc suy `https://$GATEWAY_WEB_DOMAIN` khi có `GATEWAY_PUBLIC_API_URL` và `GATEWAY_WEB_DOMAIN`), và `GATEWAY_AUTH_TRANSPORT` (nếu có phải là `bearer` hoặc `cookie`).
   - Chỉ `exit 0` khi **tất cả 4 biến kết quả đều rỗng**.
   - Dùng `awk` cập nhật sạch từng khoá tương ứng trong `window.__SMARTCATTLE_CONFIG__` của `runtime-config.js`.
4. `docker-compose.prod.yml`, `docker-compose.dev.yml`, `.env.prod.example`:
   - `core-service` prod: `AUTH_COOKIE_SECURE: ${AUTH_COOKIE_SECURE:-true}`, `AUTH_COOKIE_ACCESS_NAME: ${AUTH_COOKIE_ACCESS_NAME:-__Secure-sc_at}`, `AUTH_COOKIE_REFRESH_NAME: ${AUTH_COOKIE_REFRESH_NAME:-__Secure-sc_rt}`.
   - `core-service` dev: `AUTH_COOKIE_SECURE: ${AUTH_COOKIE_SECURE:-false}`, `AUTH_COOKIE_ACCESS_NAME: ${AUTH_COOKIE_ACCESS_NAME:-sc_at}`, `AUTH_COOKIE_REFRESH_NAME: ${AUTH_COOKIE_REFRESH_NAME:-sc_rt}`.
   - `gateway` prod: `GATEWAY_AUTH_TRANSPORT: ${GATEWAY_AUTH_TRANSPORT:-bearer}`, `GATEWAY_TENANT_PORTAL_URL: ${GATEWAY_TENANT_PORTAL_URL:-}`, `GATEWAY_WEBSITE_URL: ${GATEWAY_WEBSITE_URL:-}`.
   - `.env.prod.example`: ghi rõ chú thích vai trò `portal` mới, `GATEWAY_AUTH_TRANSPORT=bearer` (đổi sang `cookie` ở Đợt 3 sau khi deploy), và nhóm `AUTH_COOKIE_*`.

- [ ] **Step 4: Run all gateway tests to verify they pass**

Run:
```bash
python3 infrastructure/nginx/tests/test_gateway_scripts.py \
  && python3 infrastructure/nginx/tests/compose_contract_test.py \
  && python3 infrastructure/nginx/tests/gateway_smoke.py
```
Expected: PASS toàn bộ (`test_gateway_scripts`, `compose_contract_test`, `DevelopmentGateway`, `ProductionGateway`, `ProductionGatewayHostRoles`). Nếu image `nginx:1.30.4-alpine3.24` có sẵn trong Docker local, kiểm luôn `python3 infrastructure/nginx/tests/gateway_smoke.py --offline-security`.

- [ ] **Step 5: Chờ duyệt diff (không tự commit)**

---

### Task 11: Nghiệm thu E2E tổng hợp Bước 1 + 2 + 3 trên dev (Playwright) & Regression Mobile

**Files:**
- Không sửa thêm source nếu mọi thứ đạt; chạy kiểm chứng thật và lưu ảnh chụp vào thư mục artifact.

- [ ] **Step 1: Backend, Gateway & Mobile full targeted regression**

1. Backend:
   `cd services/core-service && ./mvnw -o -q test -Dtest='ProductionTransportValidatorTest,JwtAuthenticationFilterTest,JwtAuthenticationSingleParseTest,WebCookieCsrfFilterTest,WebCookieSessionIntegrationTest,RefreshRotationIntegrationTest,AccountRegistrationIntegrationTest,HumanApprovalSessionSecurityTest,BackendArchitectureTest,IdentityOwnershipBoundaryTest,MigrationUpgradeIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`
2. Gateway:
   `python3 infrastructure/nginx/tests/test_gateway_scripts.py && python3 infrastructure/nginx/tests/compose_contract_test.py && python3 infrastructure/nginx/tests/gateway_smoke.py`
3. Mobile:
   `source ~/.nvm/nvm.sh && nvm use 24.22.1 && cd apps/mobile-field && pnpm test && pnpm run typecheck`

- [ ] **Step 2: Hỏi xác nhận người dùng trước khi tạo tài khoản thử trên DB dev (mục 5.4)**

> **Cổng bắt buộc:** Hỏi người dùng xác nhận trước khi khởi động core-service dev mới / tạo tài khoản thử B ("Trại thử phiên") trên DB dev (và nhắc lại tình trạng 5 migration `V132`, `V206–V209` nếu core-service trên dev cần build lại). Sau khi được đồng ý mới chạy bước 3.

- [ ] **Step 3: Playwright E2E tổng hợp (cả `bearer` và `cookie`)**

Chạy Playwright (Chrome thật) kiểm chứng toàn bộ:
1. **Bước 1 (Domain surfaces)**: `smartcattle.id.vn` (marketing) chỉ landing + gọi `GET /service-plans`; `app.localhost:5174/` không bao giờ hiện landing; `admin.localhost:5174` riêng biệt.
2. **Bước 2 (Đổi phiên an toàn + đồng bộ tab) ở cả chế độ `bearer` và `cookie`**:
   - Đăng nhập `demo.owner` (A) trên `app.localhost:5174`, mở Tab 2 `/app/health`.
   - Đăng ký tài khoản B qua `/register` trên context riêng, lấy link xác thực thật từ `email_outbox` / log core dev.
   - Mở link B trong context của A:
     - Hiện màn hỏi → chọn **"Ở lại tài khoản này"** → giữ nguyên phiên A, link chưa bị tiêu thụ.
     - Mở lại link → chọn **"Đăng xuất và tiếp tục"** → sang `/app` của B; RT cũ của A bị thu hồi trên server; `sc_farm_id` không còn là trại của A; 0 request mang `X-Farm-Id` của A; Tab 2 tự reload sang B kèm thông báo `"Phiên đã chuyển sang tài khoản khác"`.
   - Đăng xuất ở Tab 1 → Tab 2 tự về `/login`.
   - Đặt lại mật khẩu khi đang đăng nhập → hiện 2 nút đúng mục 5.2.
3. **Bước 3 (Cookie HttpOnly)**:
   - Xác nhận `localStorage` và `sessionStorage` **không** có `sc_token` hay `sc_refresh_token`; `document.cookie` **không** chứa `sc_at` hay `sc_rt`.
   - Kiểm tra 401 silent refresh (hoặc gọi `POST /auth/refresh` cookie) + đồng bộ nhiều tab không gây thu hồi nhầm family.
   - Kiểm tra `admin.localhost:5174` đăng nhập `demo.admin` bằng cookie tách biệt với `app.localhost:5174`.
   - Kiểm tra 0 `pageerror`, chụp ảnh màn hình và mở xem ảnh thật.

- [ ] **Step 4: Dọn sạch dữ liệu thử trên DB dev và kiểm lại số liệu**

Xoá đúng các bản ghi tài khoản B / "Trại thử phiên" vừa tạo (theo id đã ghi nhận) và xác nhận DB dev trở về đúng trạng thái trước khi test.

- [ ] **Step 5: Báo cáo tổng hợp cuối (tiếng Việt)**

Gồm: danh sách file đã sửa (clickable link), kết quả các lệnh kiểm tra (exit code + số test — Backend, Web, Gateway, Mobile), kết quả từng mục nghiệm thu Bước 1–2–3, ảnh chụp, hướng dẫn thứ tự bật cờ trên VPS production (`.env.prod` giữ `GATEWAY_AUTH_TRANSPORT=bearer` trước rồi chuyển `cookie`), và nhắc lại 5 migration `V132`, `V206–V209` lệch checksum trên `main`.
