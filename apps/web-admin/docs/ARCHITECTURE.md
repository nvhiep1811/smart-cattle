# 📖 KIẾN TRÚC & CẤU TRÚC THƯ MỤC WEB-ADMIN (SMARTCATTLE)

> **Dự án**: SmartCattle - Hệ thống Quản lý Trang trại Bò Thịt Thông Minh  
> **Phân hệ**: `web-admin` (Cổng Quản trị Web dành cho Chủ Trại, Quản Lý & Admin Hệ Thống)  
> **Công nghệ**: React 19, TypeScript, Vite, TailwindCSS, React Router v7, Lucide Icons

---
Mật khẩu chung của các tài khoản demo trên dev là SmartCattleDev!2026.

Tài khoản	Vai trò	Đăng nhập tại
demo.admin	Super Admin	http://admin.localhost:5174/login
demo.owner	Chủ trại (Trang trại Đồng Xanh)	http://localhost:5174/login
demo.worker1	Nhân viên	App hiện trường
demo.worker2	Nhân viên	App hiện trường
Hai cổng 5174 ở trên là bản đang chạy code mới.




## 📑 MỤC LỤC

1. [Tổng Quan Kiến Trúc Nghiệp Vụ](#1-tổng-quan-kiến-trúc-nghiệp-vụ)
2. [Sơ Đồ Phân Vai Thiết Bị (Web vs Mobile)](#2-sơ-đồ-phân-vai-thiết-bị-web-vs-mobile)
3. [Cây Cấu Trúc Thư Mục Chi Tiết](#3-cây-cấu-trúc-thư-mục-chi-tiết)
4. [Giải Thích Chi Tiết Từng Thư Mục & File](#4-giải-thích-chi-tiết-từng-thư-mục--file)
5. [Bảng Đối Chiếu Đường Dẫn (URL Matrix) & Phân Quyền](#5-bảng-đối-chiếu-đường-dẫn-url-matrix--phân-quyền)
6. [Cơ Chế Quota & Gói Dịch Vụ SaaS (500k / 10 Accounts)](#6-cơ-chế-quota--gói-dịch-vụ-saas-500k--10-accounts)
7. [Hướng Dẫn Mở Rộng & Viết Code Nghiệp Vụ Thật](#7-hướng-dẫn-mở-rộng--viết-code-nghiệp-vụ-thật)
8. [Hướng Dẫn Tích Hợp Đa Ngôn Ngữ (i18n VI/EN)](#8-hướng-dẫn-tích-hợp-đa-ngôn-ngữ-i18n-vien)

---

## 1. Tổng Quan Kiến Trúc Nghiệp Vụ

Hệ thống `web-admin` được thiết kế theo mô hình **SaaS Multi-Tenant (Đa khách thuê)** và cấu trúc thư mục **Feature/Domain-Driven (Hướng nghiệp vụ)** nhằm đạt 4 tiêu chí cốt lõi:

- **Chuyên nghiệp**: Phân chia rạch ròi giữa vùng công khai (Marketing), vùng xác thực (Auth), vùng quản trị trang trại (Tenant) và vùng quản trị nền tảng (Platform Super Admin).
- **Dễ mở rộng (Scalable)**: Mỗi tính năng nằm trọn trong 1 module riêng biệt, thêm tính năng mới không làm ảnh hưởng tính năng cũ.
- **Dễ đọc, Dễ hiểu (Clean Code)**: Tên file, component, hook và TypeScript types được đặt tên tường minh, chuẩn convention.
- **Bảo mật**: Khách vãng lai chỉ xem Landing Page; cổng quản trị được bảo vệ chặt chẽ bởi `ProtectedRoute` và kiểm soát phiên đăng nhập qua `AuthContext`.

---

## 2. Sơ Đồ Phân Vai Thiết Bị (Web vs Mobile)

```mermaid
graph TD
    subgraph Mobile["📱 ỨNG DỤNG DI ĐỘNG (mobile-field - Offline-first)"]
        M1["Công nhân / Thú y tại chuồng"]
        M2["Quét thẻ tai RFID cá thể bò"]
        M3["Chụp ảnh AI chẩn đoán bệnh ngoài da"]
        M4["Ghi nhận cân nặng & cho ăn TMR"]
        M5["Lưu SQLite Offline ➔ Đồng bộ khi có mạng"]
        M1 --> M2 & M3 & M4 --> M5
    end

    subgraph Backend["☁️ BACKEND & AI SERVICES"]
        B1["Spring Boot Core API"]
        B2["FastAPI AI Vision Service"]
        M5 -- "Sync Data" --> B1
        B1 <--> B2
    end

    subgraph WebAdmin["💻 WEB ADMIN (web-admin - Chủ Trại & Quản Lý)"]
        W1["📊 Dashboard theo dõi tổng quan đàn bò"]
        W2["⭐ Trung tâm Phê duyệt dữ liệu từ Mobile (Approvals)"]
        W3["📈 Báo cáo tăng trọng ADG & chi phí TMR"]
        W4["👥 Cấp tài khoản Mobile (Hạn mức 10 acc/gói 500k)"]
        W5["💳 Quản lý gói cước & Gia hạn Subscription"]
        B1 -- "API Response" --> WebAdmin
    end

    subgraph SuperAdmin["👑 SUPER ADMIN (Admin Hệ Thống)"]
        S1["Quản trị các trang trại khách hàng (Tenants)"]
        S2["Cấu hình gói SaaS & Doanh thu MRR"]
        B1 <--> SuperAdmin
    end
```

---

## 3. Cây Cấu Trúc Thư Mục Chi Tiết

```text
apps/web-admin/
├── docs/                                  # 📚 Thư mục tài liệu kiến trúc dự án
│   └── ARCHITECTURE.md                    # File tài liệu kiến trúc chi tiết (File này)
│
├── public/                                # 🌐 Static assets gốc của web (favicon, icons SVG)
│
├── src/                                   # 💻 MÃ NGUỒN CHÍNH
│   ├── assets/                            # Hình ảnh, banner được Vite hash & optimize bundle
│   │
│   ├── components/                        # 🧩 Các UI components dùng chung toàn hệ thống
│   │   └── ui/
│   │       └── QuotaBadge.tsx             # Huy hiệu đo Quota (VD: 8/10 tài khoản) trên Topbar
│   │
│   ├── contexts/                          # 🌐 Quản lý trạng thái toàn cục (Global State)
│   │   ├── AuthContext.tsx                # Quản lý phiên đăng nhập, Token & Phân quyền Role
│   │   └── TenantContext.tsx              # Quản lý Trang trại hiện tại & Gói cước (Subscription)
│   │
│   ├── hooks/                             # 🪝 Custom React Hooks
│   │   └── useTenantQuota.ts              # Hook tính toán hạn mức Quota (User, Cattle, Barns)
│   │
│   ├── layouts/                           # 🖼️ 4 Khung giao diện (Layouts) theo từng nhóm người dùng
│   │   ├── MarketingLayout.tsx            # Khung dành cho Landing Page (Navbar + Footer công khai)
│   │   ├── AuthLayout.tsx                 # Khung chia đôi màn hình cho Đăng nhập / Đăng ký Farm
│   │   ├── AppLayout.tsx                  # Khung Workspace Chủ Trại (Sidebar + Topbar + Quota)
│   │   └── PlatformLayout.tsx             # Khung Cổng Quản trị Super Admin (Quản lý các Farm)
│   │
│   ├── modules/                           # 📦 CÁC MODULE NGHIỆP VỤ (Domain-Driven Modules)
│   │   │
│   │   ├── marketing/                     # 🌐 1. Public Marketing
│   │   │   └── pages/
│   │   │       └── LandingPage.tsx        # Trang chủ giới thiệu giải pháp & Bảng giá
│   │   │
│   │   ├── auth/                          # 🔐 2. Xác thực & Onboarding
│   │   │   └── pages/
│   │   │       ├── LoginPage.tsx          # Trang đăng nhập
│   │   │       └── RegisterFarmPage.tsx   # Trang đăng ký tạo trang trại mới
│   │   │
│   │   ├── tenant/                        # 💻 3. Không gian Quản trị Trang trại (Chủ Trại / Quản Lý)
│   │   │   ├── dashboard/                 # Bảng điều khiển & KPI tổng quan
│   │   │   │   └── pages/TenantDashboardPage.tsx
│   │   │   │
│   │   │   ├── approvals/                 # ⭐ Trung tâm Phê duyệt dữ liệu từ Mobile gửi lên
│   │   │   │   └── pages/ApprovalCenterPage.tsx
│   │   │   │
│   │   │   ├── cattle/                    # Quản lý hồ sơ đàn bò & thẻ tai RFID
│   │   │   │   └── pages/CattleListPage.tsx
│   │   │   │
│   │   │   ├── reports/                   # Báo cáo tăng trọng ADG, FCR & phân tích kinh tế
│   │   │   │   └── pages/ReportsAnalyticsPage.tsx
│   │   │   │
│   │   │   ├── health-ai/                 # Giám sát ảnh chẩn đoán bệnh da từ AI
│   │   │   │   └── pages/HealthAiScanPage.tsx
│   │   │   │
│   │   │   ├── staff/                     # Cấp tài khoản Mobile (Kiểm soát hạn mức 10 acc/500k)
│   │   │   │   └── pages/StaffManagementPage.tsx
│   │   │   │
│   │   │   ├── billing/                   # Quản lý gói cước 500k & Cổng thanh toán VietQR
│   │   │   │   └── pages/SubscriptionPage.tsx
│   │   │   │
│   │   │   └── support/                   # Hỗ trợ: ticket, xác nhận Đã ổn/Chưa ổn, chấm sao (API thật)
│   │   │       ├── pages/SupportPage.tsx
│   │   │       ├── components/            # ListPane, DetailPane, ActionBar, ReopenReasonForm, RateTicketDialog, NewTicketPane…
│   │   │       └── README.md
│   │   │
│   │   └── platform/                      # 👑 4. Không gian Super Admin (Quản trị nền tảng SaaS)
│   │       └── tenants/                   # Quản lý danh sách các trang trại khách hàng
│   │           └── pages/PlatformTenantsPage.tsx
│   │
│   ├── routes/                            # 🚦 Hệ thống Định tuyến tập trung
│   │   ├── index.tsx                      # createBrowserRouter kết nối Layouts + Pages
│   │   └── ProtectedRoute.tsx             # Route Guard bảo vệ theo quyền đăng nhập & Role
│   │
│   ├── types/                             # 🏷️ Khai báo TypeScript Interfaces & Data Contracts
│   │   ├── auth.ts                        # User, Role ('FARM_OWNER', 'SUPER_ADMIN'...)
│   │   ├── subscription.ts                # PlanLimit, SubscriptionPlan, TenantSubscription
│   │   └── tenant.ts                      # Farm, TenantContextType
│   │
│   ├── App.tsx                            # Root Component bọc Providers (Auth -> Tenant -> Router)
│   ├── main.tsx                           # Điểm khởi chạy React DOM
│   └── index.css                          # TailwindCSS styles & Custom animations
│
├── package.json                           # Khai báo dependencies & scripts
├── vite.config.ts                         # Cấu hình Vite bundler & plugins
└── tsconfig.app.json                      # Cấu hình TypeScript compiler
```

---

## 4. Giải Thích Chi Tiết Từng Thư Mục & File

### 4.1. `src/contexts/` (Quản Lý State Toàn Cục)

- **`AuthContext.tsx`** (cổng trang trại):
  - Phiên đăng nhập **thật** với Core API (`/auth/login`, `/auth/me`, `/onboarding/farms`); token lưu qua `api/apiClient.ts`.
  - Cung cấp `user`, `apiUser` (kèm `memberships`), `login(usernameOrEmail, password, remember)`, `register(...)`, `logout()`.
- **`FarmSessionContext.tsx`**:
  - Danh sách trang trại của tài khoản (từ `memberships` + `GET /farms/{id}`) và **trang trại đang chọn** (gửi làm `X-Farm-Id`).
  - `selectFarm(id)` đổi trại và xoá cache các query `tenant`. Dùng qua `hooks/useFarmSession.ts`.
- **`ThemeContext.tsx`**: sáng/tối cho khung `/app`; bật class `dark` trên `<html>`, bộ màu tối nằm trong `styles/index.css`.
- **`TenantContext.tsx`**:
  - Quản lý thông tin trang trại đang hoạt động (`currentFarm`), gói cước hiện tại (`subscription` - Mặc định gói `PRO_500K`).
  - Lưu trữ dung lượng tài nguyên đã dùng (`usage: { userCount: 8, cattleCount: 142... }`).

### 4.2. `src/hooks/` (Custom Hooks)

- **`useTenantQuota.ts`**:
  - Tự động tính toán tỷ lệ % tài nguyên đã dùng: `userPercentage = (usedUsers / maxUsers) * 100`.
  - Trả về cờ logic kiểm tra nhanh:
    ```ts
    const canAddStaff = usedUsers < maxUsers; // true nếu chưa đủ 10 acc
    ```

### 4.3. `src/layouts/` (4 Khung Giao Diện Độc Lập)

- **`MarketingLayout.tsx`**: Header & Footer công khai dành cho khách xem Landing page.
- **`AuthLayout.tsx`**: Khung chia đôi màn hình hiện đại dành cho Form Login / Register.
- **`AppLayout.tsx`**: Khung cổng trang trại: cột điều hướng xanh (`layouts/tenant/TenantSidebar`: chọn trại, tab kính mờ + cỏ, thẻ nâng cấp, người dùng) và header (`TenantHeader`: tìm kiếm, sáng/tối, cài đặt, chuông). Menu khai báo ở `layouts/tenantNav.ts`. Trang đã làm lại theo token (hiện: Hỗ trợ) chiếm trọn vùng nội dung; các trang mock cũ tạm giữ khung tối riêng.
- **`PlatformLayout.tsx`**: Sidebar riêng biệt dành cho Super Admin quản lý toàn bộ các khách hàng thuê SaaS.

### 4.4. `src/modules/` (Phân Chia Theo Domain Nghiệp Vụ)

- **`marketing/`**: Landing page hoàn chỉnh với bảng tính toán mô phỏng tăng trọng, giới thiệu AI chẩn đoán bệnh da và bảng giá gói cước.
- **`auth/`**: Trang đăng nhập và đăng ký trang trại.
- **`tenant/dashboard/`**: Bảng điều khiển xem tổng quan đàn bò, các chỉ số KPI, tỷ lệ chuồng trại.
- **`tenant/approvals/`**: **Tính năng trọng tâm của Web Quản lý** — Nhận các bản ghi gửi lên từ app Mobile (phiếu tiêm thuốc, ca bệnh do AI phát hiện, phiếu nhập bò RFID) để Chủ trại bấm **Duyệt (Approve)** hoặc **Từ chối**.
- **`tenant/cattle/`**: Hồ sơ cá thể bò, mã thẻ tai RFID, thể trạng, phả hệ.
- **`tenant/reports/`**: Báo cáo tăng trọng bình quân ngày (ADG), hệ số chuyển đổi thức ăn (FCR) và dự toán lợi nhuận xuất chuồng.
- **`tenant/health-ai/`**: Theo dõi các ca bệnh ngoài da được nhận dạng từ mô hình AI.
- **`tenant/staff/`**: Cấp tài khoản cho công nhân sử dụng trên điện thoại (tự động khóa nút tạo khi đạt ngưỡng 10 accounts của gói 500k).
- **`tenant/billing/`**: Quản lý gói cước 500k, đo hạn mức và hiển thị VietQR nâng cấp gói.
- **`platform/tenants/`**: Cổng quản trị Super Admin xem danh sách các Farm đang thuê hệ thống.

---

## 5. Bảng Đối Chiếu Đường Dẫn (URL Matrix) & Phân Quyền

|  STT   | URL trên trình duyệt    | Phân hệ              | File Component                                                                                                                                     | Quyền truy cập (Role Guard)  |
| :----: | :---------------------- | :------------------- | :------------------------------------------------------------------------------------------------------------------------------------------------- | :--------------------------- |
| **1**  | **`/`**                 | Public Marketing     | [`LandingPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/marketing/pages/LandingPage.tsx)                        | Khách vãng lai (Public)      |
| **2**  | **`/login`**            | Authentication       | [`LoginPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/auth/pages/LoginPage.tsx)                                 | Public                       |
| **3**  | **`/register`**         | Onboarding           | [`RegisterFarmPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/auth/pages/RegisterFarmPage.tsx)                   | Public                       |
| **4**  | **`/app`**              | Farm Dashboard       | [`TenantDashboardPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/tenant/dashboard/pages/TenantDashboardPage.tsx) | `FARM_OWNER`, `FARM_MANAGER` |
| **5**  | **`/app/approvals`**    | Duyệt dữ liệu Mobile | [`ApprovalCenterPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/tenant/approvals/pages/ApprovalCenterPage.tsx)   | `FARM_OWNER`, `FARM_MANAGER` |
| **6**  | **`/app/cattle`**       | Quản lý Đàn bò       | [`CattleListPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/tenant/cattle/pages/CattleListPage.tsx)              | `FARM_OWNER`, `FARM_MANAGER` |
| **7**  | **`/app/reports`**      | Báo cáo ADG & TMR    | [`ReportsAnalyticsPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/tenant/reports/pages/ReportsAnalyticsPage.tsx) | `FARM_OWNER`, `FARM_MANAGER` |
| **8**  | **`/app/ai-scan`**      | Giám sát bệnh da AI  | [`HealthAiScanPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/tenant/health-ai/pages/HealthAiScanPage.tsx)       | `FARM_OWNER`, `VET`          |
| **9**  | **`/app/staff`**        | Cấp tài khoản Mobile | [`StaffManagementPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/tenant/staff/pages/StaffManagementPage.tsx)     | `FARM_OWNER`                 |
| **10** | **`/app/billing`**      | Gói cước & Hạn mức   | [`SubscriptionPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/tenant/billing/pages/SubscriptionPage.tsx)         | `FARM_OWNER`                 |
| **11** | **`/platform/tenants`** | Super Admin          | [`PlatformTenantsPage.tsx`](file:///Users/macos/Năm_4/KLTN/smart-cattle/apps/web-admin/src/modules/platform/tenants/pages/PlatformTenantsPage.tsx) | `SUPER_ADMIN`                |

---

## 6. Cơ Chế Quota & Gói Dịch Vụ SaaS (500k / 10 Accounts)

Trong hệ thống SmartCattle, mỗi trang trại khi đăng ký gói chuyên nghiệp (`PRO_500K`) sẽ được cấp hạn mức:

- **`maxUsers: 10`** (Tối đa 10 tài khoản nhân viên sử dụng ứng dụng di động).
- **`maxCattle: 200`** (Quản lý tối đa 200 cá thể bò).
- **`maxBarns: 8`** (Quản lý tối đa 8 khu chuồng).

### Cách kiểm tra Quota trong code:

```tsx
import { useTenantQuota } from '../../../hooks/useTenantQuota';

export const CreateStaffButton = () => {
  const { usedUsers, maxUsers, canAddStaff } = useTenantQuota();

  return (
    <button disabled={!canAddStaff}>
      {canAddStaff
        ? `Thêm Nhân Viên (${usedUsers}/${maxUsers})`
        : 'Đã hết hạn mức gói 500k (Vui lòng nâng cấp)'}
    </button>
  );
};
```

---

## 7. Hướng Dẫn Mở Rộng & Viết Code Nghiệp Vụ Thật

### 7.1. Cách gắn API Spring Boot vào một trang:

Thay thế dữ liệu tĩnh trong `useState` bằng gọi API `fetch` hoặc `axios`:

```tsx
import { useEffect, useState } from 'react';

export const CattleListPage = () => {
  const [cattleList, setCattleList] = useState([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    fetch('/api/cattle', {
      headers: { Authorization: `Bearer ${localStorage.getItem('token')}` },
    })
      .then((res) => res.json())
      .then((data) => {
        setCattleList(data);
        setLoading(false);
      });
  }, []);

  return <div>{/* Render bảng dữ liệu tại đây */}</div>;
};
```

### 7.2. Cách thêm một Module mới (VD: `warehouse` - Kho Cám / Thức Ăn):

1. Tạo thư mục: `src/modules/tenant/warehouse/pages/WarehousePage.tsx`
2. Khai báo route trong `src/routes/index.tsx`:
   ```tsx
   {
     path: 'warehouse',
     element: <WarehousePage />,
   }
   ```
3. Thêm mục vào thanh điều hướng Sidebar trong `src/layouts/AppLayout.tsx`:
   ```tsx
   { to: '/app/warehouse', label: 'Kho Thức Ăn & Cám', icon: Wheat }
   ```

---

## 8. Hướng Dẫn Tích Hợp Đa Ngôn Ngữ (i18n VI/EN)

Hệ thống được thiết kế sẵn sàng để cắm thư viện `react-i18next` bất cứ lúc nào:

1. **Cài đặt thư viện**:
   ```bash
   pnpm --filter web-admin add i18next react-i18next
   ```
2. **Kho từ điển (`src/locales/`)**:
   - `vi.json` (Tiếng Việt - Mặc định)
   - `en.json` (Tiếng Anh)
3. **Cấu hình khởi động (`src/i18n.ts`)**:
   ```ts
   import i18n from 'i18next';
   import { initReactI18next } from 'react-i18next';
   import vi from './locales/vi.json';
   import en from './locales/en.json';

   i18n.use(initReactI18next).init({
     resources: {
       vi: { translation: vi },
       en: { translation: en },
     },
     lng: localStorage.getItem('smartcattle_lang') || 'vi', // 👉 Mặc định là Tiếng Việt
     fallbackLng: 'vi',
     interpolation: { escapeValue: false },
   });
   ```
4. **Sử dụng trong component**:
   ```tsx
   import { useTranslation } from 'react-i18next';

   export const Header = () => {
     const { t } = useTranslation();
     return <h1>{t('nav.dashboard')}</h1>;
   };
   ```

---

_Tài liệu này được tạo tự động nhằm chuẩn hóa kiến trúc cho đồ án Khóa Luận Tốt Nghiệp và phục vụ mở rộng dự án lâu dài._
