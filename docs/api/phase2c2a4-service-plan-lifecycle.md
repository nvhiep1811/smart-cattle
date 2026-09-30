# Phase 2C.2a.4 — Chỉnh sửa và phát hành gói dịch vụ

## Phạm vi

Slice này hoàn thiện vòng đời quản trị catalog trước khi triển khai checkout:

- `PUT /api/v1/admin/service-plans/{id}` cập nhật cấu hình gói đang ở trạng thái `DISABLED`.
- `PATCH /api/v1/admin/service-plans/{id}/status` chuyển gói giữa `ACTIVE` và `DISABLED`.
- Phản hồi quản trị bổ sung `version` để chống ghi đè khi nhiều quản trị viên cùng thao tác.
- Mọi thay đổi thành công được ghi audit cùng transaction với thay đổi gói.

## Quy tắc nghiệp vụ

- Chỉ `SUPER_ADMIN` được thực hiện các endpoint này.
- `expectedVersion` bắt buộc và phải không âm. Server khóa dòng gói bằng `FOR UPDATE`, kiểm tra phiên bản rồi mới cập nhật và tăng phiên bản.
- Chỉ gói không mặc định, đang `DISABLED` và chưa từng được tham chiếu bởi `subscription_orders` hoặc `farm_subscriptions` mới được sửa cấu hình.
- `code` không được thay đổi. Mọi đơn hàng và lịch sử subscription, kể cả bản ghi đã hết hạn, đều chặn sửa cấu hình để nội dung gói không lệch với offer đã lưu khi khách mua.
- Khi chuyển sang `ACTIVE`, gói phải có currency `VND`, giá nguyên dương và kỳ hạn tháng dương.
- Chuyển sang `DISABLED` chỉ gỡ gói khỏi catalog công khai; không hủy, không sửa và không làm mất subscription hiện có.
- Gói mặc định được bảo vệ khỏi thao tác đổi trạng thái.
- Gửi lại đúng trạng thái hiện tại với đúng phiên bản là no-op, không tăng version và không tạo thêm audit.
- Phiên bản cũ, gói không tồn tại, gói mặc định hoặc vi phạm quy tắc trên đều trả lỗi có cấu trúc; không có thay đổi một phần.

## Dữ liệu và audit

`V21__service_plan_lifecycle.sql` bổ sung `service_plans.version` với giá trị mặc định `0` và mở rộng tập action audit bằng `UPDATE_DRAFT` và `CHANGE_STATUS`. Audit lưu snapshot `before`/`after` của cấu hình, trạng thái và version. Các migration V2–V20 và dữ liệu subscription hiện có được giữ nguyên.

## Kiểm thử

`ServicePlanLifecycleIntegrationTest` xác nhận:

- sửa, phát hành và vô hiệu hóa theo version;
- stale version không được ghi đè và không tạo audit thừa;
- subscription vẫn tồn tại khi gói bị vô hiệu hóa, đồng thời mọi lịch sử subscription chặn sửa cấu hình;
- bảo vệ gói mặc định, cấu hình phát hành chưa đủ và gói đã phát hành;
- xác thực request, 401/403/404/409 và quyền `SUPER_ADMIN`.

Rà soát bổ sung ngày 13/09/2026:

- Hai transaction/connection độc lập cạnh tranh cùng phiên bản (`update/update` và `update/changeStatus`); test quan sát `pg_blocking_pids` trước khi cho transaction đầu commit, rồi xác nhận conflict, version cuối bằng 1 và chỉ một audit.
- Lỗi khóa ngoại tại audit sau UPDATE được kiểm tra riêng cho `update` và `changeStatus`, ngoài transaction bao ngoài của test. Transaction đọc mới xác nhận cấu hình, trạng thái, giá và version được rollback, không có audit thừa.
- Bổ sung status no-op, mã gói bất biến, validation cấu hình lồng nhau và thiếu `expectedVersion` ở cả hai endpoint.
- Worker được kết thúc trong `finally`; fixture đã commit được dọn theo UUID gói và username duy nhất của test. Lỗi audit được xác nhận bằng SQLSTATE `23503` và constraint `service_plan_audit_logs_actor_id_fkey`.

Lần xác minh cuối: Maven exit 0; lifecycle 11 tests và regression admin/catalog/subscription 17 tests, tổng 28 tests, 0 failures, 0 errors, 0 skipped. Test dùng container riêng hiện có `smartcattle-phase2c-pg`/`smartcattle-phase2c-redis` trên loopback 55432/56379, database `smartcattle_test`, schema `phase1b_verify_final`, Redis DB15. Spring Boot giữ 4.1.1. Flyway xác nhận schema đã ở V21; lượt này không kiểm thử riêng đường nâng cấp V20 → V21 với dữ liệu cũ. Chưa thực hiện giao dịch PayOS thật.

Checkout, snapshot giá/kỳ hạn/quyền lợi của đơn thanh toán, webhook PayOS và enforcement entitlement vẫn thuộc các slice tiếp theo.
