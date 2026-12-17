# Tài Liệu Kiến Trúc — SmartCattle Mobile Field

Tài liệu này mô tả chi tiết kiến trúc hệ thống, ranh giới trách nhiệm, luồng dữ liệu và quy chuẩn kỹ thuật của ứng dụng di động `apps/mobile-field/`.

---

## 1. Phạm Vi và Vai Trò của Ứng Dụng

### 1.1. Đối Tượng Sử Dụng

- **Nhân viên hiện trường (Field Workers):** Đây là nhóm người dùng duy nhất của ứng dụng này. Các tác vụ chính bao gồm:
  - Xem ca làm việc, tiếp nhận và báo cáo tiến độ nhiệm vụ trong ngày (cho ăn, vệ sinh, tiêm phòng).
  - Quét mã QR để kích hoạt thiết bị lần đầu.
  - Chụp ảnh tổn thương da bò để AI tầm soát bệnh Viêm da nổi cục (Lumpy Skin Disease - LSD).
  - Tra cứu nhanh thông tin đàn bò theo từng chuồng.
  - Gửi vé sự cố hiện trường (hư hỏng chuồng trại, thiếu vật tư, bò ốm đột xuất).
  - Lưu trữ và đồng bộ dữ liệu ngoại tuyến khi làm việc tại khu vực sóng yếu.

### 1.2. Phân Định với Các Ứng Dụng Khác

- **Superadmin và Chủ trang trại (Farm Owners):** Sử dụng hệ thống Web Admin (`apps/web-admin/`) để quản trị đàn bò, phê duyệt thành viên, phân quyền, cấu hình hệ thống và xem báo cáo tài chính/vận hành tổng quát.
- **Không đưa màn hình hoặc logic quản trị cấp cao vào ứng dụng này.** Ứng dụng di động được tinh gọn tối đa nhằm phục vụ thao tác một tay, độ tương phản cao, hoạt động ổn định ngoài thực địa.

### 1.3. Thẩm Quyền Xác Thực và Phạm Vi Trang Trại

- **Backend là nơi duy nhất có thẩm quyền xác thực quyền hạn và phạm vi trang trại.**
- Dữ liệu gửi từ ứng dụng — bao gồm header `X-Farm-Id`, các tham số `farmId` trong query hoặc thông tin profile cục bộ — chỉ đóng vai trò là ngữ cảnh làm việc được client yêu cầu.
- Việc gửi kèm `farmId` không chứng minh người dùng có quyền thao tác trên trang trại đó. Backend luôn thực hiện kiểm tra đa người thuê (multi-tenant check) dựa trên JWT token được ký bởi server.

---

## 2. Phiên Bản và Nền Tảng

### 2.1. Ngăn Xếp Công Nghệ (Tech Stack) Xác Định Từ Mã Nguồn

- **Expo / React Native:** Expo Router (`expo-router/entry`), React và TypeScript strict. Xem [package.json](../package.json) để biết dải phiên bản và [pnpm-lock.yaml](../../../pnpm-lock.yaml) để đối chiếu phiên bản đã khóa.
- **Dữ liệu & lưu trữ:** `@tanstack/react-query` (cache, truy vấn), `expo-sqlite` (dữ liệu ngoại tuyến, hàng đợi chờ gửi), `expo-secure-store` (token)
- **Package Manager:** `pnpm` (quản lý qua monorepo với lockfile `pnpm-lock.yaml` ở thư mục gốc)

### 2.2. Phân Biệt Quy Ước Expo Router và Quy Ước Dự Án

- **Quy ước bắt buộc của Expo Router:**
  - Thư mục `src/app/` là root directory cho hệ thống định tuyến dựa trên tập tin (file-based routing). Mọi tập tin `.tsx` nằm trong `src/app/` (trừ `_layout.tsx`, `+not-found.tsx`) đều được ánh xạ thành một URL route trong ứng dụng.
- **Quy ước kiến trúc của dự án SmartCattle:**
  - Các thư mục `api/`, `features/`, `components/`, `providers/`, `constants/`, `hooks/`, `lib/`, `sync/`, `i18n/`, `utils/` và `types/` là **quy ước tổ chức mã nguồn nội bộ do dự án tự quy định**, hoàn toàn không phải yêu cầu cấu trúc của Expo.
  - Expo Router không quét các thư mục nằm ngoài `src/app/`, cho phép nhóm mã nguồn nghiệp vụ tự do mà không sợ bị biến thành route ngoài ý muốn.

---

## 3. Cây Thư Mục Thực Tế

Cấu trúc thư mục thực tế đang tồn tại trong `apps/mobile-field/`:

```
apps/mobile-field/
├── assets/                     # Tài nguyên tĩnh: icon, hình minh họa onboarding, hình nền ca làm
├── app.json                    # Cấu hình runtime của Expo (scheme, plugins camera, secure-store, font)
├── package.json                # Khai báo thư viện và scripts kiểm tra
├── tsconfig.json               # Cấu hình compiler TypeScript và path alias @/* -> ./src/*
├── AGENTS.md                   # Chỉ dẫn ngắn hạn cho AI coding agent
├── docs/
│   └── architecture.md         # Tài liệu kiến trúc này
└── src/
    ├── app/                    # Định tuyến (Routing) - Chỉ chứa Route & Layout của Expo Router
    │   ├── _layout.tsx         # Root layout: nạp font, gắn AppProviders, thiết lập Stack
    │   ├── index.tsx           # Entry điều hướng: kiểm tra phiên -> login / intro / ready / home
    │   ├── +not-found.tsx      # Route hiển thị màn hình 404 fallback
    │   ├── (auth)/             # Route group xác thực người dùng
    │   │   ├── _layout.tsx     # Layout Stack cho nhóm auth
    │   │   ├── login.tsx       # Màn hình đăng nhập tài khoản/mật khẩu & sinh trắc học
    │   │   ├── activate.tsx    # Màn hình quét QR / nhập mã kích hoạt 8 ký tự
    │   │   └── set-password.tsx# Màn hình thiết lập mật khẩu mới
    │   ├── (onboarding)/       # Route group hướng dẫn nhân viên mới
    │   │   ├── intro.tsx       # Màn hình 3 slide giới thiệu sứ mệnh SmartCattle
    │   │   └── welcome.tsx     # Màn hình chào mừng sẵn sàng nhận việc
    │   └── (app)/              # Route group chính dành cho người dùng đã đăng nhập
    │       ├── _layout.tsx     # Bảo vệ phiên đăng nhập (chuyển hướng về login nếu chưa có session)
    │       ├── ready.tsx       # Màn hình đồng bộ dữ liệu ban đầu trước khi vào ca
    │       └── (tabs)/         # Mọi màn hình sau đăng nhập, dùng chung thanh trên + TabBar
    │           ├── _layout.tsx # Cấu hình thanh TabBar tùy biến
    │           ├── home.tsx    # Tab Việc hôm nay (cung giờ làm, việc tiếp theo)
    │           ├── month.tsx   # Lịch tháng của nhân viên
    │           ├── history.tsx # Lịch sử việc đã làm
    │           ├── task/[id].tsx     # Chi tiết một việc (bước, bằng chứng, nộp)
    │           ├── run/[id].tsx      # Làm việc nhiều con: con hiện tại + danh sách Còn/Xong/Không thấy
    │           ├── readings/   # Cập nhật thông số (index: danh sách, [id]: một lượt đo)
    │           ├── intake/[id].tsx   # Nhập bò: ghi từng con + quét da AI
    │           ├── herd.tsx    # Tab Bò (theo chuồng)
    │           ├── cow/[id].tsx      # Thẻ một con: sức khoẻ, số đo, lịch sử
    │           ├── act.tsx     # Nút +: chọn việc cho con/chuồng (Làm ngay · Xin trước)
    │           ├── ask.tsx     # Xin trước: chuyển chuồng, cách ly, vật tư (field request)
    │           ├── self.tsx    # Tự báo việc đã làm
    │           ├── report/[id].tsx   # Báo bất thường
    │           ├── bell.tsx    # Chuông: thông báo + yêu cầu của tôi
    │           ├── scan.tsx    # Tab Nhận diện AI: chụp & phân tích bệnh da bò
    │           ├── support.tsx # Tab Hỗ trợ (danh sách vé)
    │           ├── support/    # new.tsx (tạo vé), [id].tsx (chi tiết), history.tsx (đã giải quyết)
    │           └── me.tsx      # Tab Tôi (hồ sơ, cài đặt, đăng xuất)
    │
    ├── api/                    # Tầng giao tiếp mạng HTTP Backend tập trung
    │   ├── client.ts           # HTTP client duy nhất (fetch, silent refresh queue, token, X-Farm-Id)
    │   ├── errors.ts           # Định nghĩa ApiError, SessionEndedError
    │   ├── index.ts            # Public export của tầng API
    │   ├── auth.api.ts         # Endpoint đăng nhập, refresh, kích hoạt mã tài khoản
    │   ├── cattle.api.ts       # Endpoint danh sách bò, chi tiết cá thể
    │   ├── tasks.api.ts        # Endpoint danh sách nhiệm vụ ca làm, bắt đầu, cập nhật, hoàn thành
    │   ├── support.api.ts      # Endpoint tạo vé, danh sách vé, gửi tin nhắn, đính kèm ảnh
    │   ├── scan.api.ts         # Endpoint chẩn đoán hình ảnh da bò
    │   ├── sync.api.ts         # Endpoint đồng bộ trạng thái ban đầu
    │   ├── notifications.api.ts# Endpoint hộp thông báo, đánh dấu đã đọc
    │   ├── requests.api.ts     # Endpoint yêu cầu hiện trường (xin trước)
    │   ├── acceptance.api.ts   # Spec việc, bằng chứng, từng con (targets), nộp việc, liên kết việc
    │   ├── readings.api.ts     # Cập nhật thông số (nhiệt, cân, tình trạng, quét da)
    │   ├── intake.api.ts       # Nhập bò
    │   ├── health.api.ts       # Báo bất thường, triage
    │   ├── farm.api.ts         # Thông tin trại, lịch làm việc
    │   ├── push.api.ts         # Đăng ký thông báo đẩy
    │   └── agent.api.ts        # Trợ lý AI: hội thoại, hỏi, soạn bản ghi, xác nhận/ghi (docs/api/openapi-agent-v1.yaml)
    │
    ├── features/               # Các module nghiệp vụ tự đóng gói (Feature-Driven)
    │   ├── auth/               # Nghiệp vụ xác thực: Login, Activate, SetPassword, Ready, SessionProvider
    │   ├── tasks/              # Nghiệp vụ nhiệm vụ: HomeScreen, SolarShiftArc, UpcomingTaskList, useWorkTasks
    │   ├── evidence/           # Camera và tải ảnh minh chứng dùng chung cho nhiệm vụ và báo cáo
    │   ├── cattle/             # Nghiệp vụ đàn bò: CattleScreen (theo chuồng), CowScreen, BarnCard, CowRow, useBarnHerd
    │   ├── act/                # Nút +: PickWorkScreen, danh mục việc (utils/actions)
    │   ├── requests/           # Xin trước: AskScreen, MyRequests (POST/GET /field-requests)
    │   ├── notifications/      # Chuông: BellScreen, useUnreadCount (GET /notifications)
    │   ├── health/             # Báo bất thường: ReportScreen, SignPicker, triage, plan (health record + cân)
    │   ├── scan/               # Nghiệp vụ chẩn đoán: ScanScreen, useScanWorkflow, CowPicker, ResultCard
    │   ├── support/            # Nghiệp vụ vé hỗ trợ: SupportListScreen, TicketCard, CircularStepTimeline
    │   ├── assistant/          # Trợ lý AI: AssistantSheet mở từ vòng tròn đầu bò ở Việc hôm nay
    │   ├── profile/            # Nghiệp vụ cá nhân: ProfileScreen, ProfileHeaderCard, ProfilePoints
    │   └── onboarding/         # Nghiệp vụ hướng dẫn: OnboardingScreen, WelcomeScreen
    │
    ├── components/
    │   └── ui/                 # Thư viện UI nguyên tử dùng chung (PrimaryButton, Card, TextField, TabBar...)
    ├── hooks/                  # Custom hooks dùng chung xuyên module (useAuth, useKeyboardScroll)
    ├── providers/              # Root Container tổng hợp Provider (SafeArea, QueryClient, Session, I18n,
    │                           #   OfflineData: dữ liệu ngoại tuyến theo người dùng, OutboxRunner: tự gửi hàng đợi)
    ├── config/                 # Cấu hình runtime (API_URL từ biến môi trường EXPO_PUBLIC_API_URL)
    ├── constants/              # Nguồn chuẩn của bảng màu, fonts và typography
    ├── theme/                  # Responsive và các đường import tương thích cho token
    ├── utils/                  # Motion, xử lý ảnh, định dạng và adapter tương thích
    ├── types/                  # Khai báo TypeScript toàn cục và định nghĩa môi trường Expo
    ├── lib/                    # Boot, device, invariants, timeout và quy ước bộ ảnh skinSetSlots
    ├── sync/                   # Làm việc khi mất mạng — chỉ dùng qua sync/index.ts
    │   ├── storage/            # Nơi lưu trên máy: offlineDb.ts (SQLite), offlineDb.web.ts (localStorage), types.ts
    │   ├── snapshot/           # Tải toàn trại lần đầu: api, localStore, useFirstSync
    │   ├── outbox/             # Hàng đợi thao tác chờ gửi: outbox, outboxStore, useOutbox
    │   ├── cache/              # Lưu dữ liệu màn hình xuống máy: offlineCache
    │   └── network/            # Trạng thái có/mất mạng (onlineManager): connectivity
    ├── i18n/                   # Đa ngôn ngữ (Tiếng Việt mặc định, Tiếng Anh)
    └── __tests__/              # Node test runner: logic nghiệp vụ và ranh giới module
```

---

## 4. Luồng Dữ Liệu và Ranh Giới Phụ Thuộc

### 4.1. Luồng Dữ Liệu Chuẩn (Top-Down Flow)

Mọi luồng dữ liệu trong ứng dụng tuân thủ theo chuỗi đơn hướng:

$$\text{Route (src/app/)} \longrightarrow \text{Screen / Hook (src/features/)} \longrightarrow \text{Domain Endpoint (src/api/)} \longrightarrow \text{HTTP Client (src/api/client.ts)} \longrightarrow \text{Backend REST API}$$

1. **Route (`src/app/`):** File định tuyến chỉ thực hiện nhiệm vụ đón nhận tham số URL (query/slug), kết nối Layout và mount Component Màn hình từ `features/`. Không lưu trữ state nghiệp vụ hay gọi API trực tiếp trong route.
2. **Screen & Hook (`src/features/`):** Screen lắp ráp giao diện từ các UI component; state và mutation được điều phối thông qua custom hooks (sử dụng `@tanstack/react-query`).
3. **Domain Endpoint (`src/api/*.api.ts`):** Nhận tham số từ hook, cấu hình URL, tham số query, payload body, và gọi client mạng.
4. **HTTP Client (`src/api/client.ts`):** Trạm kiểm soát mạng duy nhất; tự động đính kèm Access Token, xử lý refresh token tự động nếu gặp lỗi `401`, đính kèm header `X-Farm-Id` và chuẩn hóa lỗi thành `ApiError`.

### 4.2. Phân Định Trách Nhiệm: HTTP Client vs. API Endpoints

- **HTTP Client (`src/api/client.ts`):**
  - Đảm nhận toàn bộ hạ tầng mạng cấp thấp (transport level).
  - Quản lý cơ chế Silent Token Refresh có hàng đợi (`failedQueue`) để ngăn chặn tình trạng bắn nhiều request refresh đồng thời khi nhiều API cùng hết hạn token.
  - Phân loại hình thức gửi: JSON (`body`), Đa phần (`form` - multipart/form-data cho hình ảnh camera), hoặc Nhị phân thô (`raw` - Blob cho PUT attachment S3).
  - Ném lỗi thống nhất: `ApiError` chứa mã HTTP và mã lỗi nghiệp vụ, hoặc `SessionEndedError` khi phiên đăng nhập hết hiệu lực hoàn toàn.
- **API Endpoints (`src/api/*.api.ts`):**
  - Được chia theo domain nghiệp vụ (`auth.api.ts`, `cattle.api.ts`, `tasks.api.ts`, `support.api.ts`, `scan.api.ts`, `sync.api.ts`).
  - Định nghĩa hợp đồng DTOs (Data Transfer Objects) của backend.
  - Tuyệt đối không chứa logic giao diện hay logic can thiệp token storage.

### 4.3. Quy Ước Barrel `index.ts` và Ranh Giới Module

- **Public API của Feature (`src/features/<feature>/index.ts`):**
  - Là cổng xuất công khai duy nhất của feature khi có nhu cầu sử dụng từ bên ngoài (`src/app/`, feature khác hoặc provider).
  - Chỉ re-export các màn hình cần thiết cho Expo Router (ví dụ `export { CattleScreen } from './screens/CattleScreen'`) và các kiểu dữ liệu hoặc hooks mà bên ngoài thực sự cần dùng.
  - **Không dùng wildcard `export *`:** Phải dùng named export tường minh để kiểm soát những gì được phơi bày ra ngoài và tránh bỏ sót default export.
- **Nhập dữ liệu nội bộ (Intra-feature imports):**
  - Các file trong cùng một feature **luôn import thẳng trực tiếp từ file** (ví dụ `import { CattleCard } from '../components/CattleCard'`).
  - Không import vòng qua `index.ts` của chính feature đó để loại trừ nguy cơ Circular Dependency.
  - Không tạo các barrel `index.ts` trung gian cho các thư mục con `components/`, `hooks/`, `utils/` nếu không có nhu cầu thực tế.
- **Ranh giới Shared UI (`src/components/ui/`):**
  - Thư viện UI dùng chung phải **hoàn toàn độc lập**, không phụ thuộc và không được phép import bất kỳ symbol nào từ `features/`.
- **Ranh giới cưỡng chế:**
  - [moduleBoundaries.test.ts](../src/__tests__/moduleBoundaries.test.ts) kiểm tra import giữa route, feature và UI dùng chung. Feature dùng trực tiếp `@/providers/LaunchTransition` thay vì nạp lại `AppProviders` qua `@/providers`.
  - Mã mới dùng `lib/invariants.ts` và `lib/timeout.ts` (promise, thời gian chờ, giá trị dự phòng, nhãn). `utils/timeout.ts` chỉ giữ chữ ký cũ (nhãn trước, mặc định 1.800 ms).
  - `tasks` và `health` dùng chung số ảnh cận cảnh và các góc chụp trong `lib/skinSetSlots.ts`. Kiểu bản nháp được xuất qua `@/features/health`; không nạp màn hình khi chạy logic thuần trên Node.
  - Route `scan.tsx` truyền `keepScan` của `health` vào `ScanScreen`. Nhờ vậy, `health` có thể dùng tiện ích của `scan` mà không tạo vòng import khi chạy. [importCycles.test.ts](../src/__tests__/importCycles.test.ts) kiểm tra các import và re-export tĩnh trong `src/`, bỏ qua phụ thuộc chỉ dùng cho kiểu dữ liệu.

### 4.4. Làm Việc Khi Mất Mạng (`src/sync/`)

- **Lưu trữ (`storage/`):** điện thoại dùng SQLite (`expo-sqlite`, file `smartcattle-offline.db`) với hai bảng: `kv` (hàng đợi chờ gửi) và `query_cache(owner, hash)` (dữ liệu màn hình). Bản web thử nghiệm dùng localStorage với cùng giao diện; Metro chọn `offlineDb.web.ts` cho web.
- **Dữ liệu màn hình (`cache/`):** mỗi câu trả lời của React Query được ghi xuống máy theo người đăng nhập (gộp ghi, giữ 7 ngày; bỏ qua token và dữ liệu Map/Set/Date). Màn hình mở khi chưa có dữ liệu trong bộ nhớ sẽ nhận bản đã lưu kèm thời điểm đọc, có mạng thì tự tải lại. Việc hôm nay tải trước danh sách bò của các việc còn mở.
- **Hàng đợi (`outbox/`):** bắt đầu việc, ghi từng con, nộp việc, gửi yêu cầu. Mỗi mục giữ nguyên `Idempotency-Key`, gửi theo thứ tự, chỉ gửi dưới phiên của chính người đã làm.
- **Mạng (`network/`):** lệnh gọi không có trả lời (status 0) đánh dấu mất mạng; truy vấn tạm dừng thay vì báo lỗi; cứ 15 giây thử lại server. Có mạng lại thì hàng đợi được gửi ngay.
- **Phiên:** access token, refresh token và hồ sơ (`smartcattle_profile`) nằm trong SecureStore (Keychain/Keystore). Đã đăng nhập thì mở app không cần mạng; chưa từng đăng nhập hoặc đã đăng xuất thì phải có mạng. `api/client.ts` chỉ đăng xuất khi server từ chối refresh token; refresh không có trả lời (mất mạng, 5xx, 429) giữ phiên và coi như mất mạng.
- **Tách theo tài khoản + trại:** dữ liệu màn hình và hàng đợi gắn khoá `userId:farmId`; trại khác (kể cả của cùng người) không thấy.
- **Có mạng lại:** `ensureFreshSession()` làm mới phiên trước (token hết hạn hoặc sắp hết trong 30 s), rồi mới gửi hàng đợi; dùng chung một lần refresh với `fetchWithAuth`. Access token hết hạn khi offline không làm mất thao tác.
- **Bị thu hồi quyền khi offline:** máy không biết cho tới khi có mạng. Khi đó server kiểm lại quyền và từ chối thao tác (không ghi gì). Lệnh gọi trại nhận 403 → app hỏi `GET /auth/me`; trại không còn ACTIVE → kết thúc phiên trên máy và xoá dữ liệu trại (refresh vẫn thành công vì tài khoản chung không bị khoá, nên không thể chỉ dựa vào refresh).
- **Đăng xuất:** xoá dữ liệu màn hình đã lưu trên máy; hàng đợi của người đó được giữ, gửi khi chính họ đăng nhập lại.
- **Phụ thuộc trong `sync/`:** `storage/` không phụ thuộc thư mục nào khác; `cache/`, `outbox/`, `snapshot/` dùng kiểu của `storage/types.ts`; `network/` dùng `outbox/`.

- **Trợ lý AI không xếp hàng:** câu hỏi không được đưa vào outbox. Nếu Trợ lý mở một màn nghiệp vụ, thao tác tại màn đó tuân theo cơ chế đồng bộ riêng của màn.

- **Tùy chọn thông báo:** tab Tôi chỉ cho bật/tắt kênh PUSH của thành viên tại trại đang chọn. App đọc cấu hình hiện tại trước khi lưu và không chỉnh các loại thông báo, hộp thư trong app, email hay giờ yên lặng. Đăng ký thiết bị, cấp quyền trên Android/iOS và làm mới token không còn tự thêm PUSH. Đổi tùy chọn cần có mạng, không đưa vào outbox.

### 4.5. Trợ Lý AI Cho Nhân Viên (`features/assistant/`)

- Mở từ nút **Trợ lý AI** trên thanh đầu màn **Việc** hoặc nút nổi trên các màn tra cứu được hỗ trợ. Lời chào trên màn Việc là lời nhắc của ca.
- **Hỏi:** gửi câu tra cứu hoặc xin tư vấn qua API hội thoại; backend kiểm tra quyền nhân viên và phạm vi trại.
- **Thao tác:** ứng dụng có thể mở màn hiện có để nhập số liệu, xin vật tư, báo việc hoặc nhận diện. Nếu có nhiều việc cùng loại, nhân viên chọn trong danh sách. Bấm thẻ chỉ điều hướng, không gửi phiếu, không ghi sổ và không duyệt thay người dùng.
- Câu hỏi gửi lên server có `Idempotency-Key`. Khi gửi lại sau lỗi tạm thời, app giữ khóa cũ; nếu lỗi yêu cầu lượt mới, app tạo khóa mới.
- Khi mở lại, app có thể dùng hội thoại gần nhất được cập nhật trong ngày. Các thẻ mở màn nghiệp vụ được giữ cục bộ trong phiên chạy ứng dụng.

### 4.6. Phân Định DTOs và UI Types

- **Backend DTOs:** Đặt tại `src/api/*.api.ts` (ví dụ `WorkTask`, `CattleSummary`, `TicketDetail`). Đại diện chính xác cho cấu trúc dữ liệu JSON từ máy chủ Spring Boot/FastAPI.
- **UI Types / View Models:** Đặt tại `src/features/<feature>/types/index.ts` (ví dụ `ActiveShiftTask`, `CattleStats`, `TimelineShiftItem`). Đại diện cho dữ liệu sau khi đã được biến đổi, tính toán để phù hợp với giao diện di động.
- Tránh tạo các type trùng lặp: UI types nên kế thừa hoặc mở rộng trực tiếp từ API DTOs.

---

## 5. Hướng Dẫn Thêm Hoặc Sửa Feature

Khi cần thêm tính năng mới hoặc chỉnh sửa tính năng có sẵn, thực hiện theo thứ tự các bước sau (lấy ví dụ thực tế dựa trên tính năng `cattle`):

### Bước 1: Khai báo API Endpoint & DTO (nếu có tương tác Backend)

Mở hoặc tạo mới file tại `src/api/<feature>.api.ts`.
Dùng lại `listActiveCattle(farmId)` trong `src/api/cattle.api.ts` để lấy toàn bộ bò đang hoạt động theo từng trang (tối đa 50 con/trang).

### Bước 2: Xây dựng Module trong `src/features/<feature>/`

Chỉ tạo các thư mục con thực sự cần thiết, không tạo thư mục rỗng:

1. **Types (`types/index.ts`):** Khai báo các type phục vụ UI nếu cần.
2. **Hook (`hooks/use<Feature>.ts`):** Tạo React Query hook để quản lý caching và data fetching.
   ```ts
   // src/features/cattle/hooks/useCattleList.ts
   import { useQuery } from '@tanstack/react-query';
   import { useProfile } from '@/hooks/useAuth';
   import { listActiveCattle } from '@/api/cattle.api';

   export function useCattleList() {
     const { farmId } = useProfile();
     return useQuery({
       queryKey: ['cattle-list', farmId],
       queryFn: () => listActiveCattle(farmId),
     });
   }
   ```
3. **Components (`components/`):** Tách nhỏ các UI components nếu màn hình phức tạp.
4. **Screen (`screens/<Feature>Screen.tsx`):** Lắp ghép giao diện hoàn chỉnh.
5. **Public API (`index.ts`):** Xuất màn hình và các kiểu dữ liệu công khai:
   ```ts
   // src/features/cattle/index.ts
   export { CattleScreen } from './screens/CattleScreen';
   export type { CattleSummary } from './types';
   ```

### Bước 3: Đấu Nối Route trong `src/app/`

Tạo hoặc cập nhật route trong `src/app/` tương ứng với vị trí trong luồng điều hướng:

```tsx
// src/app/(app)/(tabs)/herd.tsx
import { CattleScreen } from '@/features/cattle';

export default function HerdRoute() {
  return <CattleScreen />;
}
```

---

## 6. Kiểm Tra và Các Giới Hạn Kỹ Thuật

### 6.1. Các Lệnh Kiểm Tra Thực Tế Có Sẵn

Dự án được cấu hình các bộ kiểm tra sau trong `apps/mobile-field/package.json`:

| Lệnh                                                             | Công cụ                                 | Mục đích kiểm tra                                                         |
| :--------------------------------------------------------------- | :-------------------------------------- | :------------------------------------------------------------------------ |
| `pnpm --filter mobile-field typecheck`                           | `tsc --noEmit`                          | Kiểm tra tính đúng đắn của kiểu dữ liệu TypeScript trên toàn bộ codebase. |
| `pnpm --filter mobile-field lint`                                | `expo lint` (ESLint 9)                  | Kiểm tra quy chuẩn cú pháp, cảnh báo React Hooks và style code.           |
| `pnpm --filter mobile-field test`                                | `node --test 'src/__tests__/*.test.ts'` | Kiểm thử logic nghiệp vụ, tiện ích và ranh giới module.                   |
| `pnpm --filter mobile-field exec expo export --platform web`     | Metro Bundler (Web)                     | Xác minh đóng gói bundle tĩnh và tương thích định tuyến Web.              |
| `pnpm --filter mobile-field exec expo export --platform ios`     | Metro Bundler (iOS)                     | Xác minh đóng gói JS bundle thành Hermes Bytecode cho iOS (`.hbc`).       |
| `pnpm --filter mobile-field exec expo export --platform android` | Metro Bundler (Android)                 | Xác minh đóng gói JS bundle thành Hermes Bytecode cho Android (`.hbc`).   |

### 6.2. Phân Biệt Các Cấp Độ Kiểm Chứng và Giới Hạn

- **Kiểm tra Tĩnh (Static Checks - TypeScript, Lint):**
  - Xác nhận mã nguồn không vi phạm quy tắc kiểu và quy chuẩn cú pháp.
  - _Giới hạn:_ Không phát hiện được lỗi logic lúc runtime hoặc crash do dữ liệu API trả về sai lệch hợp đồng.
- **Kiểm tra Đóng Gói (Expo Export / Metro Bundling):**
  - Xác nhận toàn bộ đồ thị import (import graph) được phân giải thành công, không có đường dẫn import bị gãy và Metro biên dịch được Hermes bytecode.
  - _Giới hạn:_ **Việc đóng gói JS bundle thành công KHÔNG đồng nghĩa với việc ứng dụng hoạt động bình thường trên thiết bị vật lý.**
- **Kiểm tra Môi Trường Native Thực Tế (Native Runtime - Simulator / Thiết bị thật):**
  - Đây là cấp độ kiểm chứng duy nhất xác nhận được:
    - Quyền truy cập phần cứng: Camera vật lý để quét mã QR và chụp ảnh tổn thương da bò (`expo-camera`).
    - Cảm biến sinh trắc học: Vân tay / FaceID trên thiết bị thật (`expo-local-authentication`).
    - Bộ nhớ mã hóa phần cứng an toàn: `expo-secure-store` (Keychain trên iOS, Keystore trên Android).
    - Hiệu năng khung hình thực tế khi dựng các chuyển động mượt mà (React Native Reanimated).
  - AI coding agent và nhà phát triển không được tuyên bố ứng dụng đã "chạy hoàn hảo trên thiết bị" nếu chỉ mới chạy các lệnh kiểm tra export bundle.
