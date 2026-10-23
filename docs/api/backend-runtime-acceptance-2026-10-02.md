# Backend runtime acceptance — 02/10/2026

Phạm vi: Core/AI/provider và hạ tầng backend, trên nền commit `63c2e70` cộng
lát cắt test-only đi kèm tài liệu này, sau đó có bản sửa query Agent được duyệt
và ghi trong báo cáo workload. Không thay đổi contract, `.env`, policy
đã mua hoặc trạng thái enforcement của container đang chạy. Ma trận quota
thương mại v1 được duyệt và version riêng, chưa áp lên catalog thực.
Đây không phải nghiệm thu FE/mobile hay chứng nhận năng lực tải. Quy mô mục
tiêu đã duyệt là 100–500 con bò/trang trại, không phải 100–500 trang trại.

## Bằng chứng đã chạy

| Kiểm tra | Kết quả | Giới hạn bằng chứng |
| --- | --- | --- |
| Metering/rollout/concurrency/recovery Core | 9 suites, 115 tests; không lỗi hoặc skip | SQL/Redis thật; provider thay bằng test doubles trong nhóm này |
| Gemini live smoke | 6/6 | Prompt Việt/Anh giả; adapter read/draft, không thực thi action nghiệp vụ |
| Vision FastAPI negative smoke | 1/1 | Process loopback riêng, model tắt có chủ đích để kiểm tra `MODEL_NOT_READY`; đã đóng process |
| Sync retention + stress opt-in | 20/20 | 100.000 snapshot items xóa cascade trong 117 ms; backlog 10.003 logs + 10.002 cursors dọn qua 11 ticks trong 1.204 ms; không phải benchmark mobile/network |
| ONNX đang chạy trong Docker | Readiness 200, ảnh PNG giả trả 200 với nhãn/confidence hợp lệ; thiếu token 401, ảnh giả mạo bị từ chối | Kiểm tra wire/token/pipeline, không đánh giá độ chính xác lâm sàng |
| ONNX concurrency nhỏ | 8 requests, 2 workers: 2 thành công, 6 `SERVICE_BUSY`/503 | Backpressure hoạt động; không suy ra năng lực tải toàn hệ thống |
| Gateway CORS smoke | 5/5 | Preflight/origin/auth denial; chưa là phiên đăng nhập FE thực tế |
| OpenAPI runtime ↔ canonical | 205 method/routes ở mỗi phía, không thiếu/thừa sau chuẩn hóa tên path parameter | So sánh route, không chứng minh toàn bộ schema/field giống nhau |
| Core → Gemini / ONNX + R2 + persistence | 2/2 live tests; không failure/error/skip; 42,029 s gồm startup | MockMvc ở Core; provider/storage/SQL/Redis thật, ảnh và dữ liệu giả |
| Core toàn bộ, trước probe tải/sửa query Agent | 244 suites, 1.755 tests; 0 failure/error, 12 skipped; exit 0 | 12 test opt-in gồm live provider, demo seed và retention stress; bằng chứng live/stress ghi riêng ở trên |
| Core toàn bộ, sau sửa query Agent | 247 suites, 1.762 tests; 0 failure/error, 13 skipped; exit 0 | Bao gồm regression pool một connection và cleanup; opt-in workload được chạy riêng |
| Core toàn bộ, thêm policy thương mại v1 | 248 suites, 1.777 tests; 0 failure/error, 13 skipped; exit 0 lúc `08:02:01Z` | Bao gồm 15 case đọc ba file policy; không áp quota vào DB thực |
| Live provider sau chặn routing overrides | 2/2; không failure/error/skip; exit 0 lúc `08:16:25Z` | Đích Flyway/Hikari cùng owned schema; Redis hiệu lực localhost:16379/DB15; cleanup xác nhận absent |
| Hồi quy tập trung source cuối | 42/42; không failure/error/skip; exit 0 lúc `08:20:06Z` | Commercial policy, Admin, monthly metering, pool nhỏ, runner và connection isolation; invocation riêng sau sửa guard |
| Workload sau sửa query Agent | 6/6 qua ba lượt, bốn client/pool bốn connection; không HTTP 500 hay tính quota trùng | 100/500 bò giả, provider stub, 600 GET đo; không phải SLA hoặc sizing quota |
| AI Service unit/integration | 51/51; exit 0 | Test boundary/decoder/resize/output; không phải benchmark accuracy của model |
| Package và cleanup cuối | Package mới, Boot 4.1.1; không chứa `.env`/test harness; owned schemas/workers = 0 | Không build/restart container hoặc triển khai production |

Các lượt Maven dùng PostgreSQL test `localhost:55432/smartcattle_test`, Redis
test `localhost:16379`, Redis DB 15; không dùng DB dev, reset volume hay tạo
container mới. Các con số thời gian là một lần đo local, không phải SLA.
PayOS/SMTP không được gọi trong các lượt này.

## Test opt-in Core → provider → persistence

[AiProviderEndToEndIntegrationTest](../../services/core-service/src/test/java/com/smartcattle/core_service/integration/ai/AiProviderEndToEndIntegrationTest.java)
dùng MockMvc với Spring filters/controller/service/repository thật, SQL/Redis
thật, Gemini/ONNX/R2 thật. Spy chỉ đếm hoặc ghi key cleanup rồi gọi adapter
thật, không trả kết quả giả. Đây chưa phải đường mạng FE → Gateway → Core.

Hai hành vi được kiểm tra:

- Gemini đọc đúng cá thể giả; gửi lại cùng key/payload trả cùng message,
  không gọi planner lần hai, chỉ có một lượt `used`, `reserved=0`, hai message
  trong conversation và đọc lại được history.
- ONNX tạo preview thật; replay không gọi inference/upload lần hai; poll status
  không lộ nội dung AI; R2 có ảnh tạm và ảnh permanent sau save; save lại không
  copy lần hai hoặc tạo lịch sử trùng; history đọc đúng resource và chỉ dùng
  một lượt Vision. Timestamp save được so sánh với độ chính xác microsecond
  của PostgreSQL, không đòi giữ chuỗi nanosecond nguyên xi.

Lượt live cuối hoàn tất lúc `2026-10-02T03:41:47Z` (10:41:47 Việt Nam),
exit 0, có Surefire report mới. Evidence local:
`.superpowers/provider-e2e/29663d3a8a584a6285a9bb0c6e61a471/`.
Test xác nhận R2 objects absent, Redis keys riêng được dọn và schema đã drop.
Hồi quy mặc định hoàn tất lúc `2026-10-02T04:06:05Z` (11:06:05 Việt Nam),
receipt `be-runtime-full-20261002.log.exit.json` trong thư mục evidence local
`.superpowers/sdd/2026-10-01-ai-monthly-usage-quotas/`.
Package hoàn tất lúc `2026-10-02T04:09:25Z`, exit 0, receipt
`be-runtime-package-20261002.log.exit.json`. Đã xác minh JAR mới dùng Boot
4.1.1 và không đóng gói `.env`, E2E test hoặc controller fixture. Kiểm tra cuối
xác nhận không còn schema theo các namespace tạm của lượt kiểm chứng hoặc
Maven/E2E/FastAPI-negative workers do task này tạo; container và MCP dùng chung
được giữ nguyên. 437 fingerprint file có trước được giữ nguyên ngoài README API
được cập nhật có chủ đích; không stage/commit/push.

Review độc lập phát hiện lỗi resolver đọc POM thô. Runner đã chuyển sang Maven
Help để resolve build directory hiệu lực trước khi dispatch test. Kiểm chứng
thực tế đạt cả POM dùng `${project.basedir}`, directory kế thừa từ parent và
POM kiểm chứng của repo; ba trường hợp output lỗi/không tuyệt đối/ngoài workspace
đều bị chặn. Reviewer đã được đóng, hai POM probe tạm được dọn; không thêm dependency
vào ứng dụng.

### Chạy lại an toàn trên Windows

Từ root repo, khi **bốn container hiện có** `smartcattle-phase2c-pg`,
`smartcattle-phase2c-redis`, `smartcattle-core`, `smartcattle-ai` đang chạy:

```powershell
pwsh -NoProfile -File services/core-service/scripts/test-ai-provider-e2e.ps1 -Live
```

Runner đọc trong bộ nhớ các credential test và whitelist Gemini/R2/token từ
container đang chạy; không đọc/ghi `.env`, không in credential, không bật email
hay thanh toán. Core và AI token phải khớp. `-Live` là opt-in bắt buộc; test
mặc định bị skip. Cần Maven/JDK và dependency đã cài cho Core. `-PomPath` chỉ
dành cho POM kiểm chứng nằm trong cùng workspace, giữ layout Surefire chuẩn
`<effective build directory>/surefire-reports` của repo.

Receipt, log và bản Surefire XML mới được giữ local tại
`.superpowers/provider-e2e/<run-id>/`. Lượt rà soát tiếp theo ngày 02/10 đã
bổ sung Git ignore có phạm vi cho thư mục evidence provider và farm workload;
XML/receipt/log giữ local, không stage, không xóa bằng chứng. Exit 0 chỉ
được chấp nhận khi có report mới với đúng 2 tests, không failure/error/skip.
Không copy hoặc gửi log/config thô ra dịch vụ ngoài.

### Ownership và cleanup

- Mỗi class có schema `agent_quota_it_<UUID>` riêng; fixture email dùng
  `example.test`, chỉ dùng policy số giả trong schema đó.
- Bảng test-only `provider_e2e_objects` ghi chính xác key và farm trước
  PUT/COPY. Chỉ key PNG trong namespace của farm `provider_e2e_<UUID>` được
  phép xóa; không list/delete toàn bucket hoặc dùng object thật sẵn có.
- Sau test, xóa chính xác các object đã ghi, HEAD xác nhận 404, dọn Redis keys
  theo định danh IP/actor riêng rồi mới drop schema. Không FLUSH Redis.
- Nếu R2 delete/HEAD thất bại, test thất bại và giữ schema, ledger cùng trạng
  thái `RETRY_PENDING`/thời điểm retry và các bản ghi nghiệp vụ liên quan.
  Không coi 403/timeout là “đã xóa”. Lỗi trước bước defer cũng giữ ledger
  `PENDING_CLEANUP`; không drop để làm sạch báo cáo.
- Ledger fixture không có scheduler tự retry sau khi JVM test đã đóng.
  Cần sửa kết nối/credential rồi retry **đúng các key đã lưu** trong schema
  được báo ở lỗi, xác nhận absent rồi mới dọn schema. Không chạy lại mù để
  che một schema/object chưa cleanup.

## Gate còn lại

### Kiểm tra an toàn runner và checkpoint thương mại

Runner live từ chối `SPRING_DATA_REDIS_URL`/`SPRING_APPLICATION_JSON` kế thừa
trước khi truy cập Docker. Test Java cũng kiểm tra override, pin đích PostgreSQL
và owned search path cho cả Hikari/Flyway, rồi kiểm tra factory Redis thực tế
trước ghi fixture và cleanup. Hai regression runner dùng canary Docker đã
tái hiện RED rồi qua GREEN; không gọi provider trong các regression này.

Review độc lập phát hiện thêm hai lỗi startup trong bản guard đầu: Flyway
datasource riêng thiếu search path và Redis URL rỗng không hợp lệ với Boot.
Đã sửa tại harness, kiểm chứng startup/provider thật qua receipt
`.superpowers/provider-e2e/b9cfc85bf8154bf5876a5fde84eabc5f/exit.json`;
2/2 tests, không failure/error/skip, fixture đã dọn. Reviewer đã recheck và đóng.
Lượt thất bại `8ffcf6482ea440da929bf0ecd7cf2843` được giữ làm bằng chứng:
startup dừng trước các phương thức provider; schema test còn lại đã được xác
nhận không có fixture ảnh/tài khoản provider rồi dọn, không đụng schema public.

Full thương mại có receipt `commercial-policy-full-20261002.log.exit.json`
lúc `08:02:01Z`: 248 suites / 1.777 tests, 0 failure/error, 13 opt-in skips.
Full này chạy trước các guard test-only; các guard và live provider được kiểm
tra riêng, không cộng dồn số test hoặc coi đó là nghiệm thu FE/mobile.
Receipt source cuối: `commercial-policy-ready-focused-20261002.log.exit.json`,
42 tests, 0 failure/error/skip, exit 0 lúc `08:20:06Z`.
Kiểm tra catalog PostgreSQL sau các lượt cuối: **94 owned schema names đều absent**;
các worker Maven/index được theo dõi đã thoát. Giữ hai container test hiện có
và các receipt lỗi/thành công; không reset volume hoặc dọn dữ liệu shared.

**Finding JDBC từ probe tải đã được sửa tại nguồn:** `AgentConversationRepository.get`
hoàn tất query header trước khi đọc messages; không tăng pool production hay
thêm transaction bao quanh provider. Regression PostgreSQL pool một connection
đã tái hiện lỗi trước sửa và qua 3/3 sau sửa; ba lượt workload bốn client/pool bốn
connection qua 6/6 kịch bản 100/500 bò, không HTTP 500 hay tính quota trùng.
[Báo cáo farm workload](backend-farm-workload-2026-10-02.md) giữ cả bằng chứng
thất bại trước sửa và các receipt mới. Baseline pool tám connection trước đó
không được dùng để đóng finding; bằng chứng mới mới kiểm chứng bản sửa.
Hồi quy toàn bộ sau bổ sung test policy thương mại hoàn tất lúc
`2026-10-02T08:02:01Z` với 1.777 tests, không failure/error; 13 test opt-in được
skip có chủ đích. Các guard test-only bổ sung sau lượt này được kiểm tra riêng,
không cộng dồn vào số test full. Package từ POM Core thực
đã được kiểm tra mới và giữ Boot 4.1.1; 83 schema fixture ghi trong log đã absent,
không còn worker Java/cmd của các lượt kiểm chứng. Container đang chạy chưa được
rebuild/deploy với bản sửa trong lượt này.

1. **Quota thương mại:** [ma trận v1](commercial-plan-policy-v1.md) đã được duyệt
   ngày 2026-10-02 và có ba file policy máy đọc. Còn ánh xạ vào catalog thực,
   apply qua Admin API có version/audit và quyết định kích hoạt ENFORCE.
   Giá, ngân sách vận hành và cost theo telemetry provider vẫn cần kiểm chứng;
   commit/build không tự thay quyền hoặc snapshot đã mua.
2. **FE/mobile:** kiểm tra UI pending/quota/throttle, polling riêng theo actor,
   retry giữ key kể cả qua tháng, save/history, onboarding/email links và queue
   offline/ACK trên thiết bị thật. Những bước này không thể thay bằng MockMvc.
3. **Tải đại diện cho trại 100–500 bò:** cần dữ liệu hoạt động thực hoặc kịch
   bản được duyệt: số thành viên active, giờ cao điểm, tần suất prompt/ảnh,
   phân bố latency và cost. Số bò không đồng nghĩa với số người dùng hay
   request đồng thời; số trang trại toàn nền tảng chưa được chốt. Chưa có
   căn cứ để tuyên bố đã chịu được tải đại diện này.

Khi chốt quota, đo request chủ động và token input/output/thinking của model
đang dùng; không dùng free-tier allowance làm quota thương mại cho từng farm.
Google áp hạn mức theo project, không phải từng API key; xem
[rate limits](https://ai.google.dev/gemini-api/docs/rate-limits) và
[pricing](https://ai.google.dev/gemini-api/docs/pricing). Metadata thiếu token
phải được ghi là chưa biết, không tính thành zero cost. Vision cần đo thêm
CPU/memory/concurrency, R2 storage/requests và tỷ lệ retry.

Chưa push hoặc bật ENFORCE trên môi trường thật trong lát cắt này.
