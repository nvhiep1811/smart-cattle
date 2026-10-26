# Phase 2C.1d — Nhắc công việc đến hạn trong inbox

**Cập nhật 27/09/2026:** [UC29 owner notifications](uc29-owner-notifications.md)
bổ sung nhắc lịch chưa phân công và thông báo sức khỏe. Nội dung dưới đây mô tả
lát cắt WORK_TASK ban đầu; giới hạn “chỉ công việc đã tồn tại” không còn áp dụng
cho các producer mới.

## Hành vi

Scheduler xét công việc `PLANNED` có `scheduledAt` trong khoảng **[thời điểm kiểm tra, thời điểm kiểm tra + 30 phút]**, gồm hai đầu mút. Chỉ gửi cho người hiện được phân công, thuộc membership ACTIVE, tài khoản enabled và trang trại ACTIVE. Dùng đồng hồ nghiệp vụ/múi giờ `operations.business-zone` hiện có; thời gian được đọc sau khi lấy khóa farm.

Thông báo dùng `type=SCHEDULE`, `priority=NORMAL`, `relatedResourceType=WORK_TASK`, `relatedResourceId` là ID công việc. Nội dung ghi thời điểm lịch tại lúc nhắc; khi mở chi tiết, API vẫn kiểm tra quyền và hiển thị dữ liệu hiện tại. Không có API cho client tự kích hoạt job hoặc chọn người nhận.

Tùy chọn membership cần cho phép SCHEDULE và IN_APP; chưa cấu hình thì mặc định nhận. Giờ yên lặng không trì hoãn inbox. Nếu bật lại tùy chọn khi công việc còn trong cửa sổ nhắc và chưa có lời nhắc, lần quét sau có thể gửi. Không gửi bù công việc đã quá giờ; không gửi cho COMPLETED/CANCELLED.

## Chống trùng và thay đổi lịch

Migration V18 thêm `notifications.reminder_scheduled_at` nullable (snapshot giờ nghiệp vụ, không phải thời gian gửi) cùng unique index trên farm/người nhận/công việc/giờ lịch. Thông báo phân công WORK và các thông báo cũ không bị thay đổi. Không thêm bảng hoặc queue.

- Quét lại, nhiều instance hoặc khởi động lại không tạo trùng cùng khóa đã lưu.
- Đổi người phụ trách hoặc đổi giờ có thể tạo lời nhắc mới khi đủ điều kiện. Đổi trở lại đúng người và giờ đã được nhắc không tạo thêm lần nữa.
- Lời nhắc cũ giữ nguyên như lịch sử, không bị sửa hoặc thu hồi khi lịch thay đổi.
- Ghi lời nhắc cùng transaction; rollback không giữ lại khóa chống trùng.
- Lấy khóa hàng farm cùng thứ tự với command API trước khi đọc công việc. Mỗi farm một transaction có timeout 30 giây; lỗi một farm được ghi log, các farm sau vẫn được xử lý.

## Cấu hình

| Biến môi trường | Mặc định | Ý nghĩa |
|---|---|---|
| `NOTIFICATION_REMINDERS_ENABLED` | `true` | Bật/tắt scheduler |
| `NOTIFICATION_REMINDERS_LEAD_MINUTES` | `30` | Cửa sổ nhắc, số nguyên 1–1440 phút |
| `NOTIFICATION_REMINDERS_SCAN_DELAY` | `PT5M` | Khoảng nghỉ sau mỗi lần quét; cũng là thời gian chờ lần đầu sau startup |

Truyền các biến này vào môi trường chạy Spring Boot (file `.env` chỉ có tác dụng nếu launcher/Compose nạp và truyền biến). Với mặc định, thông báo được tạo trong cửa sổ 30 phút ở lần quét kế tiếp, không cam kết đúng chính xác phút thứ 30. Thời gian quét, downtime hoặc chờ khóa có thể làm nhắc muộn hoặc bỏ lỡ cửa sổ; đây không phải dịch vụ gửi thông báo thời gian thực bảo đảm giao nhận.

Các farm ACTIVE được duyệt bằng keyset pagination, 100 farm mỗi trang. Truy vấn công việc dùng index riêng cho PLANNED. Không gọi mạng, không dùng `@Async`. Scheduler tắt trong cấu hình test chung; test gọi job/service trực tiếp với đồng hồ cố định và database test.

## Giới hạn

Chỉ xử lý công việc đã tồn tại; việc sinh work_tasks từ lịch vẫn thuộc materialization. Không thêm nhắc quá hạn lặp lại, push/email, realtime hoặc cảnh báo bệnh tự động. API inbox/read/preferences không đổi. Chưa coi toàn bộ UC29 hoàn tất.

## Kiểm chứng

Ngày 13/09/2026: lượt hồi quy gộp đạt 93/93 test, gồm 11 test reminder, 1 test migration V17→V18 và 81 test hiện hữu bị ảnh hưởng trực tiếp. Đã kiểm tra concurrent scans, concurrent cancellation, cửa sổ thời gian, preferences, rollback/retry, unique constraint, quét nhiều trang farm với lỗi cô lập theo farm và nâng cấp schema V17→V18 trên fixture có dữ liệu cũ. Chưa chạy toàn bộ Core suite, restart process thực tế hoặc load test nhiều trang trại.
