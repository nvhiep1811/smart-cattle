# Phase 2C.4b — Phản hồi, phân công và trạng thái ticket

> Đây là checkpoint lịch sử. Quy tắc thành viên phản hồi ticket `RESOLVED` đã thay đổi: phải xác nhận hoặc mở lại trước. Xem [hợp đồng mới cho FE](phase2c4f-ticket-resolution.md) và [OpenAPI support](openapi-support-v1.yaml).

Checkpoint tiếp theo: [Phase 2C.4c](phase2c4c-support-audit.md) đã đưa metadata audit ticket vào UC41. Phần phạm vi và bằng chứng bên dưới mô tả riêng thời điểm chốt 2C.4b.

Base path `/api/v1`. Bổ sung cho `phase2c4a-support-tickets.md`; không thay đổi contract tạo/list/detail. Quy tắc workflow được người dùng duyệt trước khi triển khai. Trạng thái kiểm chứng nằm cuối tài liệu.

## Quyền và trạng thái

- API thành viên yêu cầu Bearer token, `X-Farm-Id`, membership/farm đang hoạt động và **đúng người tạo ticket**. Chủ trại không có quyền xem/phản hồi ticket người khác. Ticket không thuộc phạm vi trả404 giống ticket không tồn tại.
- API admin yêu cầu `SUPER_ADMIN` cả ở controller và service. Admin vẫn hỗ trợ ticket của farm bị đình chỉ; không được cấp quyền vào dữ liệu chăn nuôi hoặc chat nội bộ.
- Phân công chỉ xác định trách nhiệm: admin khác vẫn được đọc, trả lời, chuyển trạng thái. Người nhận phải là `SUPER_ADMIN` đang hoạt động tại thời điểm phân công. Chưa có thao tác bỏ phân công; có thể chuyển sang admin hợp lệ khác.
- Admin chuyển `OPEN → IN_PROGRESS → RESOLVED → CLOSED`; được mở lại `RESOLVED → IN_PROGRESS`. Không nhảy bước, chuyển cùng trạng thái hay mở lại `CLOSED`.
- Phản hồi mới được gửi ở `OPEN`, `IN_PROGRESS`, `RESOLVED`; không tự đổi trạng thái. `CLOSED` chỉ đọc; retry phản hồi cũ không tạo dữ liệu nên vẫn được trả kết quả cũ sau khi kiểm tra quyền.

## Endpoints

| Method/path | Request | Response |
|---|---|---|
| POST `/support-tickets/{id}/messages` | Header tenant + idempotency key; body content | 201 `Message` |
| GET `/support-tickets/{id}/messages` | Header tenant; page/size | 200 `PageResponse<Message>` |
| POST `/admin/support-tickets/{id}/messages` | Header idempotency key; body content | 201 `Message` |
| GET `/admin/support-tickets/{id}/messages` | page/size | 200 `PageResponse<Message>` |
| PATCH `/admin/support-tickets/{id}/assignment` | assignedAdminId, expectedVersion | 200 chi tiết ticket |
| PATCH `/admin/support-tickets/{id}/status` | status, expectedVersion | 200 chi tiết ticket |

Tất cả response dùng `ApiResponse` hiện có (`success/code/message/data`).

### Phản hồi

```http
POST /api/v1/support-tickets/22222222-2222-4222-8222-222222222222/messages
Authorization: Bearer <token>
X-Farm-Id: 11111111-1111-4111-8111-111111111111
Idempotency-Key: ticket-reply-01
Content-Type: application/json

{"content":"Tôi đã thử đăng nhập lại nhưng vẫn gặp lỗi."}
```

`content` bắt buộc, tối đa10000 ký tự, không chỉ khoảng trắng và không chứa NUL. Server strip khoảng trắng đầu/cuối. Nội dung là text thuần, UI phải render text an toàn, không chèn HTML trực tiếp. `Idempotency-Key` bắt buộc, 1..128 ký tự, không chỉ khoảng trắng/NUL; key không được strip.

Idempotency scope: `ticketId + senderUserId + key`, dùng chung route member/admin nếu một tài khoản được phép dùng cả hai. Cùng nội dung chuẩn hóa trả lại message cũ201, không tăng version/audit; khác nội dung409. Quyền luôn được kiểm tra lại trước replay. Chưa hỗ trợ sửa/xóa phản hồi hay attachment.

Ví dụ `data` (ID/thời gian minh họa):

```json
{
  "id":"44444444-4444-4444-8444-444444444444",
  "ticketId":"22222222-2222-4222-8222-222222222222",
  "senderUserId":"33333333-3333-4333-8333-333333333333",
  "content":"Tôi đã thử đăng nhập lại nhưng vẫn gặp lỗi.",
  "sequence":1,
  "createdAt":"2026-09-15T00:00:00Z"
}
```

Danh sách sắp xếp `sequence ASC`. Sequence lấy từ version mới của ticket nên có thể có khoảng trống giữa các phản hồi (do đổi trạng thái/phân công). Page mặc định0, size20, tối đa50; trang vượt cuối có items rỗng nhưng giữ tổng số.

### Phân công và trạng thái

```json
{"assignedAdminId":"55555555-5555-4555-8555-555555555555","expectedVersion":0}
```

```json
{"status":"IN_PROGRESS","expectedVersion":1}
```

`expectedVersion` bắt buộc, không âm. **Mọi phản hồi mới, phân công và đổi trạng thái đều tăng version**; client lấy lại chi tiết ticket khi gặp409. PATCH không dùng idempotency key: retry với version cũ trả409, không thực hiện lần thứ hai. Phân công lại cùng người trả409. Ticket CLOSED không nhận phân công mới.

## Lỗi và giới hạn

- 400 `INVALID_INPUT`: thiếu/không hợp lệ request, tenant/key, page/size, assignee không phải admin hoạt động.
- 401 `UNAUTHORIZED`: thiếu/không còn phiên hợp lệ.
- 403 `FORBIDDEN`: không đủ quyền role/membership/farm.
- 404 `SUPPORT_TICKET_NOT_FOUND`: ticket không có hoặc không thuộc phạm vi người gọi.
- 409 `CONFLICT`: version cũ, transition không hợp lệ, ticket đóng, cùng assignee hoặc key đã dùng với nội dung khác.
- 429 `TOO_MANY_REQUESTS`: rate limit Redis theo IP + endpoint; ghi30/phút, đọc120/phút. Đây không phải quota riêng theo tài khoản.

## Persistence và transaction

V31 thêm `support_ticket_messages`, mở rộng audit cho `REPLY/ASSIGN/CHANGE_STATUS`, giữ unique CREATE bằng partial index; không rewrite V30. Mỗi thay đổi có audit theo version; audit chỉ chứa metadata trạng thái/phân công, không copy nội dung phản hồi.

Writer khóa ticket trước khi kiểm tra trạng thái/version/idempotency và giữ khóa đến commit. Member giữ thứ tự guard farm → ticket. Từ [Phase 2C.4e](phase2c4e-ticket-notifications.md), admin lấy khóa KEY SHARE trên farm trước khóa ticket để tránh deadlock với khóa ngoại khi ghi thông báo; không yêu cầu farm ACTIVE, nên vẫn xử lý được ticket của farm bị đình chỉ. Phân công giữ share-lock trên user nhận để kiểm tra vai trò/trạng thái nhất quán trong transaction. Ghi message/cập nhật ticket/audit cùng transaction; lỗi audit rollback thay đổi.

Ngoài slice: chỉnh category/priority sau khi tạo, thông báo ticket, audit support trong UC41, live support, farm chat, UI integration. Chưa đánh dấu toàn bộ UC33 hoặc Phase2 hoàn tất.

## Kiểm chứng

Đã kiểm chứng ngày 2026-09-15 trên PostgreSQL/Redis test cục bộ (cổng 55432/56379), không dùng database ứng dụng. Maven exit code 0; **43 tests, 0 failures, 0 errors, 0 skipped** trong lượt kiểm thử chọn lọc:

| Test class | Số test |
|---|---:|
| SupportTicketWorkflowIntegrationTest | 7 |
| SupportTicketWorkflowTransactionIntegrationTest | 7 |
| SupportTicketWorkflowMigrationIntegrationTest | 1 |
| SupportTicketIntegrationTest | 9 |
| SupportTicketTransactionIntegrationTest | 3 |
| FoundationIntegrationTest | 13 |
| PlatformFarmStatusTransactionIntegrationTest | 3 |

Workflow API có bằng chứng RED trước triển khai (7 tests thất bại do chưa có routes), sau đó GREEN. Lượt cuối bao gồm quyền riêng tư, retry, trạng thái, rollback khi audit lỗi, phản hồi đồng thời, creator phản hồi đồng thời admin đóng ticket và assignment đồng thời/stale. Migration test chạy từ schema trống tới V31 rồi xóa schema test riêng; chưa phải kiểm thử nâng cấp trên bản sao dữ liệu production.

Review độc lập đã đóng hai nhận xét thiếu coverage sau khi bổ sung test member-reply/admin-close và concurrent/stale assignment; không có finding mới trong phần bổ sung. Đây là kiểm thử chọn lọc, không phải toàn bộ backend hay kiểm chứng UI. Chưa commit/push; các phần ngoài slice nêu trên vẫn còn mở.
