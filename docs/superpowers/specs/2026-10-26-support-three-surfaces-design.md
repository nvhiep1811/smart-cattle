# Hỗ trợ trên ba nơi: Super Admin, chủ trại, app hiện trường

Ngày: 26/10/2026 · Trạng thái: đã duyệt hướng A (gói logic dùng chung)

## Mục tiêu

Một phiếu hỗ trợ đi trọn vòng giữa ba nơi mà mỗi nơi hiển thị cùng trạng thái, cùng nhãn, cùng mã phiếu:

1. Trại viên (hoặc chủ trại) tạo phiếu: app hiện trường hoặc web chủ trại.
2. Super Admin thấy phiếu trên bàn hỗ trợ, trả lời, chuyển "Đã giải quyết".
3. Người tạo thấy "Chờ bạn xác nhận", bấm "Đã ổn" (kèm đánh giá sao) hoặc "Chưa ổn" (kèm lý do, mở lại).
4. Super Admin thấy đánh giá hoặc lý do mở lại.

Ràng buộc backend (docs/api/phase2c4a-support-tickets.md): mỗi thành viên chỉ thấy phiếu do chính mình tạo,
kể cả chủ trại. Hạn mức: tối đa 3 phiếu đang mở và 5 phiếu mỗi ngày cho mỗi người trong một trại.

## Kiến trúc

React (web) và React Native (mobile) không dùng chung component giao diện. Phần dùng chung là logic và nhãn:

- `packages/support-core` (TypeScript thuần, không React): kiểu dữ liệu sinh từ `docs/api/openapi-support-v1.yaml`,
  nhãn trạng thái / danh mục / mức ảnh hưởng / vai trò, cách Super Admin gọi trạng thái, `ticketCode`, `initialsOf`,
  các bước của phiếu (Gửi → Xử lý → Giải quyết → Xác nhận → Đóng), bộ lọc đang mở / lịch sử, tìm theo tiêu đề hoặc mã,
  câu báo lỗi theo `status` và `code` (không phụ thuộc lớp `ApiError` của từng app). Có unit test chạy bằng `node --test`.
- Web (`apps/web-admin`): `components/domain/ticketLabels.ts`, `modules/tenant/support/filters.ts`,
  `modules/tenant/support/errors.ts`, `modules/platform/tickets/statusLabels.ts` chuyển sang dùng gói; hành vi không đổi.
- Mobile (`apps/mobile-field`):
  - Bộ UI dùng chung `src/ui`: `TextField`, `TextArea`, `GroupedList` + `ListRow`, `Segmented`, `Chip`, `StatusPill`,
    `EmptyState`, `Stepper`, `Sheet`, `ScreenHeader`. Màu chỉ lấy từ `theme/colors.ts` (trắng · đen · xanh dự án).
  - `src/features/support`: `api.ts` (gọi `/support-tickets*` qua `api()` có sẵn), `hooks.ts` (React Query),
    màn `SupportListScreen`, `SupportNewScreen`, `SupportTicketScreen`, `SupportHistoryScreen`, `RateSheet`, `ReopenSheet`.
  - Tab "Hỗ trợ" trong thanh tab với huy hiệu = số phiếu đang chờ người dùng xác nhận.
  - Ảnh: dùng API attachments như web; khi backend trả 503 / tính năng tắt thì nút ảnh ẩn, phiếu vẫn gửi bằng chữ.

## Màn hình (theo canvas "SmartCattle App hiện trường")

- Danh sách: tab Tất cả / Đang xử lý / Cần xác nhận kèm số; thẻ phiếu (icon danh mục, tiêu đề, mã · thời gian,
  trạng thái); phiếu chờ xác nhận có hai nút "Đã ổn" / "Chưa ổn"; phiếu đang xử lý hiện tin trả lời mới nhất.
  Đầu trang: nút Lịch sử và nút + (tạo).
- Tạo phiếu: phiếu đang mở gần nhất (nếu có) dẫn vào chi tiết; "Vấn đề về" Kỹ thuật / Tài khoản / Khác;
  "Mức ảnh hưởng" 3 nấc (Vẫn dùng được / Bị ảnh hưởng / Phải dừng việc); tiêu đề (≤200), mô tả (≤10000), ảnh;
  dòng hạn mức "còn n/5 lượt hôm nay".
- Chi tiết: thanh bước, khung "Chờ bạn xác nhận" với Chưa ổn / Đã ổn, trao đổi theo thời gian, ô nhắn tin khi phiếu
  chưa đóng.
- Lịch sử: phiếu đã đóng nhóm theo tháng, có sao đánh giá hoặc "Không đánh giá".

## Kiểm chứng

- `node --test` cho `packages/support-core`.
- Typecheck + lint web-admin và mobile-field; build web-admin.
- Chạy thật: backend local, web (Playwright, kết thúc ở 1728×996), mobile (Expo web để kiểm luồng) cho trọn vòng ở trên.
