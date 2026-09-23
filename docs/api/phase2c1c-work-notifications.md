# Phase 2C.1c — Thông báo phân công công việc

Không thêm endpoint hoặc thay đổi payload. Client tiếp tục dùng GET `/api/v1/notifications` và PATCH `/api/v1/notifications/{id}/read` với Bearer JWT và `X-Farm-Id`.

## Khi nào sinh thông báo

- Tạo công việc mới có trạng thái `PLANNED` từ lịch cho ăn, chăm sóc, tiêm phòng hoặc materialization (API và lịch tự động).
- Đổi người phụ trách của công việc sang người khác và trạng thái sau cập nhật là `PLANNED`: gửi cho người mới. Người cũ giữ thông báo lịch sử; API chi tiết công việc vẫn kiểm tra quyền hiện tại.
- Không gửi do chỉ đổi trạng thái hoặc giờ thực hiện trên cùng công việc. Không gửi thông báo phân công cho công việc `COMPLETED`/`CANCELLED`.
- Replay cùng command hoặc chạy materialization lại không tạo thông báo trùng. Nếu giao lại thực sự từ A sang B rồi về A, lần giao lại cho A là sự kiện mới, không phải replay.

Thông báo có `type=WORK`, `priority=NORMAL`, `relatedResourceType=WORK_TASK`, `relatedResourceId` là ID công việc. Nội dung là plain text, không chứa dữ liệu nhạy cảm về đàn bò.

## Người nhận và tùy chọn

Người nhận được suy ra từ membership được phân công trên công việc, không lấy recipient do client truyền vào. Farm và membership phải ACTIVE, tài khoản enabled. Tùy chọn áp dụng theo membership: nếu chưa cấu hình thì nhận IN_APP; nếu có cấu hình thì cần cả loại WORK và kênh IN_APP.

Giờ yên lặng không trì hoãn hoặc ẩn inbox: người dùng chủ động mở ứng dụng vẫn thấy thông báo. Push/email và việc áp dụng giờ yên lặng cho các kênh đó chưa triển khai. Bật lại tùy chọn không tự sinh bù thông báo đã bỏ qua.

## Transaction và giới hạn

Ghi thông báo cùng transaction PostgreSQL với thay đổi công việc. Repository yêu cầu transaction đang tồn tại (`MANDATORY`); lỗi ghi thông báo khiến nghiệp vụ rollback, không có tác vụ gửi nền hoặc side effect bên ngoài database.

Các hook chỉ chạy tại nhánh tạo thành công hoặc thay đổi người phụ trách. API sử dụng command idempotency/farm locking hiện có; materialization dựa vào INSERT ON CONFLICT để chỉ bên tạo mới thực hiện hook. Không có endpoint công khai cho phép gọi trực tiếp producer.

Scheduled materializer lấy khóa hàng farm trước khi đọc lịch, cùng thứ tự khóa với command API, để không tạo công việc/thông báo từ lịch cũ trong lúc API hủy hoặc đổi người phụ trách. Test hai transaction tái hiện scheduler–hủy lịch đã đạt sau fix. Ngày 13/09/2026, nhóm hồi quy liên quan đạt 81/81 test (11 producer, 6 inbox, 5 preferences, 9 foundation, 29 feeding/care, 21 health/vaccination), không failure/error/skipped. Đây là kiểm thử theo phạm vi thay đổi, chưa phải toàn bộ Core suite.

Không thêm migration, dependency, queue hoặc `@Async`. Chưa gồm nhắc lịch đến hạn, cảnh báo sức khỏe tự động, push/email, thông báo nền tảng, xóa/đánh dấu tất cả, hoặc backfill công việc cũ. UC29 tổng thể chưa hoàn tất.
