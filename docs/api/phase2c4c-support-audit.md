# Phase 2C.4c — Audit ticket trong nhật ký nền tảng

Bổ sung contract: [Phase 2C.4d](phase2c4d-ticket-classification.md) thêm action `UPDATE_CLASSIFICATION` cho nguồn SUPPORT_TICKET. Bảng action và bằng chứng bên dưới mô tả checkpoint 2C.4c trước phần bổ sung này.

## Contract

Mở rộng `GET /api/v1/admin/audit-logs` của Phase 2C.3d với nguồn `SUPPORT_TICKET`, đọc từ `support_ticket_audit_logs` hiện có. Không tạo bảng, migration hoặc ghi thêm audit khi đọc.

| source | targetId | action |
|---|---|---|
| FARM_STATUS | ID trang trại | CHANGE_STATUS |
| SERVICE_PLAN | ID gói dịch vụ | CREATE_DRAFT, UPDATE_DRAFT, CHANGE_STATUS |
| SUPPORT_TICKET | ID ticket | CREATE, REPLY, ASSIGN, CHANGE_STATUS |

Ví dụ: `GET /api/v1/admin/audit-logs?source=SUPPORT_TICKET&targetId=<ticket-uuid>&page=0&size=20`.

- Chỉ `SUPER_ADMIN` được truy cập, kiểm tra tại controller và service. Người tạo ticket, chủ trại và nhân viên không có quyền đọc nhật ký nền tảng dù truyền ID ticket của mình hoặc `X-Farm-Id`.
- Bộ lọc `source`, `targetId`, `actorId` kết hợp AND. Bỏ `source` hoặc truyền chuỗi rỗng sẽ đọc cả ba nguồn. Giá trị khác ba nguồn trên trả 400 `INVALID_INPUT`.
- Response giữ `ApiResponse<PageResponse<PlatformAuditView>>`. Mỗi item chỉ gồm `id`, `source`, `targetId`, `actorId`, `action`, `createdAt` (UTC Instant). Định danh sự kiện là cặp `(source, id)`.
- Không trả tiêu đề, nội dung ticket/phản hồi, detail JSON, thông tin hồ sơ hay dữ liệu nghiệp vụ trang trại. Không join bảng tin nhắn hoặc bảng người dùng để mở rộng payload.
- Giữ `page` từ 0, `size` 1..50 (mặc định 20), thứ tự `created_at DESC, source ASC, id ASC`. Khi timestamp bằng nhau, FARM_STATUS trước SERVICE_PLAN trước SUPPORT_TICKET; không phải thứ tự nhân quả giữa các phân hệ.
- List/count dùng chung nguồn UNION ALL, bộ lọc tham số hóa và transaction read-only/repeatable-read. Trang vượt cuối có danh sách rỗng nhưng giữ tổng số; ID hợp lệ không có sự kiện trả kết quả rỗng.
- Giữ lỗi 401/403 cho xác thực/phân quyền và 400 cho bộ lọc/phân trang sai. Không thay đổi quyền, trạng thái hoặc luồng ghi ticket của 2C.4a–b.

Phụ thuộc persistence V30/V31 đã có. Không đồng nghĩa UC41 đã bao phủ mọi sự kiện hệ thống; audit auth/role/payment và các nguồn khác vẫn cần đánh giá riêng. Chưa đo tải lịch sử lớn hoặc tích hợp UI.

## Kiểm chứng

Ngày 2026-09-15: RED trước triển khai có 4 tests mới chạy, 3 thất bại đúng vì nguồn chưa được hỗ trợ/tổng số thiếu ticket; test quyền truy cập đã pass. Sau thay đổi, Maven exit 0 với **35 tests chọn lọc pass, 0 failures/errors/skips**:

- PlatformSupportAuditIntegrationTest: 4.
- PlatformAuditIntegrationTest: 6.
- PlatformAuditSnapshotIntegrationTest: 2.
- SupportTicketIntegrationTest: 9.
- SupportTicketWorkflowIntegrationTest: 7.
- SupportTicketWorkflowTransactionIntegrationTest: 7.

Lượt chạy dùng PostgreSQL/Redis test cục bộ hiện có (55432/56379), database `smartcattle_test`, schema `phase1b_verify_final`, Redis DB15. Không tạo container hoặc migration mới. Các fixture của test mới rollback cùng transaction; tiến trình test đã kết thúc.

Review độc lập không phát hiện issue must-fix; reviewer đã đóng. Giới hạn coverage: test concurrent snapshot và UUID tie-break cùng nguồn hiện dùng SERVICE_PLAN, chưa có biến thể riêng SUPPORT_TICKET; ba nguồn dùng chung truy vấn và transaction. Không tuyên bố đã chạy toàn bộ backend, kiểm thử tải hay UI.

Đã giữ nguyên 147 file staged trước lượt này; chưa stage/commit/push. Production chỉ đổi nguồn UNION ALL trong PlatformAuditRepository và allowlist trong PlatformAuditService; không đổi controller, DTO hoặc writer support.
