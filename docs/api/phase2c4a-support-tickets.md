# Phase 2C.4a — Ticket hỗ trợ: tạo, danh sách và chi tiết

> Đây là checkpoint lịch sử. Hợp đồng ticket hiện tại cho FE nằm ở [lát cắt xác nhận/mở lại](phase2c4f-ticket-resolution.md) và [OpenAPI support](openapi-support-v1.yaml); thứ tự danh sách nay theo `updatedAt DESC`.

Trạng thái: hoàn tất slice tạo/list/detail, đã kiểm thử ngày 2026-09-15. Base path `/api/v1`.

Bổ sung tiếp theo: [Phase 2C.4b — phản hồi, phân công và trạng thái](phase2c4b-support-ticket-workflow.md) đã được triển khai. Các giới hạn và bằng chứng bên dưới mô tả riêng checkpoint 2C.4a.

## Quyền và phạm vi

- Thành viên đang hoạt động trong trang trại đang hoạt động được tạo và xem **ticket do chính mình tạo**. Chủ trang trại không được xem ticket của nhân viên chỉ nhờ vai trò chủ trại.
- `SUPER_ADMIN` dùng API admin để xem ticket hỗ trợ trên nền tảng, không cần membership và không được cấp thêm quyền xem dữ liệu chăn nuôi/chat nội bộ.
- Hiện áp dụng `TenantAccessPolicy` sẵn có: thành viên/trang trại bị vô hiệu hóa hoặc đình chỉ bị chặn ở API thành viên, kể cả tác giả ticket. Ngoại lệ hỗ trợ khi trang trại bị đình chỉ cần được chốt riêng; không tự nới quyền trong slice này.
- Ticket là văn bản thuần. Client phải render dưới dạng text, không chèn trực tiếp vào HTML.

## API

| Method/path | Headers hoặc filters | Kết quả |
|---|---|---|
| POST `/support-tickets` | Bearer token, `X-Farm-Id`, `Idempotency-Key` | 201, chi tiết ticket |
| GET `/support-tickets` | Bearer token, `X-Farm-Id`; `status`, `page`, `size` | 200, danh sách ticket của người gọi |
| GET `/support-tickets/{id}` | Bearer token, `X-Farm-Id` | 200, chi tiết ticket của người gọi |
| GET `/admin/support-tickets` | Bearer admin; `farmId`, `status`, `page`, `size` | 200, danh sách support |
| GET `/admin/support-tickets/{id}` | Bearer admin | 200, chi tiết support |

Ví dụ tạo:

```http
POST /api/v1/support-tickets
Authorization: Bearer <access_token>
X-Farm-Id: 11111111-1111-4111-8111-111111111111
Idempotency-Key: support-submit-01
Content-Type: application/json

{
  "title": "Không xem được thông báo",
  "content": "Ứng dụng không tải danh sách thông báo sau khi đăng nhập.",
  "category": "TECHNICAL",
  "priority": "NORMAL"
}
```

- `title`: bắt buộc, không chỉ khoảng trắng, tối đa 200 ký tự.
- `content`: bắt buộc, không chỉ khoảng trắng, tối đa 10000 ký tự.
- `category`: bắt buộc, `TECHNICAL | ACCOUNT | BILLING | OTHER`.
- `priority`: bắt buộc, `LOW | NORMAL | HIGH`.
- Loại vấn đề/ưu tiên là vocabulary triển khai ban đầu; báo cáo không quy định literal cụ thể.
- Server chuẩn hóa khoảng trắng đầu/cuối. `farmId`, `createdBy`, trạng thái, người xử lý và version không nhận từ body.
- Cùng farm/người gọi/route/key và cùng request chuẩn hóa: trả lại ticket cũ, không thêm ticket hay audit. Đổi nội dung với key cũ:409. Key 1..128 ký tự; lần gửi mới có chủ ý phải dùng key mới.

Ví dụ `data` chi tiết (ID/thời gian minh họa, không phải dữ liệu thật):

```json
{
  "id": "22222222-2222-4222-8222-222222222222",
  "farmId": "11111111-1111-4111-8111-111111111111",
  "createdBy": "33333333-3333-4333-8333-333333333333",
  "title": "Không xem được thông báo",
  "content": "Ứng dụng không tải danh sách thông báo sau khi đăng nhập.",
  "category": "TECHNICAL",
  "priority": "NORMAL",
  "status": "OPEN",
  "assignedAdminId": null,
  "createdAt": "2026-09-15T00:00:00Z",
  "updatedAt": "2026-09-15T00:00:00Z",
  "version": 0
}
```

Response bao ngoài là `ApiResponse`: `success`, `code`, `message`, `data`. List dùng `data.items` và `data.page` (`page`, `size`, `totalElements`, `totalPages`); **items không có `content`**. Mặc định page0/size20, size1..50, sắp xếp `createdAt DESC, id DESC`. Trang vượt cuối trả items rỗng nhưng giữ tổng số. Filter trạng thái nhận `OPEN | IN_PROGRESS | RESOLVED | CLOSED`; hiện API chỉ tạo `OPEN`, chưa cung cấp chuyển trạng thái.

## Lỗi

| HTTP | Code | Trường hợp |
|---|---|---|
| 400 | `INVALID_INPUT` | Thiếu tenant/key/body bắt buộc, enum sai, chuỗi quá dài hoặc page/size không hợp lệ |
| 401 | `UNAUTHORIZED` | Thiếu hoặc không còn phiên hợp lệ |
| 403 | `FORBIDDEN` | Không đủ quyền admin/member, membership/farm không hoạt động |
| 404 | `SUPPORT_TICKET_NOT_FOUND` | Không tồn tại hoặc không thuộc người gọi/farm đã chọn |
| 409 | `CONFLICT` | Cùng key nhưng khác request |
| 429 | `TOO_MANY_REQUESTS` | Vượt rate limit |

Rate limit dùng cơ chế Redis hiện có theo IP + endpoint: tạo10/phút, đọc120/phút. Nhiều người cùng IP chia sẻ quota; chưa có giới hạn theo tài khoản riêng.

## Persistence và giới hạn

- V30 thêm `support_tickets` theo FK báo cáo: `farm_id`, `created_by`, `assigned_admin_id` (nullable).
- Audit CREATE nằm trong `support_ticket_audit_logs`, cùng transaction với ticket và command receipt. Không copy nội dung ticket vào audit.
- Tái sử dụng `CattleCommandGuard`/`cattle_command_receipts` hiện đã dùng chung nhiều domain; không đổi tên hay refactor trong slice này.
- Chưa có replies, phân công admin, chuyển trạng thái/đóng ticket, file đính kèm, live support, farm chat hoặc notification. UC32/UC33 và Phase2 chưa hoàn tất.
- UC41 hiện vẫn chỉ đọc audit farm status/service plan; chưa thêm nguồn support vào danh sách toàn nền tảng.

## Kiểm thử

Đã chạy trên PostgreSQL16.14/Redis test riêng, Boot4.1.1; các lệnh Maven đều exit0:

- `SupportTicketIntegrationTest`: 9/9 — create/read, server-derived identity, creator-only privacy, admin, tenant/state restrictions, replay/conflict, pagination và validation.
- `SupportTicketTransactionIntegrationTest`: 3/3 — hai request đồng thời commit một ticket/audit/receipt; lỗi SQL duplicate audit được tiêm sau các INSERT thật khiến rollback toàn bộ; gọi service trực tiếp không vượt quyền admin. Không dùng outer test transaction; fixtures được dọn theo UUID riêng, executor được shutdown/await.
- `SupportTicketMigrationIntegrationTest`: 1/1 — migrate schema rỗng qua V1..V30 trong database test riêng, sau đó xóa đúng schema UUID tạm. Đã kiểm chứng upgrade schema test từ29 lên30 ở lần GREEN đầu.
- Hồi quy 47/47: `FoundationIntegrationTest`13, `ServicePlanAdminIntegrationTest`5, platform farm read7/status5/status transaction3/history6, platform audit6/snapshot2.
- Tổng cộng **60/60 test được chọn**, không failure/error/skip; không phải toàn bộ test suite backend.
- Review độc lập production/contract không phát hiện finding cần sửa. Reviewer đã đóng; không stage/commit/push.

Command suite (sau khi nạp biến môi trường test riêng):

```powershell
mvn -q -f services/core-service/pom.xml '-Dtest=SupportTicketIntegrationTest,SupportTicketTransactionIntegrationTest,PlatformAuditSnapshotIntegrationTest,PlatformAuditIntegrationTest,PlatformFarmAuditIntegrationTest,PlatformFarmStatusIntegrationTest,PlatformFarmStatusTransactionIntegrationTest,PlatformFarmReadIntegrationTest,FoundationIntegrationTest,ServicePlanAdminIntegrationTest' test
mvn -q -f services/core-service/pom.xml '-Dtest=SupportTicketMigrationIntegrationTest' test
```

Cảnh báo Mockito dynamic-agent/JVM hiện có vẫn xuất hiện; không sửa dependency ngoài phạm vi. Chưa kiểm thử thủ công Swagger/UI và chưa thực hiện security scan toàn backend trong lượt này.
