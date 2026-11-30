# Kế hoạch: giao diện theo tên miền + đổi phiên an toàn (web-admin)

Ngày lập: 2026-11-25 · Phạm vi: **chỉ `apps/web-admin`** · Người thực hiện: agent tiếp nhận (đọc hết file này trước khi làm)

## 0. Bối cảnh ngắn

Production có 4 tên miền, gateway nginx (của bạn Hiệp, **không sửa**) đã gán vai trò:

| Tên miền | Vai trò gateway | Phải hiện gì (việc của web) |
|---|---|---|
| `smartcattle.id.vn` | web | **Chỉ landing** |
| `app.smartcattle.id.vn` | web | **Cổng trang trại**: `/login`, `/register`, `/forgot-password`, `/reset-password`, `/verify-email`, `/worker-invitation`, `/terms`, `/privacy`, `/app/*` |
| `admin.smartcattle.id.vn` | web | Super Admin (đã đúng, không đổi) |
| `api.smartcattle.id.vn` | api | Chỉ API, web gọi qua `runtimeConfig.apiBaseUrl` (đã có) |

Link email trên prod đã trỏ `https://app.smartcattle.id.vn` (`APP_PUBLIC_WEB_ORIGIN`, `PASSWORD_RESET_URL` trong `infrastructure/docker/.env.prod.example`).

**Hai lỗi phải sửa:**
1. Web chỉ phân `admin.*` → Super Admin, còn lại → tất cả. Nên `smartcattle.id.vn/login` vẫn ra đăng nhập, `app.smartcattle.id.vn/` vẫn ra landing.
2. Đang đăng nhập tài khoản A, mở link xác thực email của tài khoản B → `VerifyEmailPage` gọi `confirmEmail` → `ownerSession` **ghi đè token A bằng token B không hỏi**; refresh token của A **không bị thu hồi** trên server; `sc_farm_id`, cache React Query, bản nháp, ảnh tạm của A **không bị xoá**; các tab khác vẫn hiện A nhưng request kế tiếp gửi token B (không có đồng bộ tab).

Bước 3 (cookie httpOnly) **không làm** trong kế hoạch này, chỉ ghi ở mục 6.

## 1. Quy tắc bắt buộc

- Đọc và tuân thủ `CLAUDE.md` ở gốc repo. Đặc biệt:
  - **Trước khi sửa một hàm/component: chạy impact** `node .gitnexus/run.cjs impact "<Tên>" --direction upstream --repo .` (chạy ở gốc repo). Báo rủi ro; HIGH/CRITICAL phải cảnh báo; `UNKNOWN` thì xác nhận bằng `grep` trước khi coi là an toàn.
  - Không đổi tên bằng find-and-replace.
- **Không sửa** `services/**`, `infrastructure/**` (nginx, compose), `.env*`. Cần gì ở backend/gateway thì ghi đề xuất vào báo cáo cuối.
- **Không dùng `git stash`, không `git reset`, không `git checkout -- <file>`.** Nhánh `feature/landing-scroll-effects` có ~107 file đang sửa dở chưa commit, đều là việc thật.
- **Không commit** trừ khi người dùng bảo. Nếu được bảo: tác giả `Lê Quang Huy <huylee2044@gmail.com>`, không thêm dòng Co-Authored-By, chạy `node .gitnexus/run.cjs detect-changes --scope all --repo .` trước.
- **Không tạo dữ liệu giả trong code.** Test trên server dev thật.
- i18n (Lingui 6): mọi chuỗi giao diện bọc `t\`...\`` / `<Trans>`; dùng biến tên rõ (`t\`Hết ${dayText}\``, không `${obj.prop}` hay `${fn()}`). Sau khi sửa:
  ```bash
  cd apps/web-admin && pnpm exec lingui extract && # điền msgstr tiếng Anh còn trống trong src/locales/en.po
  pnpm exec lingui compile --typescript && pnpm run i18n:check   # phải PASS cả sync và missing
  ```
- Kiểm tra trước khi báo xong: `pnpm exec tsc -b --noEmit` (0 lỗi), `pnpm exec eslint <file đã sửa>` (0 error; warning lingui cũ được phép, không thêm warning mới), `pnpm exec prettier --write <file đã sửa>`.
- Giao diện: không dùng emoji làm icon (dùng lucide-react); trạng thái là chấm + chữ màu, không ô nền chứa chữ; hộp thoại dùng `ConfirmDialog`/kiểu sheet sẵn có, không `window.confirm`; đường kẻ trong nhóm chạy hết chiều ngang.
- Báo cáo kết quả thật: test fail thì nói fail kèm output; bước nào bỏ qua thì nói.

## 2. Môi trường dev (đang chạy sẵn)

- Vite: `http://localhost:5174` (đã chạy, proxy `/api` → core `http://localhost:8090`). Nếu phải khởi động lại:
  `cd apps/web-admin && APP_BASE_URL=http://localhost:8090 pnpm exec vite --port 5174 --strictPort --host`
- Node: `source ~/.nvm/nvm.sh && nvm use 24.22.1`.
- Tên miền dev: `localhost:5174`, `app.localhost:5174`, `admin.localhost:5174` (đều trỏ 127.0.0.1, `allowedHosts: true` đã bật trong `vite.config.ts`).
- Tài khoản: `demo.owner` (chủ trại), `demo.admin` (Super Admin). Mật khẩu dev đọc từ `apps/web-admin/docs/ARCHITECTURE.md` bằng regex `/trên dev là (\S+?)\.?\n/`. **Không in mật khẩu/token ra log.**
- Playwright: `NODE_PATH=/Users/macos/.npm/_npx/e41f203b7505f1fb/node_modules node -e "..."`, Chrome tại `/Applications/Google Chrome.app/Contents/MacOS/Google Chrome`. Trang đăng nhập vẽ cả form đăng nhập và đăng ký: dùng `input[autocomplete=current-password]:visible`, `button[type=submit]:visible`.
- Email dev: core dev bắt email để lấy link thật (xem cách lấy trong `docs/` hoặc log container `smartcattle-core`); nếu không lấy được link thì dừng và báo người dùng, **không giả token**.

## 3. Việc đang dở cần xử lý trước

1. `src/modules/marketing/pages/LandingPage.tsx`: vừa thêm `useAuth` + biến `signedIn` để header hiện "Vào trang trại" khi đã đăng nhập (desktop và menu mobile). **Bỏ phần này ở Bước 1** (landing sẽ ở tên miền khác, không đọc được phiên). Chuỗi `Vào trang trại` hiện thiếu bản dịch, `i18n:check` đang FAIL; sau khi bỏ, chạy lại extract để chuỗi rơi khỏi catalog.
2. `src/routes/tenantRouter.tsx`: `/forgot-password` đã được bọc `GuestRoute` (đã đăng nhập → về `/app`). **Giữ.**

## 4. Bước 1: giao diện theo tên miền

**Mục tiêu:** `smartcattle.id.vn` chỉ landing; `app.*` chỉ cổng trang trại; `admin.*` như cũ. Khi không cấu hình tên miền (localhost thường) **giữ nguyên hành vi hiện tại** để dev không gãy.

### 4.1 Cấu hình
- `src/config/runtime.ts`: thêm `websiteUrl?: string` vào `RuntimeConfig` (URL landing). `tenantPortalUrl` đã có = URL cổng trang trại.
- `public/runtime-config.js`: thêm khoá `websiteUrl: ''` kèm chú thích.
- Kiểm tra `infrastructure/nginx/docker-entrypoint.d/17-render-runtime-config.sh` có điền `tenantPortalUrl`/`websiteUrl` không. **Không sửa file đó**; nếu thiếu, ghi đề xuất cho Hiệp ở báo cáo cuối.
- Thêm helper (file `.ts` riêng, không export từ file component vì lint react-refresh), ví dụ `src/config/hosts.ts`:
  - `appOrigin()`: `runtimeConfig.tenantPortalUrl` nếu có; nếu không và hostname hiện tại là tên miền gốc có dạng `x.y` (không phải `localhost`) thì `${protocol}//app.${hostname}`; nếu không → `null` (chế độ gộp).
  - `websiteOrigin()`: `runtimeConfig.websiteUrl` nếu có; nếu đang ở `app.<apex>`/`admin.<apex>` thì `${protocol}//<apex>`; `app.localhost` → `${protocol}//localhost:<port>`; còn lại `null`.
  - `appLink(path)`: `appOrigin() ? appOrigin() + path : path`.

### 4.2 Ba loại giao diện
- `src/config/surface.ts`: `AppSurface = 'platform' | 'tenant' | 'marketing' | 'combined'`.
  - `admin.*` → `platform`; `app.*` → `tenant`.
  - Hostname khác: nếu `appOrigin()` khác `null` → `marketing`, ngược lại → `combined` (hành vi cũ: landing + đăng nhập + app).
  - Giữ override `VITE_APP_SURFACE` (thêm 2 giá trị mới).
- `src/routes/index.ts` + router:
  - `combined`: router tenant hiện tại, không đổi.
  - `tenant` (`app.*`): như tenant hiện tại nhưng `/` → đã đăng nhập thì `/app`, chưa thì `/login` (dùng component nhỏ đọc `useAuth`, chờ `isLoading`); **không** render landing.
  - `marketing`: chỉ `/` (landing, vẫn trong `MarketingLayout`/`ThemeProvider` như hiện tại) và `*` → `NotFound to="landing"`. Các đường thuộc cổng trang trại (`/login`, `/register`, `/forgot-password`, `/reset-password`, `/verify-email`, `/worker-invitation`, `/app/*`) → **chuyển hẳn** (`window.location.replace`) sang `appLink(pathname + search + hash)`; giữ nguyên `#token=...` của link email. `/terms`, `/privacy` có thể giữ ở cả hai.
  - Tách router marketing ra file riêng để bundle landing không kéo code app.
- `src/routes/documentTitle.ts` và `App.tsx`: cập nhật theo kiểu surface mới (marketing dùng tiêu đề landing).
- `LandingPage.tsx`: mọi `Link to="/login"`, `"/register"` (header desktop, menu mobile, banner, footer) → khi `appOrigin()` có giá trị thì dùng thẻ `<a href={appLink('/login')}>`; chế độ gộp vẫn dùng `Link` như cũ. Bỏ `signedIn`/"Vào trang trại" (mục 3.1).
- Bỏ phần **idle prefetch chunk đăng nhập/đăng ký** và `preloadAuthPhoto` trên landing **khi ở chế độ marketing** (khác tên miền nên không còn tác dụng); giữ ở chế độ gộp. Có thể thêm `<link rel="preconnect">` tới `appOrigin()`.
- `src/modules/auth/components/LinkPageShell.tsx` và `AuthLayout.tsx`: logo/nút "Về trang chủ" → `websiteOrigin()` nếu có (thẻ `<a>`), ngược lại `/`.
- `src/components/ui/NotFound.tsx`: `to="landing"` trên `app.*` → về `websiteOrigin()`.

### 4.3 Nghiệm thu Bước 1 (Playwright, ghi kết quả thật)
Thử bằng các tên miền dev trên Vite đang chạy:
- `http://app.localhost:5174/` chưa đăng nhập → `/login`; đã đăng nhập (đăng nhập thật bằng form) → `/app`.
- `http://app.localhost:5174/` không bao giờ hiện landing.
- Chế độ marketing dev: chạy thêm một lần với `VITE_APP_SURFACE=marketing` hoặc đặt tạm `tenantPortalUrl: 'http://app.localhost:5174'` trong `public/runtime-config.js` (nhớ **trả lại `''`** sau khi thử):
  - `http://localhost:5174/` → landing; nút Đăng nhập/Đăng ký trỏ `http://app.localhost:5174/login|/register`.
  - `http://localhost:5174/login`, `/app/health`, `/verify-email#token=abc` → chuyển sang `app.localhost:5174` cùng đường, `#token=abc` còn nguyên.
- `http://localhost:5174/` (không cấu hình) → như cũ: landing, `/login`, `/app` đều chạy.
- `http://admin.localhost:5174/login` → như cũ.
- Không lỗi `pageerror`; `tsc`, `eslint`, `i18n:check` đạt. Chụp ảnh landing và trang đăng nhập ở 1728×996.

## 5. Bước 2: đổi phiên an toàn (trên `app.*`)

### 5.1 Một thủ tục đổi phiên duy nhất (`src/contexts/AuthContext.tsx`)
- Thêm hàm nội bộ `endSession({ revoke: boolean })`:
  1. Nếu còn token và `revoke`: gọi `logoutSession()` (thu hồi refresh token trên server), bỏ qua lỗi mạng.
  2. `clearAuthSession()` (`src/api/apiClient.ts`), `localStorage.removeItem('sc_farm_id')` (khoá ở `src/contexts/FarmSessionContext.tsx`), `queryClient.clear()` (`src/api/queryClient.ts`), `clearAllDrafts()` (`src/utils/drafts.ts`), `forgetPhotos()` (`src/api/imageLine.ts`), `setApiUser(null)`.
- `login`, `loginPasskey`, `confirmEmail`: nếu **đang có phiên** thì chạy `endSession({revoke:true})` **trước** khi `ownerSession(...)` lưu phiên mới. `logout` dùng chung `endSession`.
- Kiểm tra `FarmSessionContext` không giữ farm cũ trong state sau khi `sc_farm_id` bị xoá (reset khi user đổi).

### 5.2 Màn hỏi khi mở link email lúc đang đăng nhập
- `src/modules/auth/pages/VerifyEmailPage.tsx`: lấy token như cũ (`takeHashToken`), **chờ `isLoading` của auth xong**. Nếu `isAuthenticated`:
  - **Không gọi** `confirmEmail` ngay. Hiện thẻ trong `LinkPageShell`: tiêu đề "Bạn đang đăng nhập bằng tài khoản khác", dòng tên + email của A (`apiUser.displayName`, `apiUser.email`), giải thích "Tiếp tục sẽ đăng xuất tài khoản này và vào tài khoản mới."; nút chính **"Đăng xuất và tiếp tục"** → `confirmEmail(token)` (đã tự `endSession`) rồi `/app`; nút phụ **"Ở lại tài khoản này"** → `/app`, token **không bị dùng**.
  - Lưu ý: `takeHashToken` xoá `#token` khỏi URL; giữ token trong state để nút "tiếp tục" dùng được; chọn "ở lại" thì link trong email vẫn còn hiệu lực (24 giờ, dùng một lần).
  - Chưa đăng nhập → chạy như hiện tại.
- `src/modules/auth/pages/ResetPasswordPage.tsx`: sau khi đặt mật khẩu mới thành công, nếu đang đăng nhập (tài khoản khác hoặc chính nó), thay vì `Link` sang `/login` (bị `GuestRoute` đẩy vào app của A): hiện "Đã đặt mật khẩu mới" + hai nút **"Về tài khoản đang dùng"** (`/app`) và **"Đăng nhập tài khoản vừa đổi"** (`logout()` rồi `/login`). Chưa đăng nhập → như hiện tại.
- Chuỗi mới qua Lingui, điền tiếng Anh.

### 5.3 Đồng bộ giữa các tab
- Trong `AuthProvider`: `window.addEventListener('storage', e => ...)` cho khoá token (`TOKEN_KEY` trong `apiClient.ts`, hiện là `sc_token`) — chỉ áp dụng `localStorage` (phiên "không ghi nhớ" nằm ở `sessionStorage` vốn riêng từng tab):
  - Token bị xoá → dọn state cục bộ (không gọi server) và về `/login`.
  - Token đổi sang giá trị khác → `queryClient.clear()` rồi `window.location.reload()`; sau khi tải lại hiện thông báo ngắn "Phiên đã chuyển sang tài khoản khác" (dùng `sessionStorage` một cờ để hiện 1 lần, theo kiểu thông báo sẵn có của app).
- Dọn listener khi unmount.

### 5.4 Nghiệm thu Bước 2 (luồng thật)
**Hỏi người dùng trước** khi tạo tài khoản thử trên DB dev (ví dụ trang trại "Trại thử phiên"). Được đồng ý thì:
1. Đăng nhập `demo.owner` trên `app.localhost:5174`, mở tab thứ hai `/app/health`.
2. Đăng ký tài khoản B qua form `/register` trong một context trình duyệt khác; lấy link xác thực thật từ email dev.
3. Mở link trong context đang là A:
   - Thấy màn hỏi; chọn "Ở lại" → vẫn là A (`GET /api/v1/auth/me` trả A), `sc_token` không đổi.
   - Mở lại link, chọn "Đăng xuất và tiếp tục" → vào `/app` của B; refresh token cũ của A bị thu hồi (thử gọi refresh bằng token cũ phải thất bại); `sc_farm_id` không còn là trại của A; không có request API nào mang `X-Farm-Id` của A sau khi đổi.
   - Tab thứ hai tự tải lại sang B.
4. Đăng xuất ở một tab → tab kia về `/login`.
5. Đặt lại mật khẩu khi đang đăng nhập → thấy hai nút như mục 5.2.
Ghi rõ kết quả từng bước; bước nào không làm được thì nói lý do.

## 6. Bước 3 (KHÔNG làm, chỉ để biết)
Chuyển phiên web sang cookie httpOnly theo "cách A": gateway mở `/api/v1/` cho `app.*` và `admin.*` (vai trò mới `portal`, giữ nguyên luật `api.*` chỉ là API), backend cấp/đọc cookie `HttpOnly; Secure; SameSite=Strict` + chống CSRF, mobile giữ Bearer. Bước 2 tạo `endSession` làm chỗ duy nhất quản lý phiên để bước này chỉ phải sửa một chỗ.

## 7. Báo cáo cuối (gửi người dùng, tiếng Việt)
- Danh sách file đã sửa (link tương đối), kết quả `tsc`/`eslint`/`i18n:check`, kết quả từng mục nghiệm thu (đạt/không đạt + lý do), ảnh chụp đã lưu ở đâu.
- Đề xuất cho Hiệp nếu có (ví dụ `17-render-runtime-config.sh` chưa điền `tenantPortalUrl`/`websiteUrl`).
- Nhắc việc treo không thuộc kế hoạch: 5 migration V132, V206–V209 bị sửa trên `main` làm lệch checksum Flyway với DB dev (core build từ `main` sẽ không khởi động trên DB cũ) — đã báo, chưa xử lý.
