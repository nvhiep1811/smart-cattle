# Phase 2C.4e — Thông báo trong ứng dụng cho người tạo ticket

## Phạm vi đã duyệt

Nối workflow support với inbox hiện có, không thêm endpoint hoặc migration. Chỉ phát thông báo khi admin gửi phản hồi mới hoặc thực hiện chuyển trạng thái thành công. Không phát khi tạo ticket, thành viên bổ sung thông tin, admin phân công hoặc phân loại nội bộ.

Người nhận được suy ra từ `support_tickets.created_by`, không nhận recipient từ client và không gửi mặc định tới chủ trại/toàn bộ nhân viên. Thông báo thuộc farm của ticket, loại `SYSTEM`, ưu tiên `NORMAL`, resource `SUPPORT_TICKET` + ID ticket. Nội dung ngắn cố định, không chứa tiêu đề hoặc nội dung trao đổi của ticket. Khi tác nhân cũng là người tạo, không gửi thông báo cho chính thao tác của mình.

## Điều kiện nhận và quyền đọc

- Tài khoản người nhận phải enabled; membership tương ứng và farm phải ACTIVE tại thời điểm truy vấn ghi thông báo.
- Chưa có preference: mặc định nhận IN_APP. Có preference: phải bật cả SYSTEM và IN_APP.
- Giờ yên lặng không chặn inbox thụ động, nhất quán với thông báo công việc hiện có. Không triển khai gửi PUSH/EMAIL hoặc realtime ở slice này.
- Khi farm/membership/user không hoạt động hoặc tùy chọn tắt, bỏ qua thông báo nhưng vẫn cho phép admin hoàn tất tác vụ support hợp lệ. Không lưu hàng đợi để gửi bù sau này.
- Người nhận đọc bằng GET `/api/v1/notifications` kèm X-Farm-Id. Không truyền farm chỉ đọc inbox nền tảng, không tự gom thông báo ticket. API đánh dấu đã đọc và kiểm tra quyền không thay đổi.
- Owner không được đọc thông báo ticket của worker; người bị thu hồi membership không còn truy cập inbox farm. Mở ticket từ thông báo vẫn phải kiểm tra quyền tại API ticket.

## Transaction và retry

Ghi message/status, tăng version, audit và thông báo trong cùng transaction của workflow. Writer thông báo yêu cầu transaction có sẵn, không chạy async hay gọi mạng. Lỗi ghi thông báo làm rollback tác vụ; điều kiện không đủ nhận thông báo là bỏ qua có chủ đích, không phải lỗi.

Khóa ticket cùng cơ chế replay/version hiện có bảo đảm không phát lặp cho cùng thao tác: retry phản hồi trả message cũ trước bước phát thông báo, PATCH trạng thái stale bị từ chối. Bật lại preference hoặc farm sau một sự kiện bị bỏ qua không khiến retry gửi bù thông báo.

Điều kiện nhận được đánh giá bằng một INSERT SELECT theo snapshot database lúc thực hiện. Writer admin lấy KEY SHARE trên farm trước khóa ticket, theo thứ tự farm → ticket của member. Việc này ngăn vòng chờ giữa khóa farm của member và khóa ngoại farm khi INSERT notification; không yêu cầu farm ACTIVE để admin xử lý support. Quyền đọc inbox được kiểm tra lại trên mỗi request.

## Kiểm chứng

Lượt regression cuối ngày 2026-09-15: Maven exit 0, **53 tests, 0 failures, 0 errors, 0 skipped** trên PostgreSQL/Redis test riêng.

| Test class | Số test |
|---|---:|
| SupportTicketNotificationIntegrationTest | 8 |
| NotificationInboxIntegrationTest | 6 |
| NotificationPreferenceIntegrationTest | 5 |
| WorkNotificationIntegrationTest | 11 |
| SupportTicketWorkflowIntegrationTest | 7 |
| SupportTicketWorkflowTransactionIntegrationTest | 7 |
| SupportTicketClassificationIntegrationTest | 9 |

Các lượt kiểm tra ngày 2026-09-15 đã phát hiện và sửa vòng chờ farm → ticket / ticket → farm khi admin ghi thông báo đồng thời member phản hồi. Test rollback sử dụng spy trên target thực của repository; cleanup dọn notification trước user/farm. Lượt cuối kiểm chứng đúng người nhận, quyền đọc, preference/eligibility, không phát thông báo cho thao tác nội bộ, retry đồng thời, version/status, rollback sau INSERT notification và race member/admin. Flyway validate thành công, schema ở V33; không cần migration mới. Spring Boot giữ 4.1.1.

Redis test cổng 56379 trước đó không khởi động được vì nằm trong dải TCP 56301–56400 do Windows dành riêng. Sau khi người dùng xóa container cũ và duyệt chuyển cổng, đã tạo lại `smartcattle-phase2c-redis` bằng image có sẵn `redis:7.4.9-alpine`, bind `127.0.0.1:16379:6379`, xác nhận PONG. Đây là container test dùng lại, không phải container tạm tạo cho từng lượt chạy. PostgreSQL test giữ cổng 55432. Không đổi cấu hình Redis ứng dụng hoặc dùng Redis/database của dự án khác. Chín bộ fixture còn sót từ các lượt lỗi đã được xóa theo UUID trong `smartcattle_test.phase1b_verify_final`, xác nhận không còn fixture này.

Cấu hình cho các lượt kiểm thử tiếp theo: `SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:55432/smartcattle_test`, `REDIS_HOST=127.0.0.1`, `REDIS_PORT=16379`, Redis DB15 theo test resources. Dùng thông tin xác thực PostgreSQL test, không lấy credentials hoặc database ứng dụng. Các tài liệu ghi 56379 trong kết quả kiểm thử cũ là bằng chứng lịch sử, không phải cổng hiện hành.

Reviewer độc lập trước đó bị ngắt do giới hạn sử dụng, không có kết luận review độc lập cho slice này; rà soát trực tiếp source và regression do agent chính thực hiện. Không tuyên bố đã kiểm thử toàn bộ backend, tải hoặc UI. Cảnh báo Mockito/JVM tự attach agent còn hiện diện, không làm test thất bại. Chưa stage/commit/push; giữ nguyên 147 file staged từ trước. Phase 2 vẫn còn mở.
