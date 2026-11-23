# Phase 2C.1a — Tùy chọn thông báo

GET/PUT `/api/v1/notifications/preferences`, Bearer JWT và `X-Farm-Id` bắt buộc.
Chủ trại và nhân viên ACTIVE trong trang trại ACTIVE chỉ đọc/ghi tùy chọn của chính membership của mình. SUPER_ADMIN không có quyền vượt qua kiểm tra membership. Client không chọn recipient/user/membership khác.

GET không ghi database. Nếu chưa có cấu hình, trả tất cả loại SCHEDULE/HEALTH/WORK/SYSTEM, kênh IN_APP, giờ yên lặng tắt và múi giờ Asia/Ho_Chi_Minh.

PUT thay toàn bộ cấu hình (khác PATCH dự kiến trong roadmap tổng quát). Payload mẫu:

```json
{
  "enabledTypes": ["WORK", "HEALTH"],
  "channels": ["IN_APP"],
  "quietHoursEnabled": true,
  "quietHoursStart": "22:00:00",
  "quietHoursEnd": "06:00:00",
  "timeZone": "Asia/Ho_Chi_Minh"
}
```

Cho phép mảng rỗng, giờ qua đêm; khi bật giờ yên lặng cần start/end khác nhau, khi tắt cả hai phải null hoặc bỏ qua. Múi giờ phải thuộc danh sách IANA của JVM. Loại/kênh không hỗ trợ trả 400. Ghi bằng UPSERT với UNIQUE(farm_membership_id); nhiều lần lưu không tạo hàng trùng, lần ghi commit sau thắng.

PUSH/EMAIL là tùy chọn được lưu cho các lát cắt gửi thông báo sau; slice này chưa gửi thông báo và chưa áp dụng quiet hours tại delivery. Inbox, đánh dấu đã đọc, thông báo nền tảng và sự kiện tự sinh sẽ triển khai riêng. Không dùng tùy chọn này để tắt phản hồi lỗi hoặc kiểm soát quyền của API.

Migration V16 chỉ tạo bảng mới. Verification dùng `smartcattle_test` trong smartcattle-db:5432, schema `phase1b_verify_final`, Redis DB15 trong smartcattle-redis:6379. Chạy Maven với biến môi trường `SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/smartcattle_test`; các credential lấy từ cấu hình local hiện có. Không chạy test vào database nghiệp vụ.
