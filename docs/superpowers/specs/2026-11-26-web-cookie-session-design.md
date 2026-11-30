# Phiên đăng nhập web bằng cookie httpOnly (bước 3)

Ngày: 2026-11-26 · Trạng thái: **đã bổ sung cả phần Gateway (chủ dự án xác nhận làm luôn thay Hiệp); **đã triển khai: mã đã merge vào `main`, kiểm thử tích hợp đạt, đã nghiệm thu trên production ngày 2026-11-30** · Phạm vi triển khai: `services/core-service` (auth + security + migration V232), `docs/api/openapi-core-v1.yaml`, `apps/web-admin`, `infrastructure/nginx/**`, `infrastructure/docker/docker-compose.{dev,prod}.yml`, `infrastructure/docker/.env.prod.example`.

## 1. Vấn đề

Web đang lưu access token (JWT) và refresh token trong `localStorage` rồi gắn `Authorization: Bearer` ở một chỗ duy nhất (`apps/web-admin/src/api/apiClient.ts`). Bất kỳ script nào chạy trên trang (thư viện bên thứ ba bị hack, lỗi XSS) đọc được **cả hai token**; refresh token sống 7 ngày nên kẻ trộm giữ phiên lâu dài.

OWASP khuyên phiên của trình duyệt nằm trong cookie `HttpOnly` để mã trên trang không đọc được.

## 2. Mục tiêu và không mục tiêu

Mục tiêu:
- Web (chủ trại ở `app.*`, Super Admin ở `admin.*`) không còn thấy token; token nằm trong cookie `HttpOnly; Secure; SameSite=Strict`.
- Có chống CSRF tương xứng (3 lớp: `SameSite=Strict`, `Origin`/`Sec-Fetch-Site`, header tuỳ chỉnh `X-Auth-Transport: cookie`).
- **App mobile và mọi client Bearer hiện có chạy y như cũ**, không phải sửa.
- JWT vẫn **stateless** (không đổi cách ký, `ver`, `auth_origin_generation`, xoay vòng refresh token), đúng quy định của `CLAUDE.md`. Chỉ đổi **kênh chuyển token** cho trình duyệt.
- Bật/tắt bằng cấu hình (`authTransport: 'bearer' | 'cookie'`), quay về cách cũ được không cần build lại.
- Tôn trọng ranh giới module ArchUnit (`IdentityOwnershipBoundaryTest`, `BackendArchitectureTest`): module `farm` chỉ gọi `domain.auth.api.*`.

Không mục tiêu: đổi định dạng token, đổi thời hạn, đổi OAuth/MCP, đổi luồng duyệt người (`HumanApprovalSecurityConfiguration`, có session và CSRF riêng), thêm CSP (đề xuất riêng cho gateway ở mục 9).

## 3. Mô hình triển khai (cách A, Hiệp đã đồng ý với điều kiện `api.*` vẫn chỉ là API)

```
app.smartcattle.id.vn/api/v1    ─┐
admin.smartcattle.id.vn/api/v1  ─┼─► gateway ─► core-service   (web: cookie, cùng tên miền)
api.smartcattle.id.vn/api/v1    ─┘                            (mobile + landing public: như cũ)
smartcattle.id.vn/api           → vẫn chặn 404 (landing)
```

- Cookie là **host-only** (không đặt `Domain`): `app.*` và `admin.*` mỗi nơi một kho, chủ trại và Super Admin không đè nhau.
- Giao diện và API cùng tên miền nên **không cần CORS** cho luồng cookie và dùng được `SameSite=Strict`.
- **Phân biệt `API_BASE_URL` giữa `marketing` và `portal` dù dùng chung `/runtime-config.js`**:
  - `smartcattle.id.vn` (`marketing`) vẫn đọc `runtimeConfig.apiBaseUrl` (`https://api.smartcattle.id.vn/api/v1`) để gọi public `GET /service-plans` không kèm credential.
  - `app.*` (`tenant`), `admin.*` (`platform`) và chế độ `combined` khi `authTransport === 'cookie'` **bắt buộc gọi same-origin `/api/v1`** (bỏ qua `runtimeConfig.apiBaseUrl`) để cookie `SameSite=Strict` host-only được đính kèm.
- Dev: Vite đã proxy `/api` cùng tên miền (`app.localhost:5174/api/v1`, `admin.localhost:5174/api/v1`), nên chạy thử đầy đủ không cần gateway.
- Việc của Hiệp: mở `/api/v1/` cho `app.*` và `admin.*` (role mới `portal`), giữ nguyên luật của `api.*` và `smartcattle.id.vn`. Xem mục 8.

## 4. Hợp đồng

### 4.1 Cách web xin cookie và cấu hình server
Web gửi header `X-Auth-Transport: cookie` ở các request cấp, làm mới, gọi API có xác thực và kết thúc phiên. Không có header này thì server trả như cũ (token trong thân), nên mobile không đổi.

Endpoint cấp phiên cho trình duyệt:
- `POST /auth/login` (`AuthController`)
- `POST /auth/passkey/login-verify` (`AuthController`)
- `POST /auth/email/verification/confirm` (`FarmEmailVerificationController`, qua interface công khai `domain.auth.api.AuthCookieTransport`)
- `POST /auth/registrations/verify` (`AccountRegistrationController`)

Endpoint làm mới / kết thúc / vô hiệu phiên:
- `POST /auth/refresh`
- `POST /auth/logout`
- `POST /auth/logout-all`
- `POST /auth/change-password` (tăng `tokenVersion` + xoá refresh token, đồng thời xoá luôn cookie cũ trên trình duyệt)

Thuộc tính cấu hình (`app.auth.cookie.*` trong `application.yaml`, bind bằng `AuthCookieProperties`):
- `app.auth.cookie.secure`: mặc định `true` (`AUTH_COOKIE_SECURE:true`). Dev/test HTTP đặt `false`.
- `app.auth.cookie.access-name`: mặc định `__Secure-sc_at` (`AUTH_COOKIE_ACCESS_NAME:__Secure-sc_at`). Dev/test HTTP đặt `sc_at`.
- `app.auth.cookie.refresh-name`: mặc định `__Secure-sc_rt` (`AUTH_COOKIE_REFRESH_NAME:__Secure-sc_rt`). Dev/test HTTP đặt `sc_rt`.
- **`ProductionTransportValidator` (`@Profile("prod")`)**: bắt buộc `secure == true`, hai tên cookie khác rỗng, khác nhau và đều bắt đầu bằng `__Secure-`. Sai là chặn khởi động ở production.

### 4.2 Cookie và giữ "Không ghi nhớ đăng nhập" qua các lần refresh
| Cookie | Nội dung | Path | Thời hạn (`persistent=true`) | Thời hạn (`persistent=false`) |
|---|---|---|---|---|
| `__Secure-sc_at` (dev: `sc_at`) | access token (JWT) | `<context-path>` (`/api/v1`) | `jwt.expiration-ms` | Không đặt `Max-Age` (session cookie) |
| `__Secure-sc_rt` (dev: `sc_rt`) | refresh token | `<context-path>/auth` (`/api/v1/auth`) | `jwt.refresh-expiration-ms` | Không đặt `Max-Age` (session cookie) |

Thuộc tính: `HttpOnly; Secure` (theo cấu hình)`; SameSite=Strict`, **không** đặt `Domain`.

**"Ghi nhớ đăng nhập" tắt (`X-Auth-Remember: false`, mặc định `true`)**:
- Bảng `refresh_tokens` thêm cột `persistent BOOLEAN NOT NULL DEFAULT TRUE` qua migration mới `V232__refresh_token_persistent.sql` (đã kiểm tra các nhánh `origin/*`, số lớn nhất hiện tại là `V231`).
- Khi cấp phiên mới với `X-Auth-Remember: false`, `RefreshToken` lưu `persistent = false` và phản hồi đặt 2 cookie **không có `Max-Age`** (xoá khi đóng trình duyệt).
- Khi `POST /auth/refresh` xoay vòng, bản ghi `RefreshToken` kế tiếp **kế thừa `persistent`** từ bản ghi cũ → session cookie **không bao giờ bị nâng cấp nhầm** thành cookie 7 ngày sau lần refresh đầu tiên.

### 4.3 Phản hồi khi chọn cookie và đổi phiên nguyên tử (A → B)
- `AuthResponse` giữ nguyên hình dạng nhưng khi dùng cookie: `token = null`, `refreshToken = null` (JS không bao giờ nhận), `tokenType = "Cookie"`, `user` giữ nguyên. Khi không gửi `X-Auth-Transport: cookie`: trả nguyên như cũ (`token`, `refreshToken`, `tokenType = "Bearer"`).
- **Đổi phiên an toàn A → B trên cùng trình duyệt (chống tự thu hồi B)**:
  - Trên các endpoint **cấp phiên mới** (`/auth/login`, `/auth/passkey/login-verify`, `/auth/email/verification/confirm`, `/auth/registrations/verify`) khi có `X-Auth-Transport: cookie`: **chỉ sau khi** phiên mới B được tạo thành công, server kiểm tra xem request có mang cookie refresh cũ (`sc_rt` của A, khác refresh token vừa tạo) hay không; nếu có thì thu hồi best-effort family của A trước khi ghi `Set-Cookie` của B.
  - Nhờ vậy: nếu nhập sai mật khẩu hay link email hết hạn, phiên A vẫn nguyên vẹn; nếu thành công, family cũ của A bị thu hồi nguyên tử và client chỉ cần dọn state cục bộ (`endSession({ revoke: false, clearDrafts: true })`), không gọi `/auth/logout` sau khi cookie B đã được ghi đè.
- `POST /auth/refresh`:
  - Chấp nhận `@RequestBody(required = false)`. Nếu thân có `refreshToken` → dùng luồng Bearer như cũ; nếu thiếu thân và là Bearer → trả `400 INVALID_INPUT` như cũ.
  - Nếu có `X-Auth-Transport: cookie` và thân rỗng → đọc refresh token từ cookie `sc_rt`, xoay vòng (kế thừa `persistent`), ghi 2 cookie mới (không gọi logic thu hồi cookie cũ vì bản thân `refreshSession` đã xoay vòng nó). Nếu cookie thiếu/hết hạn/bị thu hồi → trả `401` kèm `Set-Cookie` xoá 2 cookie (`Max-Age=0`).

### 4.4 Đọc token (`JwtAuthenticationFilter`) và cách ly chuỗi bảo mật
- Thứ tự: header `Authorization: Bearer <jwt>` (nếu có thì chỉ xác thực theo Bearer, **không** rơi xuống cookie kể cả khi Bearer sai, gắn `AUTH_SOURCE = "BEARER"`) → chỉ khi không có header `Authorization: Bearer ` mới đọc cookie `access-name` và gắn `AUTH_SOURCE = "COOKIE"`.
- Mọi kiểm tra sau đó (chữ ký, hết hạn, `ver`, `auth_origin_generation`, `enabled`) giữ nguyên.
- `JwtAuthenticationFilter` và `WebCookieCsrfFilter` tắt auto-registration ở servlet container (`FilterRegistrationBean.setEnabled(false)`) để chỉ chạy đúng trong `WebSecurityConfig` (stateless REST chain), không bao giờ can thiệp vào `HumanApprovalSecurityConfiguration` (`/approvals/**`, `/mcp/**`) hay OAuth server.

### 4.5 Chống CSRF (`WebCookieCsrfFilter`)
CSRF Spring vẫn tắt cho REST stateless. Thay vào đó, `WebCookieCsrfFilter` chạy sau `JwtAuthenticationFilter` trong `WebSecurityConfig`.

Áp dụng cho phương thức không an toàn (`POST`, `PUT`, `PATCH`, `DELETE`) khi rơi vào **bất kỳ** trường hợp nào sau đây:
1. Request đã xác thực bằng cookie (`AUTH_SOURCE == "COOKIE"`), **hoặc**
2. Request gửi header `X-Auth-Transport: cookie`, **hoặc**
3. Request gọi `/auth/refresh` hoặc `/auth/logout` có mang cookie refresh (`sc_rt`) và không mang `Authorization: Bearer ` (khoá đường tắt bỏ header `X-Auth-Transport` để CSRF logout/refresh).

Khi áp dụng, bắt buộc thoả đồng thời:
1. Header `X-Auth-Transport` có giá trị `cookie` (không phân biệt hoa thường).
2. Kiểm tra nguồn gốc request:
   - Nếu có header `Origin`: từ chối `"null"`/rỗng; `Origin` phải thuộc `app.cors.allowed-origins` **hoặc** khớp đúng same-origin (`scheme://host[:port]`) của chính request (hỗ trợ staging 1 host qua `GATEWAY_EXTRA_DOMAINS`).
   - Nếu không có header `Origin` (ví dụ Vite dev proxy trong `vite.config.ts` gỡ `Origin` để tránh đụng CORS allowlist của `.env` dev): header `Sec-Fetch-Site` **bắt buộc** bằng `same-origin`. Thiếu cả `Origin` lẫn `Sec-Fetch-Site: same-origin` → từ chối.
3. Sai thì trả ngay `403` với `ApiResponse.error(ErrorCode.FORBIDDEN)`, không tạo/sửa phiên.

Request Bearer thuần (có `Authorization: Bearer`, không dùng cookie auth, không có `X-Auth-Transport: cookie`) không bị kiểm tra này.

### 4.6 Đăng xuất và đổi mật khẩu
- `/auth/logout`: thu hồi refresh token từ thân (Bearer) hoặc từ cookie `sc_rt` (nếu thân không gửi). Khi có `X-Auth-Transport: cookie` hoặc request mang auth cookie → gửi `Set-Cookie` xoá cả hai cookie (`Max-Age=0`, đúng `Path`, `HttpOnly`, `Secure`, `SameSite=Strict`).
- `/auth/logout-all` và `/auth/change-password`: giữ nguyên logic tăng `tokenVersion` + xoá `refresh_tokens`, đồng thời xoá hai cookie nếu request dùng cookie transport hoặc mang auth cookie.

## 5. Web (`apps/web-admin`)

- Cờ `runtimeConfig.authTransport: 'bearer' | 'cookie'` (mặc định `'bearer'`; `VITE_AUTH_TRANSPORT` cho dev trong `src/config/runtime.ts`, xuất `AUTH_TRANSPORT` và `isCookieTransport()`).
- Helper tách riêng `src/config/apiBase.ts` (tránh vòng lặp import giữa `runtime.ts` và `surface.ts`):
  - `getApiBaseUrl()`: nếu `isCookieTransport() && getAppSurface() !== 'marketing'` → `'/api/v1'` (same-origin); ngược lại giữ `API_BASE_URL` (`runtimeConfig.apiBaseUrl || import.meta.env.VITE_API_URL || '/api/v1'`).
- `src/types/api.ts`: `AuthResponse.token` và `AuthResponse.refreshToken` cho phép `string | null`.
- `src/api/apiClient.ts` (chỗ duy nhất quản lý token/session marker và refresh):
  - Thêm gợi ý **không bí mật** `SESSION_HINT_KEY = 'sc_session_hint'` lưu `userId` (`localStorage` khi `remember=true`, `sessionStorage` khi `remember=false`), đi kèm `hasSessionMarker()`, `getSessionHint()`, `setSessionHint()`, `clearSessionHint()` (gọi trong `clearAuthSession()`).
  - Trong chế độ cookie: `fetchWithAuth` không đọc/gắn `Authorization`, gắn `credentials: 'same-origin'` và `X-Auth-Transport: cookie`; khi gặp `401` kiểm `hasSessionMarker()` rồi gọi `POST /auth/refresh` (không thân, `credentials: 'same-origin'`, `X-Auth-Transport: cookie`).
  - **Chống race refresh giữa nhiều tab**: bọc lệnh gọi `/auth/refresh` trong `navigator.locks?.request('sc_auth_refresh', ...)` kết hợp dấu thời gian `sc_refresh_at` (trong `localStorage`, cửa sổ ngắn ~3 giây): nếu tab khác vừa xoay vòng thành công trong khi tab hiện tại chờ khoá, tab hiện tại bỏ qua gọi `/auth/refresh` lần 2 (tránh gửi lại RT đã bị xoay làm backend thu hồi cả family) và thử lại request gốc ngay với cookie mới.
- `src/api/http.ts`: dùng `getApiBaseUrl()`. Thêm tuỳ chọn `cookieSession?: boolean; remember?: boolean` cho `RequestOptions`: khi `anonymous: true` và `cookieSession: true` ở chế độ cookie, gắn `credentials: 'same-origin'`, `X-Auth-Transport: cookie`, và `X-Auth-Remember: false` (khi `remember === false`). Các endpoint public khác (`/service-plans`, `/provinces`, `/onboarding/farms`...) giữ `fetch` không credential.
- `src/api/authApi.ts` & `src/api/passkeyApi.ts`:
  - `loginWithPassword(u, p, remember = true)`, `loginWithPasskey(u, remember = true)`, `confirmFarmEmail(token)` bật `cookieSession: true`.
  - `logoutSession()`: ở chế độ cookie **luôn** gọi `POST /auth/logout` (`anonymous: true, cookieSession: true`, không thân), không trả sớm khi `getStoredRefreshToken()` rỗng.
- `src/contexts/AuthContext.tsx` & `src/contexts/PlatformSessionContext.tsx`:
  - Khởi động và `endSession` dùng `hasSessionMarker()` thay `getStoredToken()`.
  - Khi đăng nhập / passkey / xác thực email ở chế độ cookie: gọi API cấp phiên trước (server tự thu hồi cookie A nếu thành công) → nếu trước đó có phiên thì dọn cục bộ `endSession({ revoke: false, clearDrafts: true })` → gọi `ownerSession`/`setSessionHint`. Nếu tài khoản không phải chủ trại (`NotOwnerError`) hoặc không phải `SUPER_ADMIN` (`NotPlatformAdminError`) → gọi `logoutSession()` để server thu hồi phiên mới và xoá cookie ngay.
  - Đồng bộ giữa các tab lắng nghe `SESSION_HINT_KEY` (ở chế độ cookie) hoặc `TOKEN_KEY` (ở chế độ bearer). Refresh cùng tài khoản không đổi `sc_session_hint` nên không làm reload tab khác.
- Ảnh và tải tệp (`imageLine.ts`, `TicketAttachments.tsx`, `taskAcceptance.ts`, `cattleTwin.ts`, `intake.ts`) đều đi qua `fetchWithAuth` nên tự hưởng `credentials: 'same-origin'` mà không phải sửa từng màn.

## 6. Kiểm thử

Backend (unit + integration, theo mẫu `test/.../config/*` và `test/.../integration/auth/*`):
- Unit: `JwtAuthenticationFilterTest` (Bearer thắng cookie, cookie xác thực khi không có Bearer, Bearer sai không rơi xuống cookie, `ver`/`enabled` kiểm như cũ), `WebCookieCsrfFilterTest` (GET/HEAD qua, POST cookie thiếu header → 403, Origin lạ / `Origin: null` → 403, Origin thuộc allowlist hoặc same-origin → qua, thiếu Origin + `Sec-Fetch-Site: same-origin` → qua, thiếu Origin + `cross-site`/rỗng → 403, `/auth/refresh` & `/auth/logout` có `sc_rt` thiếu header → 403, Bearer thuần qua), `ProductionTransportValidatorTest` (chặn `secure=false` và tên cookie thiếu `__Secure-`).
- Integration (`WebCookieSessionIntegrationTest` trên schema riêng):
  - Login có `X-Auth-Transport: cookie` → 2 cookie đúng thuộc tính (`HttpOnly`, `SameSite=Strict`, `Path=/api/v1` và `/api/v1/auth`, không `Domain`, `Max-Age` có khi `remember=true` và vắng khi `X-Auth-Remember: false`), thân có `token=null, refreshToken=null, user!=null`; không header → trả Bearer như cũ.
  - Gọi `/auth/me` chỉ bằng cookie → 200; cookie + Bearer khác nhau → Bearer thắng; `sc_at` không xác thực được `/approvals/**`.
  - Refresh chỉ bằng cookie → xoay vòng, RT cũ bị từ chối; gia đình `remember=false` sau refresh vẫn ra session cookie (không `Max-Age`).
  - Đổi phiên A → B trên `/auth/login` hoặc `/auth/email/verification/confirm` khi mang cookie A → B nhận cookie mới, RT của A bị thu hồi trên DB; nếu B sai mật khẩu/token → A không bị thu hồi.
  - Logout, logout-all, change-password → thu hồi phiên và trả `Set-Cookie` với `Max-Age=0`.
  - `ver` tăng → cookie cũ bị từ chối 401.
- Architecture & regression: `BackendArchitectureTest`, `IdentityOwnershipBoundaryTest`, `RefreshRotationIntegrationTest`, `HumanApprovalSessionSecurityTest`, `MigrationUpgradeIntegrationTest`.

Web:
- Unit test (`node --test` trên Node 24) cho `apiBase.ts` và helper transport/hint.
- `tsc -b --noEmit`, `eslint`, `i18n:check`, `gen:api` (nếu OpenAPI đổi).
- Playwright E2E tổng hợp cho Bước 1 + 2 + 3 ở cả hai chế độ `bearer` và `cookie` trên `app.localhost:5174`, `admin.localhost:5174`, `localhost:5174`: đăng nhập, đổi phiên A→B qua link email thật (sau khi xin phép tạo tài khoản thử và dọn sạch), đồng bộ tab, đăng xuất, xác nhận `localStorage`/`sessionStorage`/`document.cookie` không chứa JWT hay refresh token ở chế độ cookie.

Mobile:
- Chạy `pnpm --filter mobile-field test` (và `typecheck`) xác nhận luồng Bearer không bị ảnh hưởng.

## 7. Triển khai và quay lui

1. Backend phát hành trước (kèm migration `V232` thêm cột `persistent DEFAULT TRUE`), mặc định không ai gửi `X-Auth-Transport: cookie` nên **không đổi hành vi nào**.
2. Gateway mở `/api/v1/` cho `app.*`, `admin.*` (Hiệp, mục 8).
3. Bật `authTransport: 'cookie'` trong `runtime-config.js` của `app.*` rồi `admin.*`.
4. Lỗi → đổi cờ về `bearer`, người dùng đăng nhập lại; không cần build lại hay rollback backend.

## 8. Thay đổi Gateway & Compose (`infrastructure/`, làm luôn trong kế hoạch này)

- `infrastructure/nginx/docker-entrypoint.d/14-render-gateway-roles.sh`: gán `GATEWAY_APP_DOMAIN`, `GATEWAY_ADMIN_DOMAIN` vai trò mới `portal`; `GATEWAY_API_DOMAIN` (`api`), `GATEWAY_WEB_DOMAIN` (`web`), `GATEWAY_EXTRA_DOMAINS` (`combined`) giữ nguyên.
- `infrastructure/nginx/nginx.prod.conf`, map `$role_reject`: thêm `~^portal:/(api/v1/|health$|ready$) 0;` và `~^portal:/api(/|$) 1;`; dùng lại toàn bộ `location /api/v1/` (giới hạn tốc độ, kích thước thân, kiểm tra đường nhạy cảm 426). Dòng `~^api: 1;` và `~^web:/api(/|$) 1;` giữ nguyên.
- `infrastructure/nginx/docker-entrypoint.d/17-render-runtime-config.sh`: điền cả 4 khoá `apiBaseUrl` (`GATEWAY_PUBLIC_API_URL`), `tenantPortalUrl` (`GATEWAY_TENANT_PORTAL_URL`, hoặc suy `https://$GATEWAY_APP_DOMAIN` khi có `GATEWAY_PUBLIC_API_URL` + `GATEWAY_APP_DOMAIN`), `websiteUrl` (`GATEWAY_WEBSITE_URL`, hoặc suy `https://$GATEWAY_WEB_DOMAIN` khi có `GATEWAY_PUBLIC_API_URL` + `GATEWAY_WEB_DOMAIN`), và `authTransport` (`GATEWAY_AUTH_TRANSPORT`, chỉ nhận `bearer` hoặc `cookie`, mặc định `bearer`). **Không** `exit 0` sớm khi `GATEWAY_PUBLIC_API_URL` rỗng để staging 1 host vẫn bật được `GATEWAY_AUTH_TRANSPORT=cookie`.
- `infrastructure/docker/docker-compose.prod.yml`, `docker-compose.dev.yml`, `.env.prod.example`: truyền `AUTH_COOKIE_SECURE` (prod mặc định `true`, dev mặc định `false`), `AUTH_COOKIE_ACCESS_NAME`, `AUTH_COOKIE_REFRESH_NAME` cho `core-service`; truyền `GATEWAY_AUTH_TRANSPORT` (mặc định `bearer`), `GATEWAY_TENANT_PORTAL_URL`, `GATEWAY_WEBSITE_URL` cho `gateway`.
- Test gateway: cập nhật `infrastructure/nginx/tests/gateway_smoke.py` (`ProductionGatewayHostRoles`: `app.*`/`admin.*` nhận vai trò `portal` — mở `/api/v1/...` và chuyển tiếp nguyên vẹn `Set-Cookie` không thêm `Domain`, vẫn 404 `/api`, `/api/anything`, `/api/v1/ai/ready`, 426 `/api/v1/mcp`; `example.test` giữ `web` vẫn 404 mọi `/api`; `api.*` vẫn 404 `/`), `compose_contract_test.py` (kiểm biến env cookie + gateway mặc định an toàn), và thêm unit test cho 2 script `14-render-gateway-roles.sh` + `17-render-runtime-config.sh`.
- Không dùng `proxy_cookie_domain`; Nginx chuyển tiếp `Set-Cookie` nguyên bản.

## 9. Rủi ro và việc để sau

- HttpOnly chống **đánh cắp** token, nhưng script chèn vào trang vẫn gọi được API trong lúc người dùng mở trang. Cần thêm **CSP** ở gateway cho `app.*` và `admin.*` (mục tiêu riêng).
- Cookie không có `Domain` nên đăng nhập ở `app.*` không dùng được ở `admin.*`: đúng ý muốn.
- Staging dùng HTTP phải tắt `AUTH_COOKIE_SECURE=false` và đặt tên cookie không có tiền tố `__Secure-`; production luôn bắt buộc `secure=true` + tiền tố `__Secure-` (được kiểm cứng bởi `ProductionTransportValidator`).
- Chưa bàn: BFF (máy chủ trung gian giữ token), vì chưa cần.
