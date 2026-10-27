# Phase 2C.1b — Inbox và trạng thái đã đọc

VI/EN và metadata sự kiện được bổ sung tại [Backend i18n](backend-i18n-handoff.md):
gửi `Accept-Language`, giữ thông báo cũ và fallback cho `eventCode` chưa nhận biết.

Producer lịch chưa phân công và sức khỏe: [UC29](uc29-owner-notifications.md).

Producer support được bổ sung tại [Phase 2C.4e](phase2c4e-ticket-notifications.md), dùng inbox và cơ chế phân quyền dưới đây mà không đổi API. Kết quả kiểm thử và giới hạn của slice 2C.1b bên dưới được giữ làm lịch sử.

- GET `/api/v1/notifications?page=0&size=20&unreadOnly=false`.
- PATCH `/api/v1/notifications/{id}/read` không cần body. Trả notification với readAt; gọi lặp giữ nguyên readAt.
- Cả hai cần Bearer JWT. `X-Farm-Id` chọn inbox của chính người nhận trong trang trại ACTIVE với membership ACTIVE. Bỏ header chỉ trả thông báo nền tảng (farm_id null) của người nhận; không tự gom mọi trang trại.
- SUPER_ADMIN chỉ nhận thông báo gửi cho chính tài khoản đó, không được xem inbox trang trại nhờ quyền nền tảng.
- GET trả ApiResponse<PageResponse<NotificationView>>; page >= 0, size 1..50, sắp xếp sentAt DESC rồi id DESC. Count và danh sách được đọc cùng snapshot REPEATABLE_READ.
- PATCH trả ApiResponse<NotificationView>. ID không tồn tại, thuộc người khác hoặc sai scope trả cùng 404 NOTIFICATION_NOT_FOUND. Membership/farm không hợp lệ trả 403.
- Nội dung là plain text. Client phải escape khi hiển thị. relatedResourceType/Id chỉ là tham chiếu điều hướng; API đích tiếp tục kiểm tra quyền độc lập.
- V17 thêm notifications và index recipient/scope/time, gồm index cho unread. Bảng này chứa thông báo đã gửi trong ứng dụng; dữ liệu test được tạo bằng fixture SQL, chưa có endpoint công khai cho phép client tự tạo thông báo.
- Slice này chưa gồm producer tự động, push/email, lịch gửi, xóa thông báo hoặc đánh dấu tất cả. Preferences không che thông báo đã có trong inbox; chúng sẽ được áp dụng tại bước delivery tương ứng sau.

Lượt kiểm thử chốt ngày 13/09/2026 dùng lại smartcattle-phase2c-pg (cổng 55432, database smartcattle_test) và smartcattle-phase2c-redis (cổng 56379, Redis DB15). Sau clean test compilation, nhóm integration đạt 20/20 test: inbox 6, preferences 5, foundation 9; không có failure, error hoặc skipped. Chưa chạy lại toàn bộ Core suite. Không áp dụng V17 thủ công vào database nghiệp vụ trong lượt này.
