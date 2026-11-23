# Worker đề xuất, Owner duyệt

Contract: [openapi-delegated-proposals-v1.yaml](openapi-delegated-proposals-v1.yaml).
Đây là phần mở rộng opt-in; không thay thế luồng SELF và không tự bật triển khai.

## Tích hợp FE/mobile

1. Worker chọn đúng trại, dùng conversation của chính mình. Gửi typed input qua
   `POST /agent/conversations/{id}/delegated-action-proposals`, hoặc content qua
   `POST /agent/conversations/{id}/delegated-action-drafts`. Structured dùng UUID;
   draft inference dùng `Idempotency-Key: YYYY-MM:<UUID>` theo tháng UTC của máy chủ
   cho yêu cầu mới. Khi retry giữ nguyên key và nội dung, kể cả qua tháng mới;
   không tự đổi key để tránh lỗi mạng.
2. Hiển thị trạng thái, người gửi (`requesterId`) và link `approvalUrl`. Không gọi
   confirm/execute của SELF cho OWNER. Draft có thể trả `CLARIFICATION` hoặc `UNSUPPORTED`
   và không có proposal; không coi mọi HTTP 201 là đã tạo yêu cầu duyệt.
3. Owner đọc `GET /farms/{farmId}/delegated-proposals` và detail `/{id}`. List chỉ là
   metadata: các slot `submittedChanges`/`resultResourceId` có thể null để tương thích DTO;
   không suy ra detail hoặc quyền truy cập conversation từ list. Trang trại khác và
   Worker khác không được xem. Quyền người gửi/nguồn vẫn phải còn hiệu lực.
4. Mở `approvalUrl` trong trình duyệt đến canonical HTTPS origin đã cấu hình. Owner
   đăng nhập vào phiên human riêng, kiểm tra bản xem trước rồi chủ động duyệt/từ chối.
   Không truyền JWT/MCP bearer vào URL, WebView bridge hoặc form. Phiên hết hạn chỉ
   quay lại GET; không tự gửi lại POST sau đăng nhập.
5. Poll detail có kiểm soát; tôn trọng 429/503, backoff và giữ key. Khi thành công,
   dùng `resultResourceId` mở bản ghi theo quyền API nghiệp vụ hiện tại. `recorderId`
   là Owner thực sự thực thi; không giả danh Worker.
6. Worker có thể `POST /farms/{farmId}/delegated-proposals/{id}/withdraw` với body
   rỗng hoặc `{}` trước khi Owner quyết định. Không có cơ chế rút lại một bản ghi đã tạo.

Chỉ tám thao tác tạo: work_task, feeding_schedule, care_schedule,
vaccination_schedule, sale_plan, care_record, feeding_log, vaccination_record.
Không thêm thanh toán, xóa, sửa tài chính hoặc tool tự duyệt.
Hai proposal [ghi cân/điều chuyển bò](cattle-action-proposals-handoff.md) bổ sung ngày17/10
chỉ hỗ trợ SELF, không thuộc tám thao tác Worker → Owner này.

## Trạng thái và giới hạn

| Tình huống | Cách hiển thị/xử lý |
| --- | --- |
| `PENDING` | Chờ Owner; link chỉ là định vị, không cấp quyền |
| `CONFIRMED_PENDING_EXECUTION` + `NOT_EXECUTED` | Owner đã quyết định; chỉ Owner đã gắn có thể chủ động thử thực thi lại trước hạn |
| `SUCCEEDED` (executionStatus) | Một kết quả đã lưu; retry không tạo lại |
| `REJECTED` + decision `REJECT`/`WITHDRAW` | Owner từ chối hoặc Worker rút |
| `EXPIRED` | Hết hạn gốc; muốn làm tiếp phải gửi yêu cầu mới có chủ đích |
| 409 | Key/payload/mode/nguồn hoặc trạng thái xung đột; không đổi key tự động |
| 429 | Giới hạn tốc độ hoặc số yêu cầu chờ; chờ/giảm poll |
| 503 | Kill switch, nguồn/Redis không khả dụng hoặc tranh chấp khóa; không suy ra đã thực thi |

TTL tối đa 24 giờ, không vượt hạn nguồn MCP gốc. Pending cap 20/người/trại,
200/trại. Body tối đa 8192 byte; content draft 2000 ký tự; page size tối đa 50.
Hai flag tạo và quyết định đều mặc định OFF. Tắt tạo không tự hủy các yêu cầu chờ.

`reportedActualNotPhysicallyVerified=true` ở care_record, feeding_log,
vaccination_record: đây là thông tin Worker báo cáo được Owner ghi nhận, **không phải
bằng chứng đã thực hiện tại trại**. Không tạo performer/session/ảnh xác minh giả.
Hiển thị cảnh báo này cạnh nội dung duyệt và kết quả, không gọi đó là xác nhận thú y.

## MCP

Wrapper nhận `approvalMode: SELF|OWNER` ở ngoài `arguments`; mặc định SELF.
Worker chỉ gửi OWNER trong tám tool được cho phép. Cần bearer hiện tại có
`mcp.propose`, original grant/client/farm allowlist và quyền hiện tại. Grant mới
không phục hồi yêu cầu của grant đã thu hồi. `proposal.get_status` cũng cần scope
`mcp.propose`; MCP không có approve/execute tool.

MCP trả thêm `approvalMode` và `reportedActualNotPhysicallyVerified`; vẫn không trả
requester/recorder IDs, nội dung tự do, conversation, grant hay giá mua. Owner xem
chi tiết qua phiên human, không phải qua client MCP của Worker. MCP không gọi LLM
và không trừ inference quota; draft Agent vẫn dùng admission/quota/BYOK hiện có.

## Checklist nghiệm thu FE/mobile (chưa được chứng minh bằng test BE)

- Worker tạo, retry cùng key, list riêng, xem chi tiết, rút trước quyết định.
- Owner đổi tài khoản/trại, xem nguồn nội dung, duyệt/từ chối và retry lỗi thực thi.
- Hết phiên: đăng nhập lại chỉ mở preview; cần bấm duyệt lần nữa.
- Hai tab/hai Owner duyệt đồng thời: một Owner được gắn, một bản ghi, một kết quả.
- Cảnh báo báo cáo thực tế, màn hình rỗng, pagination, backoff 429/503 và lỗi quyền.
- Trình duyệt mobile giữ cookie Secure/HttpOnly/Lax; không dùng bearer thay cookie.

Vận hành/rollback: [delegated-approval-runbook.md](../operations/delegated-approval-runbook.md).
Kết quả test thực tế được ghi riêng trong bằng chứng thực thi; checklist không phải
tuyên bố đã tích hợp FE/mobile, provider thật hoặc production.

## Bằng chứng BE — cập nhật 17/10/2026

| Gate đã chạy | Kết quả | Phạm vi thực sự |
| --- | --- | --- |
| Task 3 rộng, `delegated-t3-complete` | 636 Java, 0 fail/error/skip | Agent/SELF/OWNER, source quyền, quota/BYOK, MCP, native human |
| Contract/MCP Task 4 | 12 Java đạt | Route/schema/reference, mode và cảnh báo báo cáo; không lộ payload/nhân sự qua MCP |
| Nginx | 4 contract +14 TLS +22 dev/prod đạt | Fixture riêng, HTTP deny, HTTPS upstream/Host/Origin/body cap; không phải deployment |
| AI existing runtime | 85 AI +4 lean đạt; native ONNX smoke exit 0 | Model đang đóng gói, readiness/auth/multipart; không phải dữ liệu lâm sàng/FE |
| Provider-free | Architecture 10, backup giả 41, Compose 4 đạt | Không bucket/key/provider thật; Compose 4 trùng gate phía trên, không cộng lại |
| Runner CI | 23 đạt | Giữ guard môi trường test, không nạp credential dev/provider |
| Full Core sau sửa review, `delegated-final-postreview package` | 469 lớp, 3.067 test: 3.031 thực thi đạt, 36 skip, 0 fail/error; BUILD SUCCESS | Bare suite/package, không lọc test, không dùng `-DskipTests`; hoàn tất 17/10/2026 |
| JAR mới trên Java 21 | Ba cấu hình đạt, cùng SHA256 bên dưới | Human/delegated ON + MCP OFF không cần OAuth secrets; flags OFF từ chối; MCP/BYOK ON hồi quy. TLS/session/CSRF/anonymous denial/migration/readiness, không phải domain E2E hoặc load test |
| Redis password throttle opt-in | 10/10 đạt, không skip | Redis test port 16379/db15, keys ngẫu nhiên riêng; bật riêng `auth.throttle.redis.enabled`, không reset/flush Redis |

Các nhóm và rerun có giao nhau; không cộng thành một tổng test độc lập. Coverage
phần trăm chưa được đo trong gate này; không suy ra coverage từ số lượng test.

Artifact `core-service-0.0.1-SNAPSHOT.jar`:
`60d65bdc2be90280d82ed36323894a002301bdbc0b228997e59063072fc30eff` (SHA256).
Ba lượt runtime đều xác nhận cùng hash và đã xóa container/schema/key giả riêng;
PostgreSQL/Redis test hiện có được giữ nguyên. Không bật flag triển khai thật, gọi provider/email/
payment thật, nạp `.env`, ghi dữ liệu dev/production hoặc thực hiện Git write.

### Test opt-in bỏ qua trong bare suite

| Nhóm | Số skip | Điều kiện chưa bật trong bare suite |
| --- | ---: | --- |
| `AiFarmWorkloadIntegrationTest` | 1 | `farm.workload.enabled` — workload riêng |
| `AiProviderEndToEndIntegrationTest` | 2 | `ai.provider.e2e.enabled` — provider E2E |
| `AttachmentGatewayIntegrationTest` | 2 | `attachments.gateway.live` — ingress fixture riêng |
| `AttachmentLiveScannerTest` + `AttachmentProviderIntegrationTest` | 7 | `attachments.live` — scanner/private bucket riêng |
| `DiagnosisScopeLiveIntegrationTest` | 1 | `vision.scope.live` — Vision live |
| `GeminiLiveSmokeTest` | 6 | `gemini.smoke.enabled` — Gemini thật |
| `PasswordLoginThrottleRedisRegressionTest` | 10 | `auth.throttle.redis.enabled` — Redis opt-in; kết quả chạy riêng ghi bên dưới |
| `VisionFastApiSmokeTest` | 1 | `vision.smoke.python` — Python executable riêng; ONNX native smoke được kiểm tra ở gate AI khác |
| `AttachmentValidatorArtifactTest` | 1 | `attachment.validator.artifact` — artifact scanner riêng |
| `Phase1CDemoSeedTest` | 1 | `phase1c.demo` — seed demo, không chạy vào DB hiện có |
| `PostgresRestoreFixtureToolTest` | 2 | `POSTGRES_RESTORE_FIXTURE_MODE=seed\|verify` — công cụ fixture, không tự chạy restore |
| `SyncRetentionIntegrationTest` | 2 | `sync.retention.benchmark` — benchmark riêng, các test thường vẫn chạy |

Mười test Redis ở bảng skip đã được chạy bổ sung thành công sau full suite, bằng
report suffix riêng `delegated-auth-optin`, không ghi đè báo cáo full suite. Vì vậy
36 vẫn là số skip của bare suite, không phải 36 test hoàn toàn chưa kiểm chứng;
không cộng các rerun chồng lặp thành tổng test mới.

### Review và truy vết yêu cầu

Reviewer độc lập đã rà thay đổi delegated/BYOK và lấy mẫu các ranh giới Core,
AI, gateway/Docker, migration và contract; không phải kiểm từng dòng toàn repo.
Ba finding Important đều được tái hiện RED, sửa và kiểm tra GREEN trước full gate:

- Ẩn giá mua khỏi REST projection của Worker; giữ nguyên giá nội bộ và phản hồi Owner.
- Khóa/kiểm lại quyền invocation gốc trong transaction hoàn tất SELF message/draft,
  trước quota locks và trước commit; kiểm thử race thu hồi policy/key/token thực.
- Sửa contract draft dùng key `YYYY-MM:UUID`, giữ structured là UUID.

Không có finding Critical hoặc Minor được reviewer xác nhận; không có re-review
độc lập sau sửa. Kết luận sau sửa dựa trên regression và artifact thực chạy, không
phải tuyên bố hệ thống không thể còn lỗi.

| Yêu cầu | Bằng chứng chính |
| --- | --- |
| Tám thao tác, attribution, snapshot/state/TTL | `DelegatedProposal*Test`, `BusinessProposalPolicyTest`; Task 1–3 và full gate |
| Owner thực thi, idempotency/concurrency, không tự giả actual/evidence | `DelegatedApproval*Test`, `HumanApprovalIntegrationTest`, notification/work regressions |
| Reauthorization hai actor/source, grant/client/farm, quota/BYOK | `AgentDelegated*Test`, `McpDelegated*Test`, `AiByok*Test`, `AgentSelfCompletionFenceIntegrationTest` |
| Native HTTPS/session/CSRF và MCP không tự approve | Human boundary/session tests, SDK HTTPS tests, Nginx fixtures và ba lượt artifact |
| Contract/paging/body cap/rollback/default OFF | Contract/filter tests, ingress fixtures, operator example và runbook |
| Không regression các miền khác | Bare full Core, AI native, architecture, provider-free và runner gates; có giới hạn skip ở trên |

FE/mobile, vendor thật, deployment TLS/multi-replica và activation backup production
vẫn là gate riêng. Các ứng viên tool/domain trong tài liệu phạm vi hệ thống chưa
tự trở thành tính năng đã triển khai chỉ vì phần delegated này đã được kiểm chứng.

## Điều chỉnh bảo mật REST đi kèm

Worker vẫn được tra cứu bò và lịch sử nhập đàn, nhưng `purchasePrice` ở list/detail
và intake history trả `null`; Owner giữ giá trị đầy đủ. FE không chuyển `null`
thành giá 0 và không suy ra giá từ API tài chính. Dữ liệu gốc, receipt và tính toán
nội bộ không bị xóa hoặc thay đổi bởi phép chiếu này.
