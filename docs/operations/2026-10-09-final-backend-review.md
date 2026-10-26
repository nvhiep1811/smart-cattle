# Chốt lượt sửa và review backend — 09/10/2026

## Snapshot và cách đọc bằng chứng

Baseline `597db1113de59b4926541804ddef970d579d4ee3`, branch
`feature/phase-3a-agent`, cộng working tree đã sửa; chưa stage/commit/push.
Phạm vi: Core, AI service, gateway, Docker/CI, migrations, contract và tooling
backup. Các demo FE không thuộc phạm vi sửa. Không đọc/xuất secret vào báo cáo,
không thay `.env`, DB dev/prod, lịch chạy hay provider thật.

Lượt này dùng Superpowers TDD và kiểm chứng trước khi kết luận; ba reviewer
độc lập chia phạm vi auth/payment, domain/Sync và AI/infra. Sau review tổng thể,
chỉ kiểm lại những đường đã sửa, không mở thêm vòng review tổng thể khác.

## Các lỗi đã sửa

| Nhóm | Sửa đổi và chốt kiểm chứng |
|---|---|
| Thanh toán đã APPLIED | V97 backfill marker trong cùng transaction với settlement; CREATING/RECONCILIATION_REQUIRED đã áp dụng không giữ khóa mua gói; không đổi dispatch state/DTO. |
| Checkout terminal-unpaid | Chỉ evidence đã xác thực CANCELLED/EXPIRED/FAILED, zero-paid và đủ amountRemaining mới cho mở checkout khác; partial-paid và verified-pending/retryable vẫn chặn. V98/V99 nâng cấp additive. |
| Đối soát muộn | V99 giữ `checkout_resolved_at` riêng với APPLIED; observation UNDERPAID/PAID mới vẫn ghi được sau checkout thay thế, không tái nhập unique index. Giữ identity để recovery/apply/replay. |
| Quyền lợi thanh toán đến trễ | RENEW/CHANGE khi basis hiện tại tự hết hạn vẫn cấp đủ kỳ từ lúc áp dụng; không thay một paid term khác. Các khoảng đã mua và queued changes được bảo toàn. |
| PayOS ingress | Decode UTF-8 của path sau context-path như filter auth hiện có; encoded URL và chunked body bị chặn trước MVC, exact-limit body vẫn đọc được. Không nới Spring Security hay tăng limit. |
| Tư vấn từ ảnh | Prose cho facts `diagnosis.history` được render bằng template server sở hữu; provider không biến nhãn HEALTHY/confidence thành kết luận sức khỏe hoặc xác suất lâm sàng. Giữ fact sources và guidance có giới hạn. |
| Backup cleanup | Lỗi xóa một file không bỏ qua các target còn lại; xóa no-op cũng bị nhận diện. Cleanup chưa xong giữ evidence PENDING và exit khác 0, không xóa recovery directory. |
| CI backup | Job Windows provider-free chạy backup boundary suite với prerequisite pwsh/.NET được kiểm tra; thiếu prerequisite hoặc test fail làm job fail, không skip im lặng. |
| Tài liệu scope gate | API README phân biệt candidate development đã train/export/test với chưa nghiệm thu holdout độc lập và chưa bật production ENFORCE. |

## Bằng chứng regression của snapshot cuối

Full Core đã chạy hết **2.406 tests / 363 sets: 1 failure, 1 error, 26 skipped**.
Hai lỗi là fixture lịch sử: so sánh `SELECT *` sau khi thêm marker và gọi
repository mới trên schema V73. Đã sửa riêng fixture: vẫn kiểm toàn bộ snapshot,
checksum, NULL của marker mới và quyền lợi legacy; không đổi production guard.
Chạy lại toàn bộ hai nhóm cùng payment/webhook/cancellation: **132/132 pass**.
Kiểm tra thêm JAR parser đã package và Core → FastAPI loopback: **21/21 pass**,
không gọi provider thật. Report mới nhất từng set: **2.406 tests,
0 failures/errors, 24 skipped**. Đây là coverage qua full + rerun + artifact
checks, **không phải một full invocation đơn lẻ xanh**.
RED XML và số liệu full cũ được giữ riêng ở `tmp/final-review-core-red-*.xml` và
`tmp/final-review-core-summary.json`; không ghi đè bằng chứng thất bại.

| Kiểm tra | Kết quả | Bằng chứng local |
|---|---|---|
| Core full + affected-set rerun + artifacts | 2.406 tests; latest 0 failures/errors, 24 opt-in skipped | `tmp/final-review-core-complete.log`, `tmp/final-review-core-final-rerun.log`, `tmp/final-review-artifact-contract.log` |
| Payment/dispatch/cancellation/webhook | 104 tests, 0 failures/errors/skips | `tmp/final-review-payment-webhook-complete.log` |
| AI service | 85/85 pass | `tmp/final-review-ai-complete.log` |
| AI lean/ONNX/startup | 4/4 pass | `tmp/final-review-ai-lean-complete.log` |
| Backup toàn suite | 59/59 pass, có native fixture | `tmp/final-review-backup-full.log` |
| Backup/restore sau V99 | 1/1 pass; 99 SQL migrations, data/constraints, cleanup PASS | `tmp/final-review-backup-native-v99.log` |
| PostgreSQL role isolation sau V99 | 5/5 pass | `tmp/final-review-postgres-roles-v99.log` |
| Core image startup với role riêng | 5/5 pass; Flyway 99 migrations, runtime CRUD, history-write denied | `tmp/final-review-postgres-role-image-complete.log` |
| Core package và parser sidecar | BUILD SUCCESS; Spring Boot 4.1.1 giữ nguyên | `tmp/final-review-core-package.log` |
| Parser JAR thật và Core → FastAPI | 21/21 pass; process loopback model-disabled được đóng | `tmp/final-review-artifact-contract.log` |
| CI runner/Windows job contract | 18/18 pass | `tmp/final-review-ci-complete.log` |
| Architecture boundaries | 3/3 pass | `tmp/final-review-architecture.log` |
| Readiness/deadline probes | 4/4 pass | `tmp/final-review-probe.log` |
| Compose contracts | 3/3 pass | `tmp/final-review-compose.log` |
| Nginx dev/prod runtime | 16/16 pass | `tmp/final-review-gateway.log` |
| OpenAPI refs | 39 documents / 2.229 refs, 0 external/broken | `tmp/final-review-openapi-complete.log` |

RED trước sửa được giữ riêng: payment-boundary (5 lỗi đúng guard cũ), late
observation (unique violation), webhook path (9 assertion failures), advice
placeholder và cleanup harness. Lượt full Core bị chủ động ngắt để áp dụng sửa
payment/ingress cuối không được tính là PASS; không trộn report của lượt đó.

Core image được build riêng từ production source đã sửa và V97–V99:
`sha256:ebb63daa23ec69b0e1670d5528691ce618c92d3f64777a36ef6378d73ebf1c13`.
Không thay image/tag của container dev/prod đang chạy. GitNexus compare `main`
trả risk CRITICAL trên toàn lịch sử nhánh (1.714 files), không phải bằng chứng
của một vulnerability; phạm vi sửa được đối chiếu riêng bằng diff/callers/test.

## Ranh giới không được diễn giải thành lỗi code mới

- Access JWT còn dùng được đến TTL sau logout là trade-off đã được chấp thuận.
- Modular Core/shared PostgreSQL, JPA/JDBC cùng transaction, outbox, hai Vision
  models và REST Gemini được giữ; không thêm framework chỉ để đổi kiến trúc.
- Restore drill ở đây dùng PostgreSQL/age thật nhưng offsite dùng fake CLI;
  không phải nghiệm thu R2 thật. Protected operator config vẫn disabled; lịch,
  retention, conditional-delete canary và quyền prod cần operator kích hoạt.
- Inbox/provider thật, UI/mobile acceptance, tải thực tế và Vision holdout độc
  lập là các gate tích hợp/vận hành; opt-in chưa chạy không chuyển thành PASS.
- Static review không chứng minh hệ thống tuyệt đối không còn lỗi. Kết luận
  phải giới hạn theo snapshot, phạm vi và test thực sự hoàn tất.

Các log/report trong `tmp/` là bằng chứng local, không tự động đưa vào commit.

Kiểm chứng tiếp theo với bucket backup riêng/R2 thật được ghi riêng tại
[backup R2 live verification](2026-10-09-backup-r2-live-verification.md). Không thay
report fake-offsite ở trên thành PASS live: upload/restore fixture thật đạt, nhưng
conditional DELETE không đạt và remote cleanup/activation vẫn có gate riêng.

Giữ nguyên bản thảo và thay đổi ngoài phạm vi; chỉ dọn helper/build fixture của
chính lượt kiểm chứng này sau khi hoàn tất.

## Kết luận

Các finding xác nhận trong lượt này đã sửa và kiểm chứng; ba reviewer không còn
finding actionable trong phần đã rà/kiểm lại. Hai fixture upgrade bị lỗi trong
full run cũng đã xanh qua rerun đầy đủ, không để lỗi test tồn đọng.
Không dùng kết quả này để chứng nhận tuyệt đối không có lỗi hay production đã
nghiệm thu. Các gate operator/provider/FE/holdout nêu trên vẫn được giữ tách biệt.
Chưa commit/push.

Cleanup đã xác nhận: đóng các reviewer; không còn Maven helper của lượt này;
xóa build cách ly 160,12 MiB và bốn helper/config/POM tạm; xóa riêng schema
`ai_usage_test_f4ff77b937e743edbf3a6eb2fdfc0eda` của lượt bị ngắt và hai tag image
review sau kiểm tra exact ID/no container users. Giữ log, RED evidence và summary;
không xóa schema khác, container dev/prod, Docker cache hay file bản thảo của user.
HEAD/branch không đổi, index rỗng và `git diff --check` pass.
