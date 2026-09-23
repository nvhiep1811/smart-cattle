# Phase 2C.4d — Phân loại ticket hỗ trợ

Checkpoint tiếp theo: [Phase 2C.4e](phase2c4e-ticket-notifications.md) đã bổ sung thông báo trong ứng dụng cho người tạo khi admin phản hồi hoặc chuyển trạng thái. Phạm vi và kết quả dưới đây ghi nhận riêng thời điểm chốt 2C.4d.

## Phạm vi và API

`PATCH /api/v1/admin/support-tickets/{id}/classification` cho `SUPER_ADMIN` cập nhật loại vấn đề và mức ưu tiên. Bổ sung nghiệp vụ phân loại của UC33, không thay đổi người tạo, tiêu đề/nội dung, trạng thái hoặc người phụ trách.

```json
{"category":"BILLING","priority":"HIGH","expectedVersion":0}
```

- Cả ba trường bắt buộc. `category`: TECHNICAL/ACCOUNT/BILLING/OTHER; `priority`: LOW/NORMAL/HIGH; `expectedVersion` là số nguyên không âm.
- Trả 200 `ApiResponse<SupportTicketDtos.Detail>` theo cấu trúc chi tiết ticket hiện có. Version tăng một cho mỗi thay đổi thành công; `updatedAt` được cập nhật.
- Cho phép khi OPEN, IN_PROGRESS hoặc RESOLVED; CLOSED chỉ đọc. Cập nhật riêng một thuộc tính bằng cách gửi giá trị hiện tại của thuộc tính còn lại.
- Cả hai giá trị không đổi trả 409, không tăng version/audit. Version cũ trả 409; client tải lại chi tiết trước khi quyết định gửi lại. Không dùng Idempotency-Key cho PATCH này, giống status/assignment.
- Quyền kiểm tra ở controller và service. Creator/owner/worker không được tự phân loại qua API admin. Admin vẫn hỗ trợ farm bị đình chỉ; X-Farm-Id không cấp thêm quyền hoặc giới hạn phạm vi quản trị support.
- Rate limit dùng Redis/helper hiện có: 30 request/60 giây theo khóa IP + endpoint `support_classification`, không phải quota theo tài khoản.

## Lưu trữ và lỗi

Dùng khóa ticket `FOR UPDATE` chung với workflow hiện có. Chỉ đọc giá trị phân loại cũ sau khi có khóa; kiểm tra version/CLOSED rồi update theo ID + version. Update ticket và insert audit trong cùng transaction. Audit lỗi sẽ rollback toàn bộ update.

Audit action `UPDATE_CLASSIFICATION`, chứa `from_version`, `to_version` và detail `fromCategory`, `toCategory`, `fromPriority`, `toPriority`. Không sao chép nội dung ticket/phản hồi. UC41 trả action này với sáu trường metadata hiện có; không trả raw detail.

- V32 mở rộng check constraint action; giữ các action CREATE/REPLY/ASSIGN/CHANGE_STATUS.
- V33 mở rộng cột action từ VARCHAR(20) lên VARCHAR(40) để chứa UPDATE_CLASSIFICATION (21 ký tự). V32 đã được áp dụng lên schema test trước khi phát hiện giới hạn độ dài, nên giữ nguyên và sửa bằng migration nối tiếp; không repair checksum hoặc rewrite V30/V31/V32.
- Giữ unique CREATE theo ticket, unique version theo ticket và các ràng buộc version/detail hiện có. Không tạo bảng mới.

Lỗi: 400 `INVALID_INPUT` khi body/enum/version sai; 401 chưa xác thực; 403 không đủ quyền; 404 `SUPPORT_TICKET_NOT_FOUND`; 409 `CONFLICT` khi version cũ, CLOSED, giá trị không đổi hoặc vi phạm toàn vẹn; 429 khi vượt rate limit.

## Kiểm chứng

Ngày 2026-09-15: bảy tests RED đầu tiên thất bại vì chưa có route. Lượt đầu sau triển khai có 5 pass/2 fail do action vượt VARCHAR(20); đã xác nhận giới hạn schema và bổ sung V33.

Lượt cuối Maven exit 0, **45 tests chọn lọc pass, 0 failures/errors/skips**:

| Test class | Số test |
|---|---:|
| SupportTicketClassificationIntegrationTest | 9 |
| SupportTicketClassificationMigrationIntegrationTest | 1 |
| SupportTicketWorkflowIntegrationTest | 7 |
| SupportTicketWorkflowTransactionIntegrationTest | 7 |
| SupportTicketIntegrationTest | 9 |
| PlatformSupportAuditIntegrationTest | 4 |
| PlatformAuditIntegrationTest | 6 |
| PlatformAuditSnapshotIntegrationTest | 2 |

Kiểm thử dùng PostgreSQL/Redis test cục bộ sẵn có (55432/56379), database smartcattle_test, schema phase1b_verify_final, Redis DB15; không thay đổi database ứng dụng. Migration test tạo schema UUID riêng tới V31, seed bốn action audit cũ, nâng tới V33, xác nhận dữ liệu cũ còn nguyên và giữ ràng buộc action/version/unique CREATE. Schema UUID và fixture đã được dọn; tiến trình test đã kết thúc.

Review độc lập không phát hiện must-fix trong source/fixture/migration được chỉ định; reviewer đã đóng. Parent xác nhận kết quả thực thi và Flyway validation. Không tuyên bố đã kiểm thử toàn bộ backend, production data, tải hoặc UI. Cảnh báo Mockito/JVM sẵn có vẫn xuất hiện.

Chưa stage/commit/push; giữ nguyên 147 file staged trước lượt này.

Ngoài slice: thông báo ticket, chỉnh nội dung ticket, live support, farm chat và UI. Không đánh dấu toàn bộ Phase2 hoặc UC33 hoàn tất từ riêng thay đổi này.
