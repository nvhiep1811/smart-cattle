# Phase 2C.2a.1 — Đọc subscription đang có hiệu lực

> **Tài liệu lịch sử.** Không dùng các bước cấu hình hoặc URL đời cũ để tích hợp mới. Xem [API hiện hành](README.md) và [OpenAPI Core](openapi-core-v1.yaml) cho gói tháng/năm, báo giá và hạn mức.

`GET /api/v1/farms/{farmId}/subscription/active` hỗ trợ phần tra cứu của UC37.
Owner dùng JWT; `X-Farm-Id` tùy chọn nhưng nếu gửi phải trùng path.

Response dùng `ApiResponse`: `data` là subscription có hiệu lực hoặc `null` nếu không có.
Các field: `id`, `farmId`, `planId`, `planCode`, `planName`, `startedAt`, `expiresAt`, `autoRenew`.
Mốc thời gian là ISO-8601 UTC. `expiresAt=null` nghĩa là chưa đặt thời hạn kết thúc.

Điều kiện chọn: đúng farm, trạng thái lưu trong DB là ACTIVE, thời gian bắt đầu <=
thời gian server và thời gian kết thúc > thời gian server (hoặc null). Ngày hết hạn
không còn hiệu lực ngay tại thời điểm đó. GET không cập nhật trạng thái trong DB.
Danh mục ngừng bán một gói không tự hủy subscription hiện có của trang trại.

Phải có user đang hoạt động, membership FARM_OWNER đang hoạt động và farm ACTIVE.
Nhân viên, chủ trại khác và tài khoản chỉ có SUPER_ADMIN không được bypass tenant policy.
Thiếu authentication trả 401; thiếu quyền trả 403; selector sai trả 400.

UI hiển thị trạng thái không có gói hiệu lực khi data=null; không suy diễn đó là lỗi thanh toán.
`autoRenew` chỉ phản ánh flag đã lưu, chưa chứng minh tích hợp thanh toán định kỳ.
API chưa trả giá, tiền tệ, chu kỳ thanh toán hoặc hạn mức vì foundation V2 chưa đủ contract đó.
Lịch sử subscription, thay đổi gói, checkout và webhook nằm ở các slice sau.

OpenAPI: `openapi-subscription-read-v1.yaml`, đã liên kết vào `openapi-core-v1.yaml`.
