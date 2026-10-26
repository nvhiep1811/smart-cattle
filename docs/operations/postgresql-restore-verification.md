# Bằng chứng backup/restore PostgreSQL

Ngày 06/10/2026, baseline580c0c6 + local changes. Real DB fixture drill PASS;
review cuối/full Core/package ghi riêng, không phải production DR/FE acceptance.

## Đã kiểm chứng

- age/age-keygen v1.3.2 do người dùng cài, gọi absolute WinGet Links; không đổi PATH.
- 10/10 Python→PowerShell behavior tests: custom archive/file copy, encrypted bundle
  integrity, missing age, password canary, target existing/race, corrupt/key/major,
  traversal/junction/no overwrite, dry-run và process timeout/bounded output/child env.
  External CLI adapters của gate này là **mock**, không chứng minh crypto/provider thực tế.
- Intermediate real run `0ded36a5a12541a28d99e80c678ba28d`: encryption/restore PASS,
  bounded table rows matched; schema gate RED vì physical ordinal gaps của cột users
  đã drop. Đã đổi comparison sang active-column logical order + type/size/defaults,
  không bỏ kiểm tra schema. Cleanup PASS, không còn DB source/target của run này.

## Gate cuối phải đạt

Run `6767103a29b24d8fa4fbfe168ebb05fd` đã đạt tất cả gate dưới đây trên PostgreSQL16.14:
encryption/negative boundaries/restore/verification/cleanup PASS, 112.971 giây,
remainingTargets rỗng. Truy vấn metadata sau cleanup xác nhận không còn `sc_restore_src_*`/
`sc_restore_dst_*` do lượt này tạo. Không còn identity/pgpass/plaintext; giữ ownership ledger,
sanitized report và encrypted fixture bundle trong ignored backups, không commit artifact.
Expanded tooling suite ban đầu 12/12 PASS; sau final review đạt **18/18 PASS**
(`reviewer-final-tooling-2.log`, 117.081s), syntax PowerShell AST zero errors. Cleanup helper được
kiểm thêm marker sai, ledger/container sai và job còn hoạt động — không DROP trong cả ba case.
Sau extraction helper, real drill cuối chạy lại và được ghi riêng; không reuse intermediate PASS.

Run sau extraction `b1f626abab414b8ab430dec9dde8c638` PASS 133.515s, remainingTargets rỗng.
Final review phát hiện thêm 5 Important trong tooling; đã tái hiện RED và sửa:
actual archive majors/full decode trước CREATE, immutable container ID, fail-closed remote
completion, cleanup PENDING nonzero + durable sanitized result, CREATE acknowledgement UNKNOWN.
Test hai public entrypoint xác nhận trạng thái operation PASS không bị mất dù cleanup thất bại.
Drill sau hardening `bd502b3683ed412d8f038fbdd8408a04` đã **PASS**, 112.233s:
encryption/restore/verification/cleanup PASS, remainingTargets rỗng. Metadata query sau chạy
xác nhận 0 DB `sc_restore_src_*`/`sc_restore_dst_*`; kiểm file xác nhận 0 identity/pgpass/dump plaintext.
Report: `backups/restore-drills/bd502b3683ed412d8f038fbdd8408a04/restore-verification.json` (ignored).
Không dùng run b1f… thay bằng chứng runtime của bản mới. Reviewer đã hoàn thành và được đóng,
không spawn lại. Package Core `-DskipTests package` EXIT0, jar build 06/10 09:43.

## Hồi quy Core — giữ nguyên kết quả RED và lần chạy lại

- Full `mvn -q test`: 344 suites/2273 cases, 25 opt-in skipped, **1 failure + 2 errors**.
  Ba case đều là fixture: adapter FCR dùng timestamp thiếu giây; growth/FCR giữ expectation
  worker403 cũ; legacy V88 growth fixture SELECT * từ V92 membership có thêm alias.
- Đã sửa đúng fixture/expectation; không đổi production Core sau snapshot của full run.
  Chạy lại 12 linked suites/109 cases: **EXIT0, 0 failure/error/skip**; cả ba suite RED đã PASS.
- Reports được refresh của toàn lượt có 0 failure/error; không gọi full invocation đầu là PASS,
  không cộng trùng focused/recheck vào số unique cases. Fixture restore seed và verify chạy riêng
  theo mode opt-in; report JUnit cuối chỉ giữ mode verify (mode kia skipped), không phải seed bị bỏ qua.
- Không chạy lại một full invocation thứ hai. Chi tiết RED/recheck ở hai ledger/log của lượt này;
  các opt-in live-provider/FE/production không được suy là đã nghiệm thu từ regression sandbox.

Full migration fixture hai tenant trên PG16.14/test55432; preserve alias/account,
growth correction, feed evidence, diagnosis assessment, subscription snapshot/quota/receipt/
settlement, outbox bytea/jsonb/lease và attachment metadata. So sánh Flyway rows/checksums,
catalog columns/functions/triggers/sequences/index/FK/check/unique, counts và exact fixture values;
outbox đúng key decrypt, sai key reject; valid/invalid constraint rollback.

Negative thật: ciphertext bị sửa, identity sai, target đã có, source=target; không tạo
target trên failure. Cleanup xác minh marker/ledger/containerId trước drop, không FORCE;
private identity/pgpass/plaintext gỡ sau jobs dừng; sanitized report giữ trong ignored backups.

Trong drill không chạy Core/provider/jobs hoặc copy dữ liệu thật; regression Core là gate riêng ở trên.
FE/mobile/offsite/retention/schedule/RPO/RTO/
provider reconciliation/DR toàn hệ thống còn là gate độc lập theo [runbook](postgresql-backup-restore-runbook.md).
