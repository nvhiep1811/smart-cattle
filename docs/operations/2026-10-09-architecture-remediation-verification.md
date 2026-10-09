# Kiểm chứng sửa kiến trúc backend — 09/10/2026

Kết quả chốt mới nhất và các sửa bổ sung của lượt review cuối nằm ở
[final-backend-review](2026-10-09-final-backend-review.md). Các số liệu bên dưới
là lịch sử từng checkpoint, không thay thế kết quả chốt mới nhất.

## Snapshot và phạm vi

Baseline: `597db1113de59b4926541804ddef970d579d4ee3`, branch
`feature/phase-3a-agent`; kết quả dưới đây áp dụng cho working tree đã sửa,
**chưa commit/push**. Không sửa `.env`, không reset volume/credential thật,
không triển khai dev/prod, gọi provider thật hoặc đăng ký Scheduled Task.
Các bản thảo tài liệu và thay đổi AGENTS/CLAUDE có sẵn được giữ nguyên.

## Các nhóm đã xử lý

| Nhóm | Thay đổi chính | Bằng chứng / ranh giới |
|---|---|---|
| Quyền PostgreSQL | `infrastructure/postgres/roles.sql`, init script, Compose prod và runbook: tách runtime/migrator/backup | Migrate 96 SQL bằng role không phải superuser; runtime CRUD, backup chỉ đọc, chặn DDL/inheritance; Core image khởi động thật bằng runtime + Flyway migrator riêng |
| Gateway DNS | Upstream shared zone + Docker resolver trong cả hai cấu hình Nginx | Runtime smoke kiểm DNS churn và Core/AI vắng mặt |
| Backup tự động/offsite | Tool PowerShell giữ backup age, ledger, lock, upload/verify ciphertext, freshness và retention opt-in | Fake offsite và native PostgreSQL/age restore pass; **chưa gọi R2 thật/chưa đăng ký lịch** |
| AI không phải startup gate | Compose bỏ AI-health dependency bắt buộc của gateway | Gateway vẫn chạy khi AI vắng mặt; lỗi AI không bị diễn giải thành gateway chết |
| Gemini lifecycle/bulkhead | Một transport quản lý lifecycle, global admission 8 cho intent/draft/advice | Test saturation, timeout, bounded body, cancellation, close và dispatch/refund evidence pass; không đổi semantic decoder/model |
| Observability/readiness | API SUPER_ADMIN tổng hợp bốn queue; committed-success DB triggers V96; blackbox probe deadline hữu hạn | Test quyền/không lộ PII, save lease hết hạn + grace, HTTP drip và gateway/runtime pass |
| Backend CI | Workflow Core/AI/contract/images + executable selected architecture boundaries | Runner/architecture tests pass; **workflow chưa chạy trên GitHub**, branch protection cần operator |
| Operations → Sync | Port journal do Operations sở hữu và scope-version port trung lập | Cùng transaction, không chuyển async; producer/sync tests và boundary tests pass |
| Payload retention | V95: terminal email 30 ngày, full command response 90 ngày, giữ dedupe tombstone | Replay đã hết hạn trả 409 `IDEMPOTENCY_REPLAY_EXPIRED` sau kiểm quyền, không thực thi lại; ID/hash-only receipts không đổi |
| AI lean/runtime docs | Bỏ dependency boto3/OpenCV và Linux GL/GLib không dùng, cập nhật lock và facts runtime | AI full tests, distributions, Linux image build + real ONNX smoke pass; không đổi model hoặc pipeline hợp lệ |
| Static deployment bất biến | Gateway release target đóng gói Nginx prod và compiled Web Admin assets cùng image | Không dùng shared mutable copy-volume; versioned tag bắt buộc, image syntax/nonempty assets pass |

Các lựa chọn được giữ: modular monolith Core/shared PostgreSQL; JPA và JDBC dùng
chung transaction; outbox trong Core; hai model Vision; Jackson 2/3 ở adapter
tương ứng; REST Gemini. Không thêm Kafka, Kubernetes, LangChain hoặc refactor
toàn bộ domain chỉ để làm đẹp sơ đồ.

## Kiểm thử thực tế

Các log dưới đây là bằng chứng local trong `tmp/`, không phải tài liệu bàn giao
hoặc artifact cần commit.

- Core isolated full run: **2.356 test, 68 failures, 0 errors, 26 skipped**,
  `tmp/architecture-isolated-full.log`. 67 failures cùng nguyên nhân: fixture
  tiêm phòng yêu cầu `attachment_a1_verify` nhưng thiếu khai báo schema; một
  failure: JVM con crash-test kế thừa một phần cấu hình R2 rồi lỗi startup.
  Hai fixture được sửa, không nới chốt DB test hay sửa nghiệp vụ.
- Rerun toàn bộ nhóm lỗi + Vision contracts và live loopback FastAPI:
  **92 test, 0 failures/errors/skipped**, `tmp/architecture-final-rerun.log`.
- Tổng hợp **report mới nhất của từng test set** sau full + rerun:
  **2.356 test, 0 failures, 0 errors, 25 skipped**. Đây là coverage qua hai lượt,
  **không phải một lần full suite đã xanh sau sửa**. Các opt-in provider/demo/load
  chưa chạy không được coi là đã nghiệm thu.
- Focused Gemini/retention/monitoring/migrations/sales/sync trước đó:
  **151 test, 0 failures/errors, 6 skipped**, `tmp/architecture-isolated-focused.log`.
- Backup latest full discovery: **49 test, 48 pass, 1 native opt-in skipped**,
  `tmp/architecture-backup-final.log`. Sau sửa mock tạo file `exec` ngoài fixture,
  boundary rerun **19/19 pass**, `tmp/architecture-backup-boundary-final.log`.
- Native encrypted dump/restore được bật riêng: **1/1 pass**,
  `tmp/architecture-backup-native-final.log`: 96 migration SQL, dữ liệu app,
  Unicode/binary, fingerprint function, progress và DB constraints; cleanup pass,
  không còn DB/role/container fixture. Offsite ở lượt này vẫn là fake CLI.
- Role isolation rerun **3/3 pass**; Core image role startup pass trước đó:
  `tmp/architecture-role-image.log`.
- Architecture boundaries **3/3**, CI runner **14/14**, blackbox probe native
  **4/4**, Compose contract **3/3**, Nginx runtime **16/16** pass.
- AI **85/85** hiện có + lean-runtime **4/4**, wheel/sdist, Uvicorn real ONNX
  smoke và Linux image smoke pass. `tmp/architecture-ai-gates.log`,
  `tmp/architecture-ai-build.log`.
- Core/AI/gateway Docker builds/checks và packaged artifacts smoke pass;
  Core package từ output cách ly được chốt riêng trong
  `tmp/architecture-core-package-final.log`.
- OpenAPI local reference resolution kiểm lại **2.229 reference occurrences / 39
  documents, 0 external**, tất cả local refs resolve;
  diff whitespace checks pass.

Lượt Core cũ `tmp/architecture-full-regression.log` không dùng để chứng minh
hồi quy: output `target/` bị ghi lại trong khi test chạy, gây thiếu class/resource.
Ai ghi chưa được xác định; không kết luận đó là IDE hay Codex. Lượt sau dùng build
directory tạm cách ly. Một số test ACL/loopback bị sandbox chặn đã chạy lại native
và pass; không coi Access Denied là lỗi ứng dụng hoặc âm thầm skip.

## Rà soát tiếp và sửa telemetry

Review độc lập xác nhận hai lỗi counter, không phải lỗi vượt quyền hoặc xóa
object sớm: email đang gửi lần đầu bị tính là retry/failure; attachment writer
lease và uncertainty grace bị bỏ qua trong `due`. Đã sửa riêng query aggregate,
giữ nguyên worker/guard/API shape. Test bao phủ email gửi lần đầu, retry, DEAD;
writer lease còn hạn, grace trước/đúng hạn, ACK, I/O lease và expired quarantine.

- RED: `OperationsHealthIntegrationTest` **5 tests, 2 assertion failures, 0 errors**,
  `tmp/telemetry-red.log`.
- GREEN: cùng suite **5/5 pass**, `tmp/telemetry-focused.log`.
- Full Core sau sửa telemetry: **2.358 tests, 0 failures, 0 errors, 26 skipped**,
  Maven `BUILD SUCCESS`, `tmp/telemetry-full.log` và
  `tmp/telemetry-full-summary.json` (363 test sets và danh sách skip). Đây là
  **một full run xanh mới**, không phải cộng report từ các lần rerun. Các skip
  opt-in chưa được kiểm chứng trong lượt full này, gồm provider/live smoke/demo/
  load/benchmark và artifact/restore fixture tools. Bằng chứng artifact/restore
  riêng của các lượt trước được giữ nguyên, không đổi skip thành pass.
- Reviewer độc lập đã rà lại patch hẹp, không xác nhận defect mới. Đây là static
  review, không thay thế kết quả test runtime.
- Architecture boundaries kiểm lại **3/3 pass**; OpenAPI refs kiểm lại như trên.

## Ba finding cuối và kiểm chứng bổ sung

Sale preview đã được sửa ở cả nhánh scrub hết hạn, đã xác nhận và receipt legacy
`response=NULL`: cùng key không thực thi lại để tạo/gia hạn preview; trả
`IDEMPOTENCY_REPLAY_EXPIRED` cả sau khi tombstone preview bị purge. Vẫn kiểm quyền
hiện tại và request hash trước replay. Confirmation tiếp tục tái dựng giao dịch
đã có, không tạo giao dịch mới. Contract retry đã được cập nhật.

- RED: ba test mới đều fail đúng assertion (hai nhánh trả 201 thay vì 409;
  nhánh consumed thiếu marker). Log runner RED ban đầu rỗng; bằng chứng nằm trong
  output test đã kiểm tra, không dùng log rỗng để chứng minh test chạy.
- GREEN: SaleTransaction + SalePlan + CommandReceiptRetention **32/32 pass**,
  `tmp/final-findings-sale-green.log`.
- Backup harness đọc evidence của context backup lồng nhau kể cả khi helper
  throw; cleanup chưa chắc chắn giữ recovery directory và remaining targets,
  ghi `PENDING`, không để outer cleanup xóa bằng chứng.
- Full backup tooling **53 tests, 52 pass, 1 native opt-in skipped**,
  `tmp/final-findings-backup-full.log`. Native được bật riêng **1/1 pass**,
  `tmp/final-findings-backup-native.log`: dump/age/restore, 96 migration SQL,
  dữ liệu app, Unicode/binary, function/progress và constraints; nested cleanup
  PASS, remaining targets rỗng. Offsite vẫn dùng fake CLI, không phải R2 thật.
- Architecture **3/3**, CI runner **14/14**, probe **4/4**, Compose **3/3** pass
  sau sửa; các log `tmp/final-findings-{architecture,ci,probe,compose}.log`.
- OpenAPI: **39 documents / 2.229 refs / 0 external**, tất cả local refs resolve,
  `tmp/final-findings-api-refs.log`; whitespace check pass.

Role history đã có test fresh/reapply/recreate và kiểm effective privilege ngay
lúc tạo history, kể cả grant kế thừa. Hook bootstrap-private không làm `public`
trở thành schema không rỗng trước Flyway. SQL-only **5/5 pass**; built-image gate
mới **5/5 pass**, `tmp/final-findings-role-image-green.log`: Flyway V1–V96 dùng
migrator, Hibernate/readiness dùng runtime; history write bị chặn, app CRUD vẫn
qua, reapply không đổi data/password. Fixture history INSERT được bổ sung
`execution_time=0` theo schema Flyway thật, không nới constraint/grant. Các lượt
RED/readiness timeout trước đó không được dùng làm bằng chứng PASS.

Reviewer độc lập đã rà lại ba bản sửa và nhánh inherited privilege bổ sung;
không còn finding actionable trong phạm vi đã đọc. Đây là static review, không
phải bảo đảm không thể tồn tại lỗi khác hoặc bằng chứng deploy prod.

Full Core lần đầu của lượt này bị dừng do runner tạm dùng `127.0.0.1`, không khớp
guard test yêu cầu đúng `localhost`. Không nới guard hoặc sửa nghiệp vụ; runner
được sửa và chạy lại. Report cũ của lượt bị dừng không được trộn vào bằng chứng
full run mới.

- Full Core mới: **2.361 tests / 363 sets, 0 failures, 1 error, 26 skipped**,
  `tmp/final-findings-core-full-localhost.log`, kết thúc 19:08:00. Lỗi duy nhất:
  fixture upload dành 500 ms cho cả admission PostgreSQL/Redis và PUT; assertion
  trong finally chờ PUT chưa được gọi che mất lỗi trước đó. Đã tăng headroom
  **riêng test**, thêm latch chứng minh writer đã vào và luôn đóng service trong
  nested finally; không thay production deadline/guard hay bỏ kiểm spool/ACK.
- RED được giữ ở `tmp/final-findings-upload-full-red.xml` và full summary
  `tmp/final-findings-core-full-summary.json`, không ghi đè bằng rerun.
- Rerun AttachmentUpload + SaleTransaction + SalePlan + CommandReceiptRetention:
  **45/45 pass**, Maven BUILD SUCCESS, kết thúc 19:13:06;
  `tmp/final-findings-final-rerun.log`. Reviewer đã kiểm patch fixture, không thấy
  regression actionable. Các assertion spool tồn tại khi timeout, late ACK/
  writer closure, spool deletion và recovery giữ nguyên.
- Tổng hợp **report mới nhất từng set** sau full + rerun: **2.361 tests,
  0 failures/errors, 26 skipped**. Đây là coverage qua hai lượt, **không phải một
  full run đơn lẻ xanh sau sửa fixture**. Không chuyển skip provider/live/demo/
  load/benchmark/artifact fixture thành PASS.

## Operator gates còn lại trước activation thật

1. **PG prod hiện hữu:** áp dụng ownership/grants bằng operator theo
   [runbook roles](postgresql-roles.md), provision riêng ba credential rồi kiểm
   lại deployment. Không reset volume. Core còn có secret migrator cho startup
   Flyway: đây là tách SQL privilege, chưa phải cách ly secret trước container RCE.
2. **Gateway release:** build/publish image versioned, đặt `GATEWAY_IMAGE_TAG`,
   rollout và kiểm blackbox trên topology thật. Không cần xóa volume cũ tự động.
3. **Backup:** provision protected config/DB credential/separate R2 credential,
   age recipient + identity recovery offline, disk capacity, tài khoản lịch chạy
   và alert sink; chạy upload/download/restore thật trước khi bật lịch.
   Bucket đã chọn là `smartcattle-attachments`, prefix `db-backups/`.
   Prefix không tự cách ly IAM; bucket-wide app write có thể phá availability.
   Theo [hướng dẫn automation](postgresql-backup-automation.md), kiểm prefix lock
   hoặc quyết định bucket riêng nếu cần isolation mạnh hơn.
   **Cập nhật quyết định sau báo cáo này:** operator đã chọn `smartcattle-backups`
   riêng; tool/example đã đồng bộ. Xem [R2 live fixture](2026-10-09-backup-r2-live-verification.md)
   để phân biệt upload/restore đạt với conditional DELETE/cleanup chưa đạt.
4. **Remote pruning:** giữ `Retention.Enabled=false` và
   `ConditionalDeleteVerified=false` cho đến khi canary thật chứng minh ETag sai
   bị từ chối và object còn nguyên. Việc gửi `If-Match` không tự chứng minh provider
   thực thi điều kiện. Tài liệu [R2 S3 compatibility](https://developers.cloudflare.com/r2/api/s3/api/)
   chưa đủ để khẳng định conditional DELETE; không nới gate để chạy cho qua.
5. **CI và tích hợp:** chạy GitHub workflow sau commit, cấu hình required checks;
   FE/mobile xử lý expired replay bằng read/reconcile, không tự đổi key để gửi lại.
   FE acceptance, provider thật và load test triển khai vẫn là gate riêng.

Không còn lỗi code đã xác nhận bị cố ý để lại trong 11 nhóm trên. Các bước
activation có quyền/credential/topology thật không được tự thực hiện chỉ vì code
và fixture pass. Đây cũng không phải cam kết hệ thống không thể còn lỗ hổng.

## Cleanup

Đã đóng các worker của lượt này, gỡ temporary POM/runner, hai output directory
cách ly và file `exec` (7 byte do mock tạo); giữ log/report làm bằng chứng.
D: free space tăng từ 147.879.350.272 lên 148.067.250.176 byte ở thời điểm đo
(chênh lệch khoảng 179 MiB; có thể gồm hoạt động nền).
Ba tag `smartcattle-architecture-{core,ai,gateway}:20261009` không có container
sử dụng đã được gỡ. Không prune Docker, không xóa volume/container test/dev,
không suy diễn số byte image thành dung lượng ổ đĩa thực đã thu hồi.

Lượt telemetry dùng output riêng `target-telemetry-regression`, temporary POM,
YAML không có import `.env` và runner riêng. Các artifact tạm này được dọn sau
khi full Core kết thúc; giữ RED/GREEN/full logs và summary làm bằng chứng.
Reviewer của patch đã đóng; không commit/push hoặc kích hoạt operator gates.

Lượt ba finding cuối đã đóng worker/reviewer, gỡ hai script chẩn đoán/refs tạm
và tag image test `smartcattle-architecture-core:final-findings-20261009` sau khi
xác nhận không có container sử dụng. Image đã kiểm có ID
`sha256:c4be5fd33744031327618466caa77e8e59e63c22f77cf7e135243d6dc370eb55`.
Giữ logs/reports làm bằng chứng; không prune Docker hoặc xóa DB/volume dev.
Protected operator draft ở `backups/operator/backup-automation.local.json`
đã kiểm ACL và trạng thái tắt; không chứa credential mới, không bật lịch/R2.
Runner/POM/YAML/output full Core được dọn sau khi test kết thúc; giữ logs,
full RED summary/XML và kết quả tổng hợp riêng trong `tmp/`.
Đã xóa 38.922.670 byte artifact trong đúng output tạm; D: free tăng từ
146.653.290.496 lên 146.697.465.856 byte tại lúc đo (có thể gồm hoạt động nền).
Kiểm lại: 0 DB/role fixture của role gate, 0 DB của native backup drill,
0 container role fixture và 0 Maven process dùng POM riêng của lượt này.
Index Git vẫn rỗng; HEAD không đổi, chưa commit/push.
