# Khắc phục findings backend — 24/10/2026

## Trạng thái

**F01–F08 đã được sửa, regression tập trung/full Core và build artifact đều đạt.
Không còn finding F01–F08 chưa xử lý theo phạm vi đã xác nhận. Chưa commit/push;
cần lập lại manifest trước bước lọc/tách commit.**

Phạm vi được duyệt là tám finding trong [review toàn backend](2026-10-24-backend-system-review.md),
không thêm tính năng, thay kiến trúc, bật provider hoặc sửa cấu hình operator.
Giữ Core modular monolith và Vision riêng. H01 Dockerignore là hardening có điều
kiện, chưa triển khai; nghi vấn PayOS không được nâng thành lỗi hoặc đổi policy.

## Nội dung thay đổi

Đường dẫn trong bảng tính từ `services/core-service/`.

| Finding | Bản sửa và files chính | Regression |
|---|---|---|
| F01 — support authority | `domain/support` dưới `src/main/java/com/smartcattle/core_service/`: repository mới `SupportAdminRepository`; `SupportTicketWorkflowService`, `SupportConversationService` kiểm enabled/SUPER_ADMIN sau parent lock và giữ SHARE lock đến commit. Cùng guard cho reply/status/assignment/classification; assignment khóa cả actor/assignee theo UUID để khớp account administration | `SupportAdminRevocationIntegrationTest`: 15/15; disable/demote thắng lock thì không ghi, command đã được nhận quyền giữ lock tới commit. Các support workflow/transaction/classification suites liên quan cũng đạt |
| F02 — decimal | `domain/operations/shared/OperationsRepository.java`: ObjectReader riêng bật BigDecimal và giữ scale trước tree mapping; không đổi shared ObjectMapper | `OperationsDecimalPrecisionTest`: 5/5; `OperationsPersistenceRegressionIntegrationTest`: 6/6 gồm PATCH tên, giá/chi phí và lifecycle reason |
| F03 — clinical reason | `src/main/resources/db/migration/V117__clinical_expense_void_reason_capacity.sql`: nới `expense_records.void_reason` từ 1.000 lên 2.000, không sửa V7 hoặc cắt dữ liệu | Các biên 1.000/1.001/2.000/2.001; history, expense, replay và không side effect khi request không hợp lệ |
| F04 — provider response | `integration/ai/gateway/SpringAiProviderModels.java`: Gemini dùng bounded interceptor với client do factory quản lý; DeepSeek có bounded response trước JSON converter. Cap 65.536 byte, đọc tối đa cap+1, đóng stream trước response; lỗi HTTP giữ status/evidence, không parse error body | `SpringAiProviderBodyLimitTest`: 6/6; `SpringAiProviderAdapterTest`: 44/44, loopback/fake provider, không gọi dịch vụ thật |
| F05 — conversation capacity | `domain/agent/dialogue/AgentConversationRepository`, `AgentConversationService`, `AgentActionDraftService`: preflight sau replay classification, trước dispatch; giữ final locked guard cho race. Rejection NO_DISPATCH giải phóng reservation, không tăng used | `AgentConversationCapacityIntegrationTest`: 9/9, message/draft/delegated, full 100 không gọi provider, replay cũ và concurrency tại 98 |
| F06 — JSON/cardinality | `config/AuthRequestBodySizeLimitFilter` và `domain/communication`: budget 64 KiB trước MVC cho 13 route JSON POST/PATCH chat/support; DTO max49 target, service kiểm cardinality trước copy/hash/sort | `CommunicationRequestBodyLimitTest`: 29/29, known-length/chunked/exact boundary; `FarmChatCardinalityTest`: 4/4; auth filter16/16, farm body3/3 và clinical body20/20 |
| F07 — email origin | `integration/email/EmailProperties`, hai service verification/invitation: normalize một slash gốc chỉ với URI origin hợp lệ, dùng một validation boundary. Không nới sang userinfo/path/query/fragment; HTTP chỉ localhost ở dev, production vẫn bắt HTTPS | `FarmEmailOriginTest`: 23/23; `EmailOriginNormalizationTest`: 14/14, registration/resend/invitation và startup rejection |
| F08 — diagnosis lease | `domain/diagnosis/workflow/DiagnosisPersistenceService`: đọc UTC clock sau toàn bộ authority/preview/cattle locks; dùng cùng finalizedAt cho lease/history/cleanup, giữ signature và replay/authority policy | `DiagnosisSaveRevocationIntegrationTest`: 13/13 gồm hai waiter tại farm/cattle và deadline chính xác đã lưu trong DB; persistence3/3, SQL-boundary13/13 |

Prefix đầy đủ cho các package Java trong bảng là
`src/main/java/com/smartcattle/core_service/`. Test classes nằm theo feature trong
`src/test/java/com/smartcattle/core_service/`.

Reader riêng dựa trên API immutable của Jackson, không mutate mapper dùng chung;
tham khảo [Jackson feature configuration](https://github.com/FasterXML/jackson-databind/wiki/JacksonFeatures)
và [JsonNode features](https://github.com/FasterXML/jackson-databind/wiki/JsonNodeFeatures).

## Kết quả chạy thực tế

| Lượt | Kết quả và cách đọc |
|---|---|
| RED trước production fix | 115 tests, 61 failures, 9 errors, 0 skipped; tái hiện các nhánh cần sửa. Không coi đây là pass |
| GREEN r1 | 233 tests, 231 passed, 2 failures ở deadline fixture, 0 errors/skipped. Không coi cả lượt đã xanh |
| GREEN r2 | 87/87; xác nhận lease, persistence, clinical/vaccination, Sync, body guards sau chỉnh fixture |
| Architecture | 12/12, gồm cycle/import/JDBC responsibility boundaries |
| CI runner | 25/25, provider-free, không gọi DB/provider thật |
| Public provider-free gate | Architecture12/12, backup41/41, Compose5/5; fixture giả, exit0 |
| Full Core cuối | 3.638 tests: 3.612 passed, 26 opt-in skipped, 0 failures/errors; BUILD SUCCESS, 47:18, kết thúc 24/10/2026 18:52:06 +07 |
| Package Core + standalone validator | BUILD SUCCESS, kết thúc 18:53:48 +07 |
| Validator JAR thực tế | 1/1, BUILD SUCCESS, kết thúc 18:54:41 +07; binary PNG/JPEG/PDF và dependency/temp perimeter |

Hai điều chỉnh fixture không làm yếu assertion:

- Khi restub provider counter, dùng `doAnswer` thay `when` để không thực thi Answer
  cũ lúc dựng stub. Vẫn kiểm đúng `201/409`, used=1, reserved=0 cho concurrency.
- Java Instant có nanos, PostgreSQL lưu microseconds. Test lease dùng deadline
  đọc lại từ DB, đợi SQL lock thật rồi tiến clock đúng deadline đó. Các fixture
  chẩn đoán lịch sử cấp fixed clock thay vì dùng timestamp tham số làm đồng hồ.
  Vẫn kiểm `STALE_SAVE_ATTEMPT`, không history/SAVED/successful cleanup intent.

Các lệnh Maven được chạy tuần tự bằng harness local của lượt xác minh,
`tmp/clinical-lifecycle-20261023/verify.py`; harness không đọc dotenv, dùng public
config và schema/dữ liệu test. PostgreSQL test 15432, Redis test 16379. Public CI
runner vẫn yêu cầu clean test checkout/CI không có root/Core `.env`; không xóa,
đổi tên hoặc sao chép dotenv để lách guard.

Snapshot source/test/public Core resources + POM + hai CI runner files: 1.540 paths,
SHA256 `0596ea0835bb36109d55a24232c412a318694ee14dae63736ab53c49ebfd8ad2`.
Loại dotenv/operator-local/key files. Đã đối chiếu không drift sau full test/build;
kiểm tra đóng gói xác nhận bytecode Core major65 (Java21). Runtime chạy test là
JDK23, không tuyên bố đã chạy runtime JDK21.

Artifact SHA256:

- `core-service-0.0.1-SNAPSHOT.jar`:
  `FF6A5E6144A0EF7763CA63D537059859B335AA631BC71317C08838A60504214D`.
- `core-service-0.0.1-SNAPSHOT-attachment-validator.jar`:
  `5159E4BA92A0AB2D92F982CDFBA96D5D816FF99C471AB90C674E90BA6764B872`.

Maven Shade vẫn báo resource LICENSE/NOTICE trùng của các thư viện, không làm
build thất bại; test artifact đã kiểm dependency perimeter. Không coi là warning
mới về chức năng hoặc tuyên bố toàn bộ build không có warning.

## Tương thích và rollback

- Không đổi route, DTO response, quyền Owner/Worker, tenant fence, quota thương mại,
  proposal/approval policy hoặc credential. Không cần thêm biến `.env`.
- Request JSON quá budget giờ trả 413/`REQUEST_TOO_LARGE` trước parse; FE cần giữ
  xử lý error envelope như các API đã có giới hạn body. Đây không phải cap cho
  binary attachment upload; upload giữ chính sách riêng.
- V117 là migration mở rộng tương thích code cũ. Nếu rollback ứng dụng, giữ cột
  2.000 và migration đã áp dụng; **không tự shrink/truncate** vì dữ liệu mới có thể
  dài hơn 1.000. Không sửa checksum các migration cũ, không chạy DDL production ở lượt này.
- Chưa thay activation gate của backup, remote retention, provider hoặc scope model.
  FE/mobile/provider/deployment acceptance và quét CVE/image mới không được suy ra
  từ các test ở bảng trên.

## Review bản sửa và giới hạn

Đã đối chiếu các thay đổi tại chính các đường gọi bị ảnh hưởng: authority/replay,
lock ordering, expiration, decimal/derived costs, bounded body/error handling,
quota release và origin normalization. Không mở lại một vòng review rộng khác.
GitNexus hỗ trợ impact; decoder báo CRITICAL (2 caller trực tiếp, 12 flows) nên
giữ fix cục bộ. Các symbol mới chưa indexed có risk UNKNOWN. Graph không resolve
được class fixture `DiagnosisPersistenceIntegrationTest` và trả CRITICAL thiếu
symbol ID/type; đã cảnh báo và đối chiếu source/call sites, không dùng kết quả đó
làm chứng minh blast radius thực tế hoặc bỏ guard.

Ba implementer đã hoàn thành và được đóng. Các lệnh Maven đã thoát; JVM full test
PID21716 không còn chạy. Truy vấn read-only đúng DB `smartcattle_test` xác nhận
154 schema UUID ghi nhận từ lượt full test đều đã teardown. Không xóa schema cố
định, dữ liệu dev, IDE, dịch vụ hoặc MCP server của người dùng.

**Bước tiếp theo:** chuẩn bị lại manifest và kiểm tra staged impact trước commit.
Manifest 73 file cũ không còn hợp lệ để stage trực tiếp. Không còn gate test/build
của F01–F08 đang chờ; FE/mobile/provider thật, quét CVE/image mới và activation
production vẫn là các phạm vi riêng. Lượt này không commit/push hay deploy.
