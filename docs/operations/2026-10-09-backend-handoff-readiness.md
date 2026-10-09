# Chốt kiểm chứng backend trước bàn giao — 2026-10-09

## Kết luận

Các gate backend đã chạy dưới đây đạt sau khi đối soát và chạy lại một fixture
JVM con bị lệch schema. Reviewer độc lập không xác nhận thêm finding actionable
trong phạm vi được giao. Có thể chuyển sang lọc/tách commit bàn giao FE; chưa
commit/push trong lượt này. Đây không phải chứng nhận tuyệt đối không còn lỗi,
nghiệm thu FE/mobile hay kích hoạt backup production.

## Snapshot và phạm vi

- Branch `feature/phase-3a-agent`, HEAD `597db1113de59b4926541804ddef970d579d4ee3`.
- Bao gồm thay đổi tracked, unstaged và untracked của Core, AI, gateway, Docker,
  migrations, contracts và tooling vận hành; không sửa demo FE, notebook, bản
  thảo luận văn hoặc thay đổi Git history.
- Source copy cách ly: `tmp/backend-acceptance-20261009-223814`, 1.305 file.
  Đối chiếu SHA256 với workspace: chỉ hai file runner/test CI khác sau lượt sửa
  được duyệt bên dưới. Không sao chép `.env` vào snapshot.
- PostgreSQL test 55432, Redis test 16379/database 15. Không reset DB, thay mật
  khẩu hoặc dùng database/container của dự án khác. Provider thật không được
  bật trong Core regression; bộ workload chỉ thay cổng LLM bằng stub.

## Sửa thêm đã được duyệt

`tools/ci/backend_gates.py` trước đây truyền PayOS base URL loopback dù transport
disabled; guard origin của Core vẫn kiểm cấu hình này nên runner không khởi tạo
context được. Runner chuyển sang origin chính thức `https://api-merchant.payos.vn`,
vẫn `PAYOS_ENABLED=false`, không chuyển merchant credentials vào test.

Regression tại `tools/ci/tests/test_backend_gates.py` tái hiện RED, sau sửa full
suite CI **19/19 PASS**. Không nới guard production, không gọi PayOS thật.
Reviewer độc lập kiểm lại riêng sửa này, không xác nhận lỗi mới.

## Kiểm chứng mới hoàn tất

| Gate | Kết quả | Ranh giới |
| --- | --- | --- |
| Core full | 2.406 test, 1 failure, 0 errors, 26 skips ở invocation đầu hoàn tất | Failure là fixture schema JVM con, đã chạy lại bên dưới; giữ report RED |
| Attachment crash/upload/recovery | 26/26 PASS | JVM con dùng cùng schema giả; thực sự đến PUT rồi bị kill và recovery giữ bằng chứng bền vững |
| Core–AI contract và parser JAR | 21/21 PASS | FastAPI loopback và executable attachment-validator artifact thật |
| Workload | 2/2 PASS | Trang trại giả 100/500 bò, bốn client đồng thời, pool DB 4, HTTP/DB/Redis thật; LLM stub |
| AI full | 85/85 PASS | Không dùng model approval để suy ra độ chính xác lâm sàng |
| AI lean startup | 4/4 PASS | Runtime dependency/startup guards |
| Backup/native tooling | 67/67 PASS, không skip | PostgreSQL/age thật, offsite fake CLI; cleanup fixture PASS |
| Gateway runtime | 16/16 PASS | Dev/prod Nginx fixtures riêng, không thay deployment hiện tại |
| PostgreSQL role isolation | 5/5 PASS | 99 SQL migrations, quyền migrator/runtime/backup thực trong fixture; không phải smoke image Core mới |
| CI / architecture / probe / Compose | 19/19, 3/3, 4/4, 3/3 PASS | Compose render dùng cấu hình giả |
| Core package / AI package | PASS | Core JAR và parser classifier; AI wheel/sdist, ONNX inference từ wheel đã giải nén |
| Dockerfile Core/AI | `build --check` PASS | Không diễn giải thành build/redeploy image mới |
| OpenAPI | 39 tài liệu, 2.229 refs, 0 refs hỏng/ngoài repo | Kiểm cấu trúc reference; test contract riêng ở trên |
| Secret pattern check | 116 file, không có candidate theo bộ pattern | Không phải kiểm chứng toàn diện credential/CVE |

Inventory Surefire cuối cùng sau full run và rerun riêng: **2.407 test records,
2.384 PASS, 23 SKIP, 0 failures/errors**. Đây là kết quả hợp nhất theo test suite,
không phải một invocation full duy nhất đạt. Opt-in workload đổi một skipped
parameterized container thành hai test thực, nên tổng tăng một.

Full-run failure xảy ra vì Surefire truyền schema qua JVM properties nhưng child
JVM native không kế thừa chúng, nên không thấy actor fixture. Helper kiểm chứng
riêng truyền ba schema properties qua `JAVA_TOOL_OPTIONS` tổng hợp, không nhận
secrets/config production; chạy lại toàn bộ nhóm attachment đạt. Không sửa
production source hay làm yếu assertion để che failure.

Workload thực hiện mỗi case 100 reads và bốn submit cùng idempotency key:
không có HTTP 5xx, ledger `used=1`, `reserved=0`, cleanup owned Redis keys/schema
PASS. Read p95 cao nhất khoảng 204 ms (100 bò) và 143 ms (500 bò) trên máy này;
không suy ra công suất production, độ trễ provider thật hoặc tải mobile thực tế.

## Backup R2 và các gate không được ghi nhầm thành PASS

- Lượt live R2 trước đã chứng minh upload/download SHA256, age decrypt và restore
  từ bản tải lại; cleanup hai object giả và recovery đã có receipt PASS. Giữ
  lịch sử canary DELETE sai ETag thất bại, không chạy lặp để tạo thêm object rác.
  Xem [bằng chứng live R2](2026-10-09-backup-r2-live-verification.md).
- Operator xác nhận bucket `smartcattle-backups` private, backup token chỉ scope
  bucket này, app token không có quyền vào đó. Đây là xác nhận operator, không
  phải suy luận từ HEAD/PUT hoặc kiểm chứng độc lập mọi quyền trên dashboard.
- Fresh config projection: automation và retention đều disabled,
  `ConditionalDeleteVerified=false`. DB source, backup role/container, age
  recipient, task account và DB credential operator chưa được cấu hình đầy đủ.
  R2 credential tồn tại, không xuất giá trị. Chưa register task hoặc activation.
- Production backup schedule/restore bằng operator credential thật và lựa chọn
  retention tương thích R2 vẫn cần provision/quyết định vận hành riêng. Không
  coi feature automated remote pruning là đã nghiệm thu hoặc tự bật fallback.
- 23 Core skips còn lại là các opt-in provider/gateway/scanner/scope/Gemini live,
  seed demo, restore-tool và retention benchmark. Native backup thật đã chạy
  trong suite tooling riêng; không biến các skip còn lại thành PASS.
- Inbox/PayOS/provider thật từng có bằng chứng riêng, nhưng không gọi lại trong
  lượt này. FE/mobile end-to-end, production load/provider latency và Vision
  holdout độc lập vẫn là gate tích hợp/nghiệm thu tương ứng.
- Dev readiness probe hiện PASS nhưng container đang dùng image cũ; không dùng
  kết quả đó để chứng minh snapshot mới đã deploy. Không chạy exhaustive CVE
  scanner trong lượt này.

## Bằng chứng và cleanup

Log local, XML RED/rerun, tổng kết JSON và hashes artifact được giữ trong
`tmp/backend-acceptance-20261009-223814`; không tự đưa vào commit. Full run gốc
`core-full-run.log`/`core-full-summary.json` không bị viết lại thành xanh.
`final-inventory-summary.json`, `attachment-summary.json`, `contract-summary.json`
và `workload-summary.json` ghi rõ nguồn kết quả hợp nhất và từng rerun.

Reviewer đã đóng; workload/gateway/native backup tự dọn fixture. Build cách ly
và schema `be_accept_20261009_223814` được dọn riêng sau khi giữ bằng chứng;
không sweep schema, Redis hoặc remote bucket. Receipt cleanup local ghi phạm vi
và dung lượng thực. Không thay config operator, `.env`, container dev/prod hoặc
file người dùng. Index Git vẫn rỗng; chưa commit/push.
