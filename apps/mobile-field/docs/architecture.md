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
- **Expo SDK:** `~58.0.19`
- **Expo Router:** `~58.0.26` (Entry point: `expo-router/entry`)
- **React Native:** `0.88.0`
- **React:** `19.3.0`
- **TypeScript:** `~6.0.3` (chế độ `strict: true`, không emit code: `noEmit: true`)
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
    │   ├── dev.tsx             # Route màn hình Dev Console (chẩn đoán token, switch server)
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
    │       ├── cow/[id].tsx    # Thẻ một con (modal): điểm sức khoẻ, số đo, lịch sử, nút Làm việc
    │       ├── act.tsx         # Nút +: chọn việc cho con/chuồng (Làm ngay · Xin trước)
    │       ├── ask.tsx         # Xin trước: xin chuyển chuồng, cách ly, vật tư (field request)
    │       ├── bell.tsx        # Chuông: thông báo + yêu cầu của tôi
    │       ├── report/[id].tsx # Báo bất thường / Đo nhiệt, cân (mode)
    │       ├── scan.tsx        # Màn hình chụp & phân tích bệnh da bò qua camera
    │       ├── support/        # Các route vé hỗ trợ
    │       │   ├── new.tsx     # Tạo vé sự cố mới kèm ảnh chụp
    │       │   ├── [id].tsx    # Chi tiết vé sự cố và trao đổi
    │       │   └── history.tsx # Lịch sử các vé đã giải quyết
    │       └── (tabs)/         # Bottom Tab Navigator gồm 5 tab chính
    │           ├── _layout.tsx # Cấu hình thanh TabBar tùy biến
    │           ├── home.tsx    # Tab Việc hôm nay (Dashboard ca làm & timeline)
    │           ├── herd.tsx    # Tab Đàn bò (Danh sách & bộ lọc chuồng)
    │           ├── support.tsx # Tab Hỗ trợ (Danh sách vé đang xử lý)
    │           └── me.tsx      # Tab Cá nhân (Hồ sơ nhân viên & cài đặt)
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
    │   └── requests.api.ts     # Endpoint yêu cầu hiện trường (xin trước)
    │
    ├── features/               # Các module nghiệp vụ tự đóng gói (Feature-Driven)
    │   ├── auth/               # Nghiệp vụ xác thực: Login, Activate, SetPassword, Ready, SessionProvider
    │   ├── tasks/              # Nghiệp vụ nhiệm vụ: HomeScreen, SolarShiftArc, UpcomingTaskList, useWorkTasks
    │   ├── cattle/             # Nghiệp vụ đàn bò: CattleScreen (theo chuồng), CowScreen, BarnCard, CowRow, useBarnHerd
    │   ├── act/                # Nút +: PickWorkScreen, danh mục việc (utils/actions)
    │   ├── requests/           # Xin trước: AskScreen, MyRequests (POST/GET /field-requests)
    │   ├── notifications/      # Chuông: BellScreen, useUnreadCount (GET /notifications)
    │   ├── health/             # Báo bất thường: ReportScreen, SignPicker, triage, plan (health record + cân)
    │   ├── scan/               # Nghiệp vụ chẩn đoán: ScanScreen, useScanWorkflow, CowPicker, ResultCard
    │   ├── support/            # Nghiệp vụ vé hỗ trợ: SupportListScreen, TicketCard, CircularStepTimeline
    │   ├── profile/            # Nghiệp vụ cá nhân: ProfileScreen, ProfileHeaderCard, ProfileShiftSummary
    │   ├── onboarding/         # Nghiệp vụ hướng dẫn: OnboardingScreen, WelcomeScreen, useOnboardingState
    │   └── dev/                # Bảng điều khiển kiểm thử: DevConsoleScreen, DevLogViewer
    │
    ├── components/
    │   └── ui/                 # Thư viện UI nguyên tử dùng chung (PrimaryButton, Card, TextField, TabBar...)
    ├── hooks/                  # Custom hooks dùng chung xuyên module (useAuth, useKeyboardScroll)
    ├── providers/              # Root Container tổng hợp Provider (SafeArea, QueryClient, Session, I18n)
    ├── config/                 # Cấu hình runtime (API_URL từ biến môi trường EXPO_PUBLIC_API_URL)
    ├── constants/              # Biến hằng số, bảng màu design token, typography, tỷ lệ co giãn MAX_SCALE
    ├── theme/                  # Định nghĩa màu sắc ngữ nghĩa và quy chuẩn responsive
    ├── utils/                  # Tiện ích thuần túy: invariants (kiểm tra điều kiện), motion, timeout
    ├── types/                  # Khai báo TypeScript toàn cục và định nghĩa môi trường Expo
    ├── lib/                    # Hạ tầng kỹ thuật cấp thấp: token-storage (SecureStore), device, boot trace
    ├── sync/                   # Đồng bộ dữ liệu cục bộ (localStore, useFirstSync)
    ├── i18n/                   # Đa ngôn ngữ (Tiếng Việt mặc định, Tiếng Anh)
    └── __tests__/              # 73 kiểm thử tự động (Unit & Integration) chạy trên Node test runner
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
  - Barrel file là một quy ước thiết kế kiến trúc, bản thân nó không tự động chặn trình biên dịch nếu một lập trình viên cố tình deep-import đường dẫn sâu từ bên ngoài. Muốn cưỡng chế cứng quy tắc này trong dự án, cần thiết lập quy tắc linter (như `no-restricted-imports` trong ESLint).

### 4.4. Phân Định DTOs và UI Types
- **Backend DTOs:** Đặt tại `src/api/*.api.ts` (ví dụ `WorkTask`, `CattleSummary`, `TicketDetail`). Đại diện chính xác cho cấu trúc dữ liệu JSON từ máy chủ Spring Boot/FastAPI.
- **UI Types / View Models:** Đặt tại `src/features/<feature>/types/index.ts` (ví dụ `ActiveShiftTask`, `CattleStats`, `TimelineShiftItem`). Đại diện cho dữ liệu sau khi đã được biến đổi, tính toán để phù hợp với giao diện di động.
- Tránh tạo các type trùng lặp: UI types nên kế thừa hoặc mở rộng trực tiếp từ API DTOs.

---

## 5. Hướng Dẫn Thêm Hoặc Sửa Feature

Khi cần thêm tính năng mới hoặc chỉnh sửa tính năng có sẵn, thực hiện theo thứ tự các bước sau (lấy ví dụ thực tế dựa trên tính năng `cattle`):

### Bước 1: Khai báo API Endpoint & DTO (nếu có tương tác Backend)
Mở hoặc tạo mới file tại `src/api/<feature>.api.ts`.
```ts
// src/api/cattle.api.ts
import { api } from './client';

export interface CattleSummary {
  id: string;
  code: string;
  breed?: string | null;
  healthStatus?: 'HEALTHY' | 'MONITORING' | 'TREATING';
}

export async function fetchCattleList(farmId: string): Promise<CattleSummary[]> {
  const res = await api<{ items: CattleSummary[] }>('/cattle', {
    farmId,
    query: { size: 100 },
  });
  return res.items ?? [];
}
```

### Bước 2: Xây dựng Module trong `src/features/<feature>/`
Chỉ tạo các thư mục con thực sự cần thiết, không tạo thư mục rỗng:
1. **Types (`types/index.ts`):** Khai báo các type phục vụ UI nếu cần.
2. **Hook (`hooks/use<Feature>.ts`):** Tạo React Query hook để quản lý caching và data fetching.
   ```ts
   // src/features/cattle/hooks/useCattleList.ts
   import { useQuery } from '@tanstack/react-query';
   import { useProfile } from '@/hooks/useAuth';
   import { fetchCattleList } from '@/api/cattle.api';

   export function useCattleList() {
     const { farmId } = useProfile();
     return useQuery({
       queryKey: ['cattle-list', farmId],
       queryFn: () => fetchCattleList(farmId),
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

| Lệnh | Công cụ | Mục đích kiểm tra |
| :--- | :--- | :--- |
| `pnpm --filter mobile-field typecheck` | `tsc --noEmit` | Kiểm tra tính đúng đắn của kiểu dữ liệu TypeScript trên toàn bộ codebase. |
| `pnpm --filter mobile-field lint` | `expo lint` (ESLint 9) | Kiểm tra quy chuẩn cú pháp, cảnh báo React Hooks và style code. |
| `pnpm --filter mobile-field test` | `node --test 'src/__tests__/*.test.ts'` | Chạy 73 bài kiểm thử đơn vị và tích hợp cho các tiện ích và logic nghiệp vụ. |
| `pnpm --filter mobile-field exec expo export --platform web` | Metro Bundler (Web) | Xác minh đóng gói bundle tĩnh và tương thích định tuyến Web. |
| `pnpm --filter mobile-field exec expo export --platform ios` | Metro Bundler (iOS) | Xác minh đóng gói JS bundle thành Hermes Bytecode cho iOS (`.hbc`). |
| `pnpm --filter mobile-field exec expo export --platform android` | Metro Bundler (Android) | Xác minh đóng gói JS bundle thành Hermes Bytecode cho Android (`.hbc`). |

### 6.2. Phân Biệt Các Cấp Độ Kiểm Chứng và Giới Hạn
- **Kiểm tra Tĩnh (Static Checks - TypeScript, Lint):**
  - Xác nhận mã nguồn không vi phạm quy tắc kiểu và quy chuẩn cú pháp.
  - *Giới hạn:* Không phát hiện được lỗi logic lúc runtime hoặc crash do dữ liệu API trả về sai lệch hợp đồng.
- **Kiểm tra Đóng Gói (Expo Export / Metro Bundling):**
  - Xác nhận toàn bộ đồ thị import (import graph) được phân giải thành công, không có đường dẫn import bị gãy và Metro biên dịch được Hermes bytecode.
  - *Giới hạn:* **Việc đóng gói JS bundle thành công KHÔNG đồng nghĩa với việc ứng dụng hoạt động bình thường trên thiết bị vật lý.**
- **Kiểm tra Môi Trường Native Thực Tế (Native Runtime - Simulator / Thiết bị thật):**
  - Đây là cấp độ kiểm chứng duy nhất xác nhận được:
    - Quyền truy cập phần cứng: Camera vật lý để quét mã QR và chụp ảnh tổn thương da bò (`expo-camera`).
    - Cảm biến sinh trắc học: Vân tay / FaceID trên thiết bị thật (`expo-local-authentication`).
    - Bộ nhớ mã hóa phần cứng an toàn: `expo-secure-store` (Keychain trên iOS, Keystore trên Android).
    - Hiệu năng khung hình thực tế khi dựng các chuyển động mượt mà (React Native Reanimated).
  - AI coding agent và nhà phát triển không được tuyên bố ứng dụng đã "chạy hoàn hảo trên thiết bị" nếu chỉ mới chạy các lệnh kiểm tra export bundle.

