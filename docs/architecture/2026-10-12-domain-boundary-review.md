# Rà soát package và ranh giới tầng Core

## Phạm vi và thay đổi

Đây là lượt kiểm tra tổ chức code và phụ thuộc tầng, không phải chứng nhận an toàn toàn hệ thống hay một security scan mới.

- Chuẩn hóa package `support`, `communication`, `geo`, `notifications`, `sales` và phần chính của `reporting`; giữ nhánh `reporting/export` theo chức năng.
- Đưa SQL của support attachment/email, farm listing, work-time availability/planning và feed confirmation về repository. Service vẫn sở hữu kiểm quyền, validation và transaction.
- Tách `WorkTask` khỏi `WorkService`; tách dispatch `Ticket` khỏi `PaymentDispatchService`; đưa `NotificationView` về DTO và `CattleNotFoundException` về exception.
- Controller cho ăn/chăm sóc/sức khỏe gọi phương thức nghiệp vụ có kiểu rõ ràng, không lựa chọn enum bảng của repository.
- Không đổi endpoint, payload HTTP, schema, migration, provider hoặc chính sách phân quyền. Các kiểu chuyển package giữ nguyên tên lớp, fields, constructors và JSON annotations.

## Ranh giới được kiểm tra tự động

`tools/architecture/tests/test_domain_boundaries.py` kiểm tra package của sáu miền đã chuẩn hóa, các service vừa tách SQL, repository không import service, controller không chọn bảng persistence, operations không phụ thuộc implementation Sync, Gemini transport không phụ thuộc domain và receipt guard không phụ thuộc network integration.

Các test Java bổ sung kiểm tra SQL/params/order, worker-assignment filtering, transaction annotations và JSON/receipt tương thích. Compile, Core suite và review tĩnh là những bằng chứng khác nhau; kết quả test thực tế nằm trong `services/core-service/target/surefire-reports` của từng lượt chạy.

### Kết quả kiểm chứng ngày 12/10/2026

- 7 test kiến trúc và 23 test tooling CI: pass.
- Core suite chạy đủ 2.539 test, trong đó 26 test opt-in được skipped. Lượt đầy đủ có một failure do runner tạm đặt logging ở WARN, trong khi `EntitlementRolloutIntegrationTest` cần đọc log INFO. Không sửa backend hoặc bỏ assertion để xử lý failure này.
- Chạy lại toàn bộ `EntitlementRolloutIntegrationTest` bằng cấu hình logging mặc định, đồng thời chạy lifecycle `package`: exit 0. Tổng hợp báo cáo XML sau lượt chạy lại: 2.513 pass, 26 skipped, 0 failure/error. Đây là kết quả suite đầy đủ cộng lượt chạy lại test phụ thuộc logging, không phải một lệnh full-suite duy nhất trả exit 0.
- Cả executable Core JAR và attachment-validator JAR đã được tạo. 7 lớp test Java mới có tổng cộng 27 test, đều pass.
- Dùng PostgreSQL test `smartcattle-phase2c-pg` ở 15432 và Redis test ở 16379/database 15; không dùng DB dev, không nạp `.env`, không bật provider/live tests.
- `git diff --check`: pass. Reviewer độc lập kiểm tra cả file chuyển package và bổ sung tiếp theo, chưa tìm thấy lỗi mới cần sửa trong diff. Các worker/reviewer riêng đã được đóng; không commit/push.

## Những phần còn lại tại thời điểm kết thúc lượt ngày 12/10

### SQL trực tiếp trong service

Kiểm tra source sau các sửa đổi vẫn tìm thấy 24 service có lời gọi `jdbc.query*`, `jdbc.update`, `jdbc.batchUpdate` hoặc `jdbc.execute` trực tiếp. Đây là nợ phân tầng theo quy ước dự án, không tự chứng minh một lỗi bảo mật hay sai nghiệp vụ. Danh sách bên dưới tính từ `domain/`:

| Nhóm | Service còn SQL trực tiếp |
| --- | --- |
| Attachment | `AttachmentBindingService`, `AttachmentReadService` |
| Cattle | `CommandReceiptRetentionService` |
| Diagnosis | `DiagnosisImageReadService`, `DiagnosisPersistenceService` |
| Farm | `FarmWorkerInvitationService`, `FarmWorkerService` |
| Expense | `ExpenseService`, `SourceExpenseService` |
| FCR | `BatchMembershipService` |
| Vaccination verification | `VaccinationEvidenceService`, `VaccinationVerificationReadService` |
| Work | `WorkService`, `WorkTaskLifecycleService`, `WorkTaskMaterializationService`, `WorkTaskScheduledService` |
| Sales | `SalePreviewRetentionService` |
| Subscription entitlement | `EntitlementReadinessService`, `LegacyEntitlementReviewService` |
| Subscription service | `SubscriptionCancellationActivationService`, `SubscriptionChangeActivationService`, `SubscriptionEntitlementService`, `SubscriptionExpiryReminderService` |
| Sync | `SyncScopeVersionService` |

Nếu tiếp tục chuẩn hóa, ưu tiên Work/Farm/Subscription; chuyển query và row mapping sang repository hiện có hoặc repository chuyên trách. Không chuyển lock, thứ tự audit/idempotency hoặc transaction orchestration chỉ để đạt hình thức chia tầng. Test phải chứng minh rollback, tenant scope và replay vẫn giữ nguyên.

### Phụ thuộc attachment với miền chủ sở hữu

Attachment còn biết schema và ACL của support/chat. `SupportAttachmentAuthorizer`, `TicketAttachmentBindings` và `AttachmentBindingService` là các điểm cần rà khi muốn độc lập hóa module. Hướng mở rộng có sẵn là `AttachmentPurposeHandler`/registry, nhưng chuyển các purpose hiện hữu phải giữ nguyên khóa, quyền đọc/ghi, draft consumption và transaction chung với message. Lượt này chưa chuyển các purpose đó; chưa có bằng chứng về vòng phụ thuộc bean hoặc lỗ hổng từ riêng sự phụ thuộc này.

### Cụm implementation cùng package

Agent, attachment, diagnosis và Sync vẫn có các cụm feature cùng package. Một số helper/type/constructor dùng package-private thật sự. Không mở internals thành `public`, tạo entity giả hay tạo interface một-implementation chỉ để chia thư mục. Cần phân biệt quyết định encapsulation này với SQL nằm sai tầng; đổi thư mục không tự sửa được vấn đề nghiệp vụ hoặc bảo mật.

## Giới hạn kết luận

Review độc lập chưa tìm thấy lỗi mới cần sửa trong diff đã kiểm tra. Các nợ thiết kế ở trên là trạng thái cuối ngày 12/10; phần xử lý tiếp theo được ghi riêng bên dưới. Kết quả này không chứng minh production deployment, live-provider behavior hoặc toàn bộ hệ thống không còn lỗi.

## Lượt tiếp tục ngày 13/10/2026

Phạm vi được duyệt là xử lý 24 service trong danh sách trên, không phải refactor lại toàn bộ backend theo một kiến trúc mới. Truy vấn và ánh xạ hàng được chuyển về repository; kiểm quyền, tính toán nghiệp vụ, transaction, thứ tự khóa, audit và replay vẫn thuộc các service hiện hữu.

Với attachment, các truy vấn message/link của support ticket, support conversation và farm chat được đặt trong ba repository thuộc miền sở hữu schema. Attachment giữ manifest, trạng thái READY/BOUND, draft consumption và orchestration chung với transaction tạo message. Projection `AttachmentMessageRow` giữ cả message hợp lệ không có file, để việc kiểm quyền theo từng resource không bị mất sau extraction. Không mở `Manifest`/`Draft` thành public hoặc thay receipt/payload HTTP.

Hai test kiến trúc mới đã chạy fail trước extraction: một test bắt đủ 24 service còn JDBC; một test bắt năm lớp binding/read/authorizer của attachment còn sở hữu SQL support/chat. Các guard cũ được giữ nguyên. Kết quả compile, test Java và review cuối của lượt này sẽ ghi bên dưới sau khi kiểm chứng.

### Kiểm chứng bổ sung

- 88 test Java mới trong 10 class đã pass, 0 failure/error/skipped. Test SQL/params, nullable mapping, lock/audit/replay ordering, DTO projection và transaction annotations.
- 10 test kiến trúc và 23 test tooling CI đã pass. Có guard bổ sung ngăn JDBC rows/callback thoát lên service.
- Compile bắt hai lỗi trong test double mới (helper bị method của JdbcTemplate che tên và mock enqueue sai số tham số); đã sửa test double, không sửa assertion hoặc backend để né lỗi.
- Runner PowerShell tạm được điều chỉnh để warning Mockito trên stderr không làm dừng lệnh; vẫn xét exit code Maven. Không nạp `.env` và không thay guard CI/production.
- Ba phạm vi review độc lập (attachment; subscription/sales/Sync/receipt; operations/Farm/Diagnosis) đều chưa phát hiện regression mới cần sửa trong diff. Đây là review tĩnh, không thay thế DB/concurrency tests.
- Ba test batch-read attachment cần cập nhật bộ đếm JDBC từ overload `RowCallbackHandler` sang `RowMapper` sau extraction. Không thay kết quả query, dữ liệu fixture hoặc nới assertion: mỗi trang vẫn phải dùng đúng một batch query, tránh N+1.
- Core suite chạy đủ 2.627 test trong 407 class: lượt đầu có ba failure ở bộ đếm query nói trên, 0 error và 26 skipped. Sau khi cập nhật instrumentation, chạy lại toàn bộ ba class `FarmChatAttachmentIntegrationTest`, `SupportAttachmentIntegrationTest`, `TicketAttachmentTransactionIntegrationTest` (35 test) và lifecycle `package`: exit 0, không bỏ assertion hoặc bỏ test.
- Tổng hợp XML sau lượt chạy lại: 2.601 pass, 26 skipped, 0 failure/error. Đây là suite đầy đủ cộng lượt chạy lại ba class, không phải một lệnh full-suite duy nhất trả exit 0. Cả 88 test mới đều pass trong suite đầy đủ.
- PostgreSQL test 15432 và Redis 16379/database 15 được dùng riêng; không nạp `.env`, không thay DB dev hoặc gọi SMTP/PayOS/Gemini/R2 thật. Core executable JAR và attachment-validator JAR đã build lại thành công.
- Chạy lại 10 test kiến trúc, 23 test tooling CI và `git diff --check`: pass. GitNexus `detect_changes` cũng đã chạy; kết quả bao gồm các thay đổi local có từ trước và index có symbol/caller không khớp source, nên không dùng số liệu graph đó để khẳng định phạm vi chính xác. Đối chiếu source, compile, review độc lập và regression tests là các bằng chứng bổ sung.
- Đã giải quyết SQL sai tầng trong 24 service đã liệt kê. Các helper package-private vẫn được giữ chung khi cần encapsulation; adapter ACL attachment vẫn có phụ thuộc kiểu dữ liệu giữa các miền, không tuyên bố module đã hoàn toàn độc lập.
- Runner/config sinh ra và log tạm riêng của lượt này được dọn sau kiểm chứng; giữ báo cáo XML và JAR. Các worker/reviewer đã đóng. Không commit/push, không sửa policy, migration hoặc contract API.
