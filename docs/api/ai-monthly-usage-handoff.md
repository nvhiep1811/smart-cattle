# Bàn giao metering AI theo tháng

Phạm vi: UC10/UC11 và phần quyền/usage của UC34/UC38. Agent và Vision có hai
pool riêng, dùng chung trong một trang trại. Không chia quota theo nhân viên,
không tự tăng quota theo số bò/người dùng, không rollover hay tính phí vượt mức.
Policy máy đọc tách khỏi `features`/`limits` marketing. Đọc cùng
[quyền gói dịch vụ](subscription-entitlements-handoff.md) và
[OpenAPI tổng hợp](openapi-core-v1.yaml).

**Trạng thái:** Tasks 1–8 đã hoàn tất triển khai và kiểm chứng phía backend,
bao gồm wiring, review độc lập, sửa finding và package sau sửa.
[Ma trận quota thương mại v1](commercial-plan-policy-v1.md) đã được duyệt ngày
02/10/2026 và có ba file policy áp dụng qua API Admin. Chưa áp catalog thực,
chưa bật ENFORCE thật và chưa nghiệm thu FE/mobile. Kiểm chứng BE live Gemini/ONNX/R2 giới hạn đã qua; không đồng nghĩa
đã nghiệm thu luồng FE → Gateway → Core → provider hoặc năng lực tải production.
Các số quota trong test chỉ là fixture. Bằng chứng cập nhật tập trung tại
[backend runtime acceptance](backend-runtime-acceptance-2026-10-02.md) và
[farm workload/pool regression](backend-farm-workload-2026-10-02.md).

## Contract FE bắt buộc cập nhật

Ba POST inference cần `Idempotency-Key: YYYY-MM:<UUID>`:

- `/api/v1/agent/conversations/{id}/messages`
- `/api/v1/agent/conversations/{id}/action-drafts`
- `/api/v1/diagnoses/preview`

Tháng lấy từ `GET /api/v1/farms/{farmId}/subscription/entitlements`, trường
`data.aiUsage.period.start` (UTC), không từ đồng hồ thiết bị. API này giữ
`effective`, `usage`, `mode` và thêm `aiUsage` gồm hai meter AGENT/VISION với
`state`, `limit`, `used`, `reserved`, `remaining`, `purchasedCoverageEnd`.
`remaining` không âm. Null limit không mặc nhiên là unlimited: xem state;
UNCONFIGURED chưa xác định policy, LEGACY_UNMETERED chỉ trong kỳ đã mua có hạn.

Lưu key cùng payload trước khi gửi, giữ nguyên qua timeout, app restart và retry.
Một request mới có key mới; retry không đổi key/payload/tháng. Thay multipart
boundary/tên file không đổi identity; thay byte ảnh, cattleId hoặc note chuẩn hóa
thì là payload khác. Không dùng key inference này cho các command khác có contract
idempotency riêng. Không tự retry bằng key mới khi chưa biết request cũ có chạy.

`409 AI_REQUEST_IN_PROGRESS` trả `data: {operationId, deadline}` cùng
`Retry-After` 1–5 giây. Poll bằng chính actor đã gửi:
`GET /api/v1/farms/{farmId}/ai-requests/{operationId}`. Owner không có quyền đọc
operation riêng của worker. Status chỉ có id/kind/state/period/deadline/result/errorCode;
result chỉ là safe reference, không có prompt/ảnh/nội dung AI/fingerprint/fence.

SUCCEEDED: replay POST cùng identity để lấy response nghiệp vụ hoặc mở resource
bằng API hiện có. FAILED/ABANDONED: status trả 200 với errorCode đã lưu; không
tự gửi inference lại. Preview chưa save hết hạn/mất/không còn được phép truy cập
có thể trả `409 AI_REQUEST_EXPIRED`; preview đã save có history hợp lệ vẫn đọc
được sau TTL cũ. Thu hồi account/membership vẫn chặn status/replay. Qua tháng mới,
retry đã biết giữ bucket cũ; unknown key tháng cũ/tương lai không được admit.

## Phân biệt các giới hạn và lỗi

| Trả về | Ý nghĩa và xử lý |
| --- | --- |
| 400 INVALID_INPUT | Thiếu/sai key hoặc dữ liệu; sửa request, không retry mù |
| 403 FEATURE_NOT_INCLUDED | Capability không thuộc policy; khác tenant FORBIDDEN |
| 404 RESOURCE_NOT_FOUND | Operation không tồn tại hoặc không thuộc actor đang đọc |
| 409 CONFLICT | Key đã gắn payload khác hoặc key tháng không hợp lệ để admit mới |
| 409 AI_USAGE_LIMIT_EXCEEDED | Pool tháng hết; refresh entitlement, không tự retry |
| 409 AI_REQUEST_IN_PROGRESS | Giữ key; tôn trọng Retry-After và poll riêng actor |
| 409 AI_REQUEST_EXPIRED | Không còn kết quả/lease sử dụng được; không redispatch key cũ |
| 429 TOO_MANY_REQUESTS | Throttle kỹ thuật, không phải quota tháng |
| 503 SERVICE_UNAVAILABLE | Ledger/Redis/provider/transport không khả dụng; không suy ra request chưa chạy |
| 503 SUBSCRIPTION_POLICY_UNAVAILABLE | Không resolve được policy an toàn; không coi là unlimited |

Một logical message/draft có kết quả sử dụng được hoặc READY preview tính một
unit. Clarification/unsupported reply hợp lệ vẫn tính. Retry, đọc history/status,
save preview và confirm/execute không cộng inference unit. Reserved tính vào
headroom; failure xác định không có kết quả có thể release, outcome uncertain giữ
reservation đến reconciliation/deadline. Failed provider call vẫn có thể tốn tiền
dù không tính quota thương mại: metering không phải trần chi phí provider tuyệt đối.

Throttle giữ cả IP và actor `User.id` đáng tin cậy, riêng theo endpoint:
messages 20/phút, drafts 10/phút, Vision mặc định 10/phút. Đổi IP/farm không reset
cửa sổ actor. NAT chung vẫn có thể chạm trần IP. Retry cũng chịu throttle nhưng
không tính thêm unit hay dispatch lại. Redis/ledger lỗi fail closed ở mọi mode.

## Wiring và rollout vận hành

Dùng duy nhất `SUBSCRIPTION_ENTITLEMENTS_MODE=off|observe|enforce`, mặc định off.
OFF/OBSERVE chỉ bỏ numerical denials, **không** bỏ retry identity, ledger, fences,
RBAC, throttling hay usage. OBSERVE ghi metric `smartcattle.ai.usage.would_deny`
theo reason/meter hữu hạn, không nhãn farm/user. Rollback mode không xóa counter,
snapshot, business result hay kéo dài coverage. Không chạy song song Core cũ chưa
meter với Core mới sau activation.

Các biến kỹ thuật đã được ánh xạ qua YAML và cả Compose dev/prod:

| Biến | Mặc định | Giới hạn |
| --- | --- | --- |
| AI_USAGE_DEADLINE | PT15M | 1–60 phút và lớn hơn chuỗi external timeout đã bound |
| AI_USAGE_POLL_DELAY | PT1M | 10 giây–5 phút |
| AI_USAGE_BATCH_SIZE | 100 | 1–1000 ứng viên mỗi batch |
| AI_VISION_REQUESTS_PER_MINUTE | 10 | 1–1000, throttle chứ không phải quota tháng |

Recovery chạy bằng lifecycle Spring, scan/purge có bounds; không gọi provider/R2
để suy luận lại. Tombstone terminal giữ đến 90 ngày sau cuối tháng UTC; purge không
xóa result/counter. Busy farm được defer bằng SKIP LOCKED, không chặn batch khác.

ENFORCE đòi schema-2 explicit cho default/offered plan, finite nonnegative
`aiAgentMonthly`/`aiVisionMonthly`; thiếu/null invalid, zero hợp lệ. Capability
không được cấp thì quota tương ứng phải zero. Không đặt commercial grant trong env
default. Paid schema-1/reviewed legacy giữ quyền hữu hạn đã mua, không tự thay bằng
catalog hiện tại. Operator review/quota approval theo bàn giao entitlement trước
activation; test bootstrap nằm riêng trong src/test, không có production bypass.

## Gate chọn quota cho trại 100–500 bò

Ma trận v1 đã duyệt; khi đánh giá telemetry/điều chỉnh về sau, vẫn tách hai
scenario 100 và 500 bò:

- Agent: người dùng AI hoạt động/ngày × ngày hoạt động/tháng × intentional
  message/draft mỗi người/ngày. Tính thêm workload cao điểm/headroom có lý do.
- Vision: suspected cases cần ảnh + follow-up/new previews chủ động; loại
  transport retry và save khỏi số unit. Không tự đặt ngưỡng thú y từ quota.
- Ghi chi phí tất cả model calls trong một exchange, kể cả failure không charge;
  thêm compute/storage, cleanup lag và concurrency capacity.
- So OBSERVE completed/reserved và projected denials với workload/chi phí; kiểm
  tra free-plan experience đủ dùng và paid workload/headroom trước quyết định.

Số cụ thể đã được duyệt riêng trong [policy thương mại v1](commercial-plan-policy-v1.md),
không suy từ fixture, 20/10 minh họa hay quota free của provider. Hai scenario
trên và dự toán token là giả định sizing, chưa thay telemetry/cost thực.
Giá, mapping catalog thực và rollout thật vẫn là bước vận hành riêng.

## Evidence và acceptance còn lại

Checkpoint full mới nhất ngày 02/10/2026, sau sửa query lồng Agent và bổ sung
test policy thương mại: **248 suites / 1.777 tests, 0 failure/error,
13 opt-in skips**, full run exit 0 lúc `08:02:01Z`. Regression pool
một connection qua 3/3; ba lượt workload bốn client/pool bốn connection qua 6/6
kịch bản 100/500 bò, không HTTP 500 hay tính quota trùng. Hai test BE opt-in
Core → Gemini và Core → ONNX/R2/persistence trước đó qua 2/2 với provider thật;
replay không gọi provider/tính quota lần hai và fixture đã được dọn.
Đây là các invocation riêng, không cộng vào số test của full run.
Xem receipt, phạm vi, package và cleanup ở
[runtime acceptance](backend-runtime-acceptance-2026-10-02.md).

### Checkpoint lịch sử: admission-clock

Full Core sau sửa admission-clock: **243 suites / 1.753 tests, 0 failure/error,
10 opt-in skips**, exit 0 ngày 02/10/2026 (`final-full-recovery`). Các skips: live Gemini 6, live Vision 1,
demo seed 1, retention stress 2. Đây là một invocation đầy đủ mới, không gộp report
với các focused run. Focused wiring/rollout/readiness/status/concurrency trước đó
qua 78 test; lượt sau sửa qua 132 test, bao gồm sáu case chờ khóa SQL thật.
Bốn dummy Compose renders kiểm chứng default/override dev/prod,
35 tài liệu API / 1.674 refs resolve và route audit khớp 205 method/routes.
`final-package` exit 0 sau hồi quy: JAR mới chứa Spring Boot 4.1.1 và main YAML,
không chứa `.env` hay test artifacts. Review độc lập đã hoàn tất; finding duy nhất
đã được sửa và kiểm chứng. Reviewer đã đóng; không còn schema test hoặc Maven
worker thuộc lượt kiểm chứng này. Original POM, branch và HEAD không đổi.
Lượt `final-full-regression` trước đó bị ngắt với report chưa đủ; không được tính
là pass hoặc cộng vào lượt recovery hoàn chỉnh. Đây là checkpoint backend,
không phải chứng nhận production hoặc tích hợp FE.

### Acceptance còn lại

FE/mobile/Gateway còn cần test: key persistence/restart/offline, rollover
UTC, polling và Retry-After qua proxy thật, private worker status, quota vs throttle
UX, revoked/downgraded account, preview expiry/save, request concurrency/load thực,
và luồng UI → provider thật. Các live test BE nêu trên không chứng minh accuracy
lâm sàng, SLA, quota thương mại, chi phí outcome uncertain hay tải provider/R2
đại diện. MockMvc/SQL/stub không thay thế các acceptance này.
Contract/backend có thể chuyển sang review commit và tích hợp. Quota v1 đã duyệt
và có file operator; chưa áp DB thực/ENFORCE hoặc chốt acceptance toàn hệ thống.

## Quyết định triển khai và chi phí/giới hạn

Các quyết định Native đã ghi trong ledger; tóm lược theo thứ tự thực thi để review:

1. Giữ checkout/dirty worktree hiện tại, không tạo worktree thiếu thay đổi; cần
   review hunk cẩn thận khi commit, không reset.
2. Dùng apply_patch/ledger Windows thay Bash commit helpers; phải kiểm chứng
   bookkeeping trực tiếp, không suy từ helper.
3. Kiểm tra schema mới tại dispatch fence của repository, không response facade;
   cần pin replay của đơn đã dispatch để không đổi quyền đã mua.
4. Synthetic offer dùng schema 2; legacy/timeline giữ v1 riêng; test v1/API/delayed
   settlement cần duy trì để fixture mới không che lỗi tương thích.
5. POM verification cách ly output, giữ original dependencies/source/working-dir;
   không chứng nhận runtime Docker chỉ từ build local.
6. TransactionTemplate REQUIRES_NEW bao cả commit acknowledgement; caller không
   được giữ business locks trước complete và supplier không có external I/O.
7. Typed provider failures được nối ở orchestration sau adapter; bỏ mất catch
   evidence có thể giữ reservation UNKNOWN, không được refund tùy tiện.
8. Handle lấy precision deadline đã persist, không dựng lại nanosecond; tests
   equality/fencing bảo vệ trước rounding PostgreSQL.
9. Failure history dùng writer SQL có deadline/fence/authorization và accounting
   atomic; lost acknowledgement phải xem state, không dispatch lại.
10. Preview ID gắn operation ID, READY/counter cùng transaction; sai actor/cattle/
    upload phải rollback, không consume hoặc xóa ảnh của operation khác.
11. PUT/commit uncertain không xóa/refund ngay; có thể giữ reservation/object đến
    bounded recovery để không xóa kết quả đã commit hoặc bỏ rơi PUT đến muộn.
12. SAVED replay giữ history với canSave=false; FE phải hiểu đây là capability
    hiện tại, không phải boolean bất biến của response đầu.
13. Evidence đọc internal operation bound farm/actor/target; không phục hồi bằng
    latest unrelated Agent message, nên orphan không chứng minh được không charge.
14. Recovery SKIP LOCKED farm; farm bận có thể delay cleanup, foreground fencing
    vẫn chặn late write và không cấp redispatch.
15. DTO status chỉ safe IDs, aggregate chỉ meter totals; FE lấy nội dung từ
    resource hoặc POST replay, không mong poll trả câu trả lời AI.
16. Giữ IP limiter cũ, thêm actor window chỉ inference; NAT có thể chạm IP ceiling
    và retry vẫn chịu throttle nhưng không tốn unit mới.
17. Review đọc snapshot code frozen song song verification; finding cần sửa làm
    full/package trước đó không còn là proof cho source đã sửa, phải chạy lại.

Review độc lập đã hoàn tất và reviewer đã đóng. Finding admission-clock được tái
hiện bằng user-row lock thật rồi sửa hẹp: refresh thời điểm sau các khóa, rollback
unknown key nếu selection qua tháng, resolve quyền/deadline bằng thời điểm mới;
không chuyển sang bucket khác ngoài thứ tự lock, không đổi known-key replay.
Sáu case RED→GREEN và 132 test tập trung đã qua; full 1.753 test và package mới
sau sửa đều exit 0. Không có vòng review thứ hai hoặc finding còn mở trong phạm
vi review monthly metering; không suy rộng verdict này sang thay đổi ngoài lát cắt.
