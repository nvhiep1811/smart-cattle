# Phase 2C.5a — Support Conversations (UC31)

## Trạng thái

Đã triển khai REST support conversation trong Core Service trên nhánh hiện tại. Lát cắt này chỉ cung cấp nền tảng hội thoại lưu trữ và trao đổi tin nhắn giữa người mở với `SUPER_ADMIN`; chưa phải module support realtime hoàn chỉnh.

Phạm vi được tách khỏi support ticket và farm chat. Không có WebSocket/SSE, presence, typing, read receipt, push/email, attachment, sửa/xóa tin, đóng/mở lại hội thoại hoặc tự động chuyển hội thoại thành ticket.

## Endpoint

Base path: `/api/v1`.

| Method | Path | Quyền và request |
|---|---|---|
| POST | `/support-conversations` | Member thuộc farm ACTIVE; bắt buộc `X-Farm-Id`, `Idempotency-Key`, body `{ "content": "..." }`. Tạo conversation và tin nhắn đầu tiên trong cùng transaction. |
| GET | `/support-conversations` | Member; bắt buộc `X-Farm-Id`, `page`, `size` tùy chọn. Chỉ liệt kê conversation do chính người đó mở trong farm. |
| GET | `/support-conversations/{id}` | Member; bắt buộc `X-Farm-Id`. Chỉ đọc được conversation do chính người đó mở trong đúng farm. |
| POST | `/support-conversations/{id}/messages` | Member là người mở; bắt buộc `X-Farm-Id`, `Idempotency-Key`, body content. |
| GET | `/support-conversations/{id}/messages` | Member là người mở; bắt buộc `X-Farm-Id`, `page`, `size` tùy chọn. Tin nhắn theo `sequence ASC`. |
| GET | `/admin/support-conversations` | `SUPER_ADMIN`; `farmId`, `page`, `size` tùy chọn. Không nhận `X-Farm-Id` để tránh suy ra quyền admin từ tenant header. |
| GET | `/admin/support-conversations/{id}` | `SUPER_ADMIN`; đọc theo conversation ID. |
| POST | `/admin/support-conversations/{id}/messages` | `SUPER_ADMIN`; bắt buộc `Idempotency-Key`, body content. Có thể xử lý conversation của farm đang bị đình chỉ. |
| GET | `/admin/support-conversations/{id}/messages` | `SUPER_ADMIN`; `page`, `size` tùy chọn. |

Mọi response dùng `ApiResponse`; kết quả danh sách dùng `PageResponse`. `POST` thành công trả HTTP 201.

## Contract và validation

- `content` là text thuần, sau khi `strip` phải còn 1..10000 ký tự và không chứa NUL. Không nhận HTML, URL hay file đính kèm.
- `Idempotency-Key` dài 1..128 ký tự, không trắng hoặc NUL; key được giữ nguyên, còn content được chuẩn hóa trước khi so sánh.
- `Conversation` trả `id`, `farmId`, `openedBy`, `createdAt`, `updatedAt`, `messageCount`.
- `Message` trả `id`, `conversationId`, `senderUserId`, `content`, `sequence`, `createdAt`; không trả `command_key` hoặc metadata idempotency nội bộ.
- Phân trang mặc định `page=0`, `size=20`, tối đa 50. Conversation sắp `created_at DESC, id DESC`; message sắp `sequence ASC`.
- Cùng actor, scope, conversation và key với cùng content sẽ replay kết quả cũ. Dùng lại key với content khác trả 409. Quyền được kiểm tra trước replay.
- Lỗi chính: 400 `INVALID_INPUT`, 401 `UNAUTHORIZED`, 403 `FORBIDDEN`, 404 `SUPPORT_CONVERSATION_NOT_FOUND`, 409 `CONFLICT`, 429 `TOO_MANY_REQUESTS`.

## Quyền và riêng tư

- Member request yêu cầu user enabled, farm ACTIVE và membership ACTIVE. Member chỉ đọc/gửi trong conversation có cùng `farm_id` và `opened_by` là chính mình.
- Owner, worker khác hoặc thành viên farm khác không thể đọc conversation của worker; trường hợp conversation không thuộc phạm vi trả 404 để không làm lộ dữ liệu.
- Admin API được bảo vệ ở cả controller và service bằng `SUPER_ADMIN`. Admin không nhận quyền truy cập dữ liệu chăn nuôi chi tiết, chat nội bộ hoặc dữ liệu ngoài support conversation.
- `openedBy`, `senderUserId`, `farmId`, sequence và timestamp đều do server xác định; client không được điều khiển các trường này.
- Rate limit theo IP và prefix riêng: mở 10/phút, gửi 30/phút, đọc 120/phút. Đây không phải quota theo tài khoản.

## Transaction và dữ liệu

Migration: [`V34__support_conversations.sql`](../../services/core-service/src/main/resources/db/migration/V34__support_conversations.sql).

- `support_conversations` lưu farm, người mở và `last_sequence`. Hai bảng có index cho member/admin listing.
- `support_messages` lưu conversation, người gửi, nội dung, sequence và metadata idempotency. `command_scope` nhận `CREATE` hoặc `MESSAGE`; đây là trường kỹ thuật để tách key của tin mở đầu khỏi key tin nhắn sau, không xuất hiện trong DTO.
- Unique `(conversation_id, sequence)` bảo vệ thứ tự; unique `(conversation_id, sender_user_id, command_scope, command_key)` bảo vệ replay trong đúng scope.
- Mở conversation tạo parent, tin nhắn sequence 1 và command receipt trong transaction. Lỗi ghi tin nhắn hoặc receipt rollback toàn bộ.
- Gửi tin khóa farm/conversation theo thứ tự nhất quán, kiểm tra replay trước khi cấp `last_sequence + 1`, rồi INSERT message và UPDATE counter trong cùng transaction. Concurrent member/admin sends không tạo trùng sequence.
- Không gọi mạng/AI trong transaction và không dùng async ở lát cắt này.

## Kiểm thử

Đã chạy trên PostgreSQL disposable `jdbc:postgresql://127.0.0.1:55432/smartcattle_test`, Redis `127.0.0.1:16379`, DB15; giữ nguyên container test để tái sử dụng.

| Test scope | Kết quả |
|---|---:|
| `SupportConversationIntegrationTest` | 7/7 |
| `SupportConversationTransactionIntegrationTest` | 5/5 |
| `SupportConversationMigrationIntegrationTest` | 1/1 |
| Support/inbox/notification/reminder/auth regression chọn lọc | 93/93 |

Tổng lượt regression chọn lọc có 93 test, 0 failure, 0 error, 0 skipped trên 18 test class. Migration test tạo schema UUID riêng, đi từ V30 đến V34, xác nhận ticket cũ còn nguyên và các unique constraint V34 tồn tại, sau đó drop đúng schema được tạo. Các fixture và executor cạnh tranh đã được dọn sau test.

Cảnh báo Mockito/Byte Buddy tự attach agent vẫn xuất hiện trên JDK hiện tại nhưng không làm test thất bại. Chưa stage, commit hoặc push; các thay đổi staged trước đó được giữ nguyên.
