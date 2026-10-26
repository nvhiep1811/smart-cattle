# Bàn giao: Yêu cầu từ hiện trường (field requests)

Ngày 23/10/2026 · Thiết kế: [spec](../superpowers/specs/2026-10-23-field-requests-design.md) · Hợp đồng: [OpenAPI](openapi-field-requests-v1.yaml)

## Làm gì

Trại viên gửi đề nghị có cấu trúc (chuyển chuồng, cách ly, xin vật tư); chủ trại quyết ở một chỗ. Quyền ghi sổ không
mở rộng: quyết định của chủ trại gọi lại đúng hai lệnh chỉ dành cho chủ trại đang có, trong cùng giao dịch và khoá farm:

- `assign` → `WorkTaskLifecycleService.create` (việc STANDALONE, cùng luật khung giờ/trùng lịch, chủ trại chọn người).
- `record` → `CattleService.move` cho từng con, khoá idempotency `field-request:{id}:{cattleId}`.

Không sửa code cũ: chỉ thêm package `domain/fieldrequest` (controller / dto / repository / service) và migration
`V120__field_requests.sql`.

## Luồng FE

1. Trại viên: `POST /api/v1/field-requests` (JWT, `X-Farm-Id`, `Idempotency-Key`). Khẩn cấp đã chuyển rồi thì gửi
   `alreadyMovedAt` (≤ 7 ngày, không ở tương lai).
2. Chủ trại: `GET /api/v1/field-requests?status=PENDING` cho tab "Yêu cầu" và mục chuông. Trại viên gọi cùng route chỉ
   thấy yêu cầu của mình.
3. Quyết định (gửi `expectedVersion` = `version` vừa đọc):
   - `assign` `{assignedMembershipId, scheduledAt, busyUntil, dueAt?, priority?, note?}` → `ASSIGNED`, có `workTaskId`.
   - `record` `{movedAt?}` → `COMPLETED`, sổ chuyển chuồng ghi `recordedMovedAt`. Nếu đã giao việc mà việc chưa
     `COMPLETED` → 409; nếu đã xong, giờ ghi là `completedAt` của việc.
   - `order` (SUPPLY) `{note?}` → `COMPLETED`; `reject` `{reason}` → `REJECTED`; trại viên `cancel` khi còn `PENDING`.
4. Thông báo in-app loại `WORK`, `related_resource_type='FIELD_REQUEST'`: yêu cầu mới → chủ trại; có quyết định →
   người gửi (theo `notification_preferences`).

## Lỗi

400 dữ liệu sai (bò không thuộc farm/không ACTIVE, chuồng sai, trộn trường SUPPLY với chuyển chuồng);
403 sai vai trò; 404 không thấy (trại viên khác, farm khác); 409 sai trạng thái, sai `expectedVersion`, bò đã ở
chuồng đích, hoặc khoá idempotency dùng với body khác.

## Kiểm chứng

`FieldRequestIntegrationTest` (schema riêng `field_request_verify`): 2 kịch bản, 0 lỗi; đã thử cố ý làm sai giờ ghi
khẩn cấp thì test bắt được. `WorkTaskLifecycleAuthorizationTest`, `NotificationInboxIntegrationTest` qua trên cùng
schema có V120. `CattleLifecycleIntegrationTest` / `BarnSlotIntegrationTest` dùng schema chung cũ đang lỗi checksum
từ trước (V104–V108), cần dọn schema test rồi chạy lại.

## Chưa làm

Ảnh đính kèm (nối `attachments`), loại push đồng bộ offline cho mobile, phiếu mua vật tư thật, giới hạn trại viên theo
chuồng phụ trách.

## Lưu ý migration

Đã merge `refactor/backend-module-boundaries` (25/10/2026). Thứ tự migration phía sau V117 của backend (V112 vẫn bỏ trống):
V118 barn layout, V119 cattle slots, V120 field requests, V121 worker profiles, V122 worker profile cascade, V123 diagnosis lesion location.
