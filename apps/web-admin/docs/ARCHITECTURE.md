# Kiến trúc SmartCattle Web Admin

Ứng dụng React, TypeScript và Vite dùng chung mã nguồn cho trang giới thiệu, cổng chủ trại và cổng quản trị hệ thống. Xem [package.json](../package.json) để kiểm tra phiên bản và lệnh chạy.

## 1. Chọn đúng cổng trước khi sửa

[config/surface.ts](../src/config/surface.ts) xác định cổng theo cấu hình và hostname. [routes/index.tsx](../src/routes/index.tsx) chỉ nạp router tương ứng.

| Cổng              | Điểm vào                                                 | Phạm vi                                                                                |
| ----------------- | -------------------------------------------------------- | -------------------------------------------------------------------------------------- |
| Giới thiệu        | [marketingRouter.tsx](../src/routes/marketingRouter.tsx) | Nội dung công khai                                                                     |
| Chủ trại          | [tenantRouter.tsx](../src/routes/tenantRouter.tsx)       | Xác thực, tài khoản và nghiệp vụ trong `/app`. Chế độ `combined` cũng dùng router này. |
| Quản trị hệ thống | [platformRouter.tsx](../src/routes/platformRouter.tsx)   | Phiên và màn hình quản trị riêng                                                       |

[ownerOnly.ts](../src/contexts/ownerOnly.ts) kiểm tra tư cách chủ trại đang hoạt động. Nhân viên hiện trường dùng [mobile-field](../../mobile-field/docs/architecture.md). Điều kiện hiển thị trên web không thay thế kiểm tra quyền và phạm vi trại tại Core.

## 2. Luồng dữ liệu

```mermaid
flowchart LR
    Web[Web chủ trại] --> Core[Core Service]
    Mobile[Mobile hiện trường] --> Core
    Admin[Web quản trị] --> Core
    Core --> Vision[Vision Service]
```

## 3. Tìm mã nguồn theo trách nhiệm

```text
src/
├── routes/                 Router từng cổng và các điều kiện truy cập
├── layouts/                Khung trang, tenantNav.ts và platformNav.ts
├── contexts/               Phiên, trại đang chọn, giao diện và ngôn ngữ
├── modules/
│   ├── auth/               Xác thực và đăng ký
│   ├── marketing/          Trang giới thiệu
│   ├── platform/           Quản trị hệ thống
│   └── tenant/             Nghiệp vụ chủ trại, chia theo tính năng
├── components/             Thành phần dùng chung
├── hooks/queries/tenant/   React Query: đọc, ghi và làm mới cache theo trại
├── api/                    HTTP client, hàm gọi API và hợp đồng dữ liệu
└── locales/                Catalog bản dịch
```

## 4. Phiên và truy cập dữ liệu

- [AuthContext](../src/contexts/AuthContext.tsx) và [PlatformSessionContext](../src/contexts/PlatformSessionContext.tsx) quản lý hai loại phiên khác nhau.
- [FarmSessionContext](../src/contexts/FarmSessionContext.tsx) quản lý trại đang chọn. Dùng `useFarmSession()` lấy `currentFarmId`; khóa truy vấn theo trại bắt đầu bằng `tenant` và chứa ID trại. Không dùng dữ liệu của trại cũ trong lúc đổi trại.
- [api/http.ts](../src/api/http.ts) xử lý phản hồi và `ApiError`; [api/apiClient.ts](../src/api/apiClient.ts) xử lý yêu cầu có xác thực. Dùng lại client, không tự lấy token hoặc viết lại cơ chế làm mới phiên trong component.

## 5. Từ URL đến module

Các đường dẫn dưới đây thuộc cổng chủ trại. Xem router để biết toàn bộ route, chuyển hướng và điều kiện theo gói.

| URL                                            | Thư mục trong `src/modules/tenant/` |
| ---------------------------------------------- | ----------------------------------- |
| `/app/tasks`, `/app/approvals`                 | `tasks/`, `approvals/`              |
| `/app/cattle`, `/app/barns`, `/app/lots`       | `cattle/`, `barns/`, `lots/`        |
| `/app/health`, `/app/ai-scan`                  | `health/`, `health-ai/`             |
| `/app/staff`, `/app/inventory`, `/app/reports` | `staff/`, `inventory/`, `reports/`  |
| `/app/support`, `/app/assistant`               | `support/`, `assistant/`            |
| `/app/account`                                 | `account/`                          |

## 6. Gói dịch vụ và hạn mức

Gói thuộc tài khoản chủ trại. [AccountPage](../src/modules/tenant/account/pages/AccountPage.tsx) gọi [useAccountOverview(currentFarmId)](../src/hooks/queries/tenant/useAccount.ts), qua [api/tenant/account.ts](../src/api/tenant/account.ts) tới `/account/overview`. Phân biệt tổng mức sử dụng của tài khoản với số liệu từng trại. Đọc `meters` từ phản hồi, không gán sẵn mức giá hoặc số lượng nhân viên.

`/app/billing` chuyển về `/app/account`. Hai đường dẫn `/app/billing/return` và `/app/billing/cancel` vẫn tiếp nhận kết quả điều hướng từ cổng thanh toán.

## 7. Ví dụ: giao việc trong ngày

1. [TodayTasksPage](../src/modules/tenant/tasks/pages/TodayTasksPage.tsx) ghép kế hoạch lô, việc điều trị và tiêm bù. Hai cách xem theo lô và theo người dùng chung trạng thái của bảng.
2. [useTaskPlan](../src/hooks/queries/tenant/useTaskPlan.ts) xử lý kế hoạch lô và tiêm bù. Việc điều trị thuộc [useHealthCases](../src/hooks/queries/tenant/useHealthCases.ts). Giữ khóa chống gửi lặp và quy tắc làm mới dữ liệu trong các hook này.
3. [useAssignmentFeedback](../src/modules/tenant/tasks/useAssignmentFeedback.ts) giữ lỗi, dòng đang gửi và tiến độ theo lần mở bảng. Khi đổi trại hoặc ngày, phản hồi cũ không cập nhật bảng mới. Đợt giao nhiều việc dừng trước yêu cầu tiếp theo; yêu cầu đã gửi không bị hoàn tác.
4. Khi thêm nghiệp vụ, đặt logic chỉ phục vụ màn hình trong module tương ứng. Đưa phần dùng chung ra ngoài khi có nơi thứ hai thực sự cần. Chạy [test giao việc](../src/modules/tenant/tasks/__tests__/assignmentFeedback.test.ts) khi sửa luồng này.

## 8. Bản dịch và kiểm tra

Ứng dụng dùng Lingui qua [i18n.ts](../src/i18n.ts) và `@smartcattle/i18n`. Dùng macro như các trang hiện tại. Khi đổi chuỗi, chạy extract và compile, kiểm tra diff của catalog. Từ gốc repo:

```sh
pnpm --filter web-admin i18n:extract
pnpm --filter web-admin i18n:compile
pnpm --filter web-admin i18n:check
node --test "apps/web-admin/src/**/*.test.ts" "apps/web-admin/tests/*.test.mjs"
pnpm lint:web
pnpm typecheck:web
pnpm build
```
