# Phase 2C.6a — Trao đổi nội bộ trang trại (UC30)

## Trạng thái và phạm vi

Lát cắt này cung cấp nền tảng REST cho UC30: thành viên trang trại có thể tạo
hội thoại trực tiếp hoặc hội thoại nhóm, xem các hội thoại mình tham gia, xem
thành viên và gửi/đọc tin nhắn. `BCKL.pdf` là nguồn quyết định nghiệp vụ; migration
V35, code và contract OpenAPI phải thống nhất với mô hình đó.

Chỉ `FARM_OWNER` và `FIELD_WORKER` thuộc cùng trang trại được tham gia. `SUPER_ADMIN`
không có quyền mặc định đối với chat nội bộ và không có Admin API cho UC30. Server
tự lấy actor, membership, sequence, timestamp và trạng thái tin nhắn; client không
được dùng các trường này để vượt qua tenant boundary.

Lát cắt hiện tại chưa bao gồm WebSocket/SSE, realtime delivery, presence, typing,
read receipt, push/email notification, gọi thoại/video, tệp đính kèm, sửa/xóa tin,
rời nhóm, thêm/xóa thành viên sau khi tạo, tìm kiếm toàn văn hoặc chat xuyên trang
trại. Không tạo service riêng, message broker, CQRS database hay gọi AI/payment
provider trong transaction chat.

## API contract

Base path: `/api/v1`. Tất cả route yêu cầu Bearer JWT và `X-Farm-Id`; lệnh tạo
hội thoại và gửi tin nhắn yêu cầu thêm `Idempotency-Key` dài 1–128 ký tự, không
trắng và không chứa NUL.

| Method | Path | Kết quả |
|---|---|---|
| POST | `/farm-chat/conversations` | Tạo `DIRECT` hoặc `GROUP`, trả `ApiResponse<Conversation>` với HTTP 201 |
| GET | `/farm-chat/conversations` | Danh sách conversation của member, trả `PageResponse<Conversation>` |
| GET | `/farm-chat/conversations/{id}` | Chi tiết conversation trong phạm vi member |
| GET | `/farm-chat/conversations/{id}/members` | Danh sách active member cần cho giao diện chat |
| POST | `/farm-chat/conversations/{id}/messages` | Gửi/replay message, trả HTTP 201 |
| GET | `/farm-chat/conversations/{id}/messages` | Lịch sử theo `sequence ASC` |

OpenAPI tách riêng tại [`openapi-farm-chat-v1.yaml`](openapi-farm-chat-v1.yaml)
và được tham chiếu từ [`openapi-core-v1.yaml`](openapi-core-v1.yaml). Response
dùng `ApiResponse`; các danh sách dùng `data.items` và `data.page`, mặc định
`page=0`, `size=20`, tối đa 50.

## Quy tắc nghiệp vụ và bảo mật

- Request tạo nhận `memberMembershipIds` là danh sách target; server tự thêm actor.
  `DIRECT` nhận đúng một target và `GROUP` nhận từ một đến 49 target, tương ứng
  tổng số thành viên từ 2 đến 50.
- Target phải là membership `ACTIVE`, user enabled và thuộc đúng farm đang chọn.
  Farm phải `ACTIVE`. Target là `SUPER_ADMIN`, target khác farm hoặc target không
  còn hợp lệ bị từ chối.
- `DIRECT` không có title và chỉ có một cặp active duy nhất trong farm. `GROUP`
  bắt buộc title sau trim dài 1–160 ký tự.
- Nội dung tin nhắn sau trim dài 1–10.000 ký tự và không chứa NUL. `senderMembershipId`,
  `sequence`, `sentAt` và `messageStatus` do server xác định.
- Quyền được kiểm tra trước khi replay idempotency. Cùng actor/conversation/key với
  cùng content trả lại resource cũ; dùng lại key với content khác trả 409.
- Lỗi ngoài phạm vi conversation dùng cùng mã `FARM_CHAT_CONVERSATION_NOT_FOUND`
  và HTTP 404; payload sai là 400, thiếu/không hợp lệ auth là 401/403, conflict là
  409 và vượt giới hạn là 429. Không trả SQL, stack trace, command key hoặc dữ liệu
  idempotency nội bộ.
- Rate limit theo IP và prefix riêng: create 10/phút, send 60/phút, read 120/phút.
  Đây là giới hạn route hiện có, không phải quota tài khoản.

## Persistence và concurrency

Migration [`V35__farm_chat.sql`](../../services/core-service/src/main/resources/db/migration/V35__farm_chat.sql)
tạo ba bảng:

- `farm_chat_conversations`: farm, creator, loại conversation, title, trạng thái,
  direct-pair key, sequence counter và timestamps; partial unique index ngăn
  duplicate direct pair.
- `farm_chat_members`: liên kết conversation với `farm_memberships`, unique
  `(conversation_id, membership_id)`.
- `farm_chat_messages`: sender membership, content, sequence, idempotency key,
  sent time và status; unique sequence cùng unique sender/key bảo vệ retry và thứ tự.

Các command khóa theo thứ tự `farm -> conversation -> domain/receipt`, dùng
transaction để ghi parent, member rows, message và receipt. Hai request tạo cùng
direct pair chỉ tạo một conversation; concurrent send cấp sequence liên tục. Read
list/history dùng snapshot `REPEATABLE_READ` khi cần lấy count cùng danh sách. Không
gọi network, AI, payment hoặc async background task trong transaction chat.

## Kiểm tra lát cắt

Đã thêm contract/integration/transaction/migration test cho authorization, tenant
isolation, validation, idempotency, duplicate direct pair, concurrent sequence,
rollback và V34→V35. Source test và SQL đã được rà soát tĩnh.

Xác minh lại ngày 2026-09-19: Maven chạy thành công qua quyền thực thi được cấp.
18 tests chat đạt (12 HTTP contract, 5 transaction/concurrency, 1 migration V34→V35).
Regression support/notification đạt 48 tests; PayOS verifier/webhook/settlement
đạt 25 tests, bao gồm trường hợp thiếu `success` ở envelope. Tổng hai lượt là
91 tests, không failure/error/skip, cả hai Maven exit 0. Đây là test tự động;
không thực hiện thanh toán thật trong lượt xác minh này.

Môi trường: PostgreSQL test `127.0.0.1:55432/smartcattle_test`, schema
`phase1b_verify_final` và schema migration tạm; Redis test `127.0.0.1:16379`, DB15.
Spring Boot giữ 4.1.1; JVM chạy test là Java 23.0.2, chưa xác minh riêng runtime
Java 21 trong lượt này. Hai tiến trình JVM test đã kết thúc. Không tạo/xóa container,
stage, commit hoặc push. Log nằm trong `services/core-service/target/phase2-resume-verification.log`
và `services/core-service/target/phase2-chat-regression.log` (build artifacts).

Các phần realtime, notification producer, member lifecycle, attachment, search,
UI integration và offline chat để ở các lát cắt sau; tài liệu này chỉ xác nhận REST
persistence foundation, không tuyên bố UC30 hoặc toàn bộ Phase 2 đã hoàn tất.
