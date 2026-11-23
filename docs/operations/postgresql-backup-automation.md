# PostgreSQL backup automation — operator opt-in

## Trạng thái và ranh giới

Code có, **chưa deploy**: không đăng ký Scheduled Task, provision credentials, thay đổi
DB thật, upload backup cũ hay gọi bucket R2 trong bước triển khai này. Config example có
`Enabled=false` và các trường `null` cố ý chưa điền; không phải cấu hình chạy được.
Chỉ dùng PowerShell 7, AWS CLI v2 và hardened
`tools/database/backup-postgres.ps1` / `SmartCattleBackup.psm1` hiện có.

Bucket backup riêng đã được operator chọn: `smartcattle-backups`; namespace cố định
`db-backups/<automationId>/<runId>/`. Chỉ có `database.dump.age` và `manifest.json`.
Không upload dump plaintext, age identity hay credentials. Không tạo public URL, đổi
bucket policy/lifecycle hoặc dùng credentials app. Object key/metadata và monitor output
không chứa database name/PII; manifest v1 vẫn chứa source DB/image/Git và chỉ ở bucket private.

Prefix là ranh giới **tool/tổ chức**, không phải IAM isolation. Cấp Object Read & Write
cho credential backup riêng chỉ trên `smartcattle-backups`; credential app không được
truy cập bucket này. Tắt Public Development URL và custom domain công khai. Đây là tách
quyền theo bucket, không cô lập khỏi quản trị viên/tài khoản Cloudflare bị xâm nhập.
Age private identity phải ở ngoài app/container/app secrets và có recovery copy offline;
encryption bảo vệ nội dung, không bảo vệ availability trước delete.

Không dùng bucket attachments cho backup. Operator có thể cân nhắc prefix bucket lock cho
`db-backups/` với thời hạn **phù hợp retention**, kiểm canary và kế hoạch recovery trước
activation. Objects còn locked không được prune; automation fail cleanup/preserve, không
bypass lock. Lock không thay thế read/access isolation, và quyền quản trị thay đổi lock
cũng phải nằm ngoài app. Không tự đổi token, policy hoặc configure lock trong task.

[Scoped temporary credentials](https://developers.cloudflare.com/r2/api/s3/temporary-credentials/)
có thể giới hạn object/prefix, nhưng cần cơ chế issuance/renewal được provision riêng;
không giữ parent bucket-wide credential trong app rồi coi đó là prefix isolation.
Code hiện không tự cấp/renew temporary credentials. Tham chiếu
[R2 authentication](https://developers.cloudflare.com/r2/api/tokens/) và
[prefix bucket locks](https://developers.cloudflare.com/r2/buckets/bucket-locks/).

## Config và secret references

Sao chép `tools/database/backup-automation.example.json` tới vị trí operator quản lý,
ngoài repo/app `.env`, rồi điền bằng định danh thực đã xác minh:

- `AutomationId`: UUID `N` lowercase 32 hex, ổn định cho một writer/namespace. Không tái
  sử dụng ID của deployment khác hoặc đổi ID chỉ để bypass state.
- `Endpoint`: HTTPS account endpoint R2 thật, không placeholder. Tool hiện chỉ nhận
  default-jurisdiction `https://<32hex>.r2.cloudflarestorage.com`, region `auto`.
- `Container`, `Database`, `BackupUser`: container/source/least-privilege backup role
  đã provision. Tool không tạo role hoặc đọc app `.env`.
- `AgeRecipient`: native public `age1...` thật. Private identity không có trong config;
  giữ offline, có bản phục hồi ngoài host và kiểm decrypt bằng restore drill.
- `DatabaseCredentialFile`: SecureString CLIXML của **Windows task account trên máy này**
  (DPAPI), không PSCredential object, không mật khẩu trên command line.
- `R2CredentialFile`: AWS shared-credentials INI riêng, profile đúng `AwsProfile`, chứa
  Access Key ID/Secret Access Key backup riêng (session token khi cần), không app/default
  profile/config. Không dùng `credential_process`, SSO, role chaining hoặc credential URI.
- `AwsCliPath`: executable AWS CLI v2 absolute/trusted. Child process dùng config AWS
  rỗng có sẵn, không kế thừa app AWS/PG/provider environment hoặc proxy environment.
- `OutputRoot`: **directory riêng chưa tồn tại** cho automation này, không root drive,
  workspace/home/temp root hoặc junction. Tool tạo ACL và ownership marker lần đầu;
  directory đã có mà không đúng marker/ACL bị từ chối, không sửa ACL để nhận ownership.
- `MinimumFreeBytes`, `MaxArchiveBytes`, `TimeoutSeconds`, `Attempts`: chọn theo tải thật.
  Hiện single PUT, không multipart; archive vượt giới hạn bị giữ local và fail, không
  upload một phần. SHA verification tải lại cả ciphertext, cần disk/bandwidth tương ứng.
- `Schedule.Account`, `DailyAt`, `TimeZoneId`: tài khoản Windows rõ ràng, daily time;
  timezone host phải là `SE Asia Standard Time`. Tool không đổi timezone máy.

Config và hai secret files cần ACL protected: chỉ task-account/operator, SYSTEM và
Administrators được allow; không inherited Everyone/Users/Authenticated Users. Không
commit những file này. Task account cần Docker access, read secrets/tools, write riêng
OutputRoot; code/scripts/executables cũng phải ở thư mục trusted, không user khác ghi được.

Tạo DB CLIXML dưới đúng account (operator tự chạy sau approval, không phải lệnh đã thực hiện):

```powershell
$dbPassword = Read-Host 'Backup role password' -AsSecureString
$dbPassword | Export-Clixml -LiteralPath 'D:\OperatorSecrets\smartcattle-backup-db.clixml'
$dbPassword.Dispose()
```

Provision INI qua secret manager/editor bảo mật, không `aws configure` default profile
hoặc đưa secret vào shell history. Áp ACL bằng tooling đã duyệt; helper có sẵn có thể dùng
qua module scope `Protect-BackupPath`. Luôn xác minh `Get-Acl` dưới task account sau provision.

## Flow, retry và resume

`run-backup-automation.ps1 -Mode Backup`:

1. Validate protected config/references, output ownership, disk headroom; lấy exclusive
   file lock. Không overlap writer/monitor/retention trên cùng OutputRoot.
2. Gọi hardened local backup, phải `BackupStatus=PASS`, `CleanupStatus=PASS`, không remaining
   targets. Đường dẫn trả về phải là `<OutputRoot>/<runId>/bundle/`; plaintext cleanup do module
   hardened chịu trách nhiệm, không có duplicate dump implementation.
3. Tạo ledger mới `PENDING` exclusive; pin hashes và khóa read-sharing archive/manifest
   trong lúc upload. Kiểm strict manifest/hash và native age header trước offsite I/O.
4. HEAD đúng ciphertext key; chỉ 404/NoSuchKey/NotFound rõ ràng được coi absent. PUT mới có
   `If-None-Match: *`; không overwrite object đã có. Lost ACK được reconcile bằng HEAD/download
   cùng key/bytes/hash/owner/run, retry tối đa `Attempts`, không tạo run/key mới.
5. GET conditional theo ETag, kiểm SHA256/bytes trên file thật, HEAD lại chống thay đổi.
   Sau archive verification mới upload manifest; manifest cũng download/hash verify.
   Metadata SHA/ETag **không thay thế** download SHA. Ledger chỉ `VERIFIED` sau tất cả gates.

Lỗi CLI/process/cleanup trả nonzero, provider output bị giữ kín; bundle/ledger được giữ
để operator kiểm tra. `Resume` chỉ nhận run trong OutputRoot có ledger đúng owner, snapshot/hash
và completed local cleanup, không nhận manifest/path tùy ý. Không chạy lại dump. Một run đã
`VERIFIED` mà object missing/retired không được tự upload lại. Không blind retry local dump
`PENDING` staging; xem runbook để kiểm remote job đã dừng.

```powershell
# Điền config thực/protected trước. DryRun chỉ plan, không đọc secrets/gọi Docker/R2.
pwsh -NoProfile -NonInteractive -File tools/database/run-backup-automation.ps1 `
  -ConfigPath 'D:\OperatorSecrets\backup-automation.json' -Mode Backup -DryRun

# Chỉ sau main/operator xác nhận live target và lần chạy/upload riêng.
pwsh -NoProfile -NonInteractive -File tools/database/run-backup-automation.ps1 `
  -ConfigPath 'D:\OperatorSecrets\backup-automation.json' -Mode Backup

# RunId lấy từ ledger của run đã xác minh, không wildcard/UUID tự đoán.
pwsh -NoProfile -NonInteractive -File tools/database/run-backup-automation.ps1 `
  -ConfigPath 'D:\OperatorSecrets\backup-automation.json' -Mode Resume -RunId '<owned-run-id>'
```

## Freshness và retention

Native fixture verification additionally applies the 96 current repository SQL migrations
before encryption and restores their application tables/functions/triggers, cattle with its
mandatory intake, email fingerprint, committed progress and tenant FK. It also checks the
synthetic binary/Unicode/unique fixtures. This is not a dump of development data, a full
disaster-recovery exercise, or verification of a real R2 endpoint; the offsite CLI is stubbed.

Monitor list **offsite** namespace với pagination bounded (100 pages ×100 keys), kiểm
download/hash/manifest/age của complete pairs rồi chọn snapshot UTC mới nhất. Không tin
local success, metadata timestamp, upload time hoặc LastModified để làm mới RPO. Freshness
tính từ manifest `startedAt` conservatively; snapshot quá `FreshnessHours` trả `STALE`,
không có bundle verified trả `MISSING`. JSON chỉ có trạng thái/thời điểm/age/count uncertain.
Entrypoint monitor exit2 khi stale/missing/uncertain, exit1 khi CLI/inventory/cleanup lỗi.
Không có alert delivery channel được tự provision: operator phải nối nonzero task result
với monitoring/notification của hệ thống mình và kiểm cảnh báo bằng failure drill.

Retention `Enabled=false` mặc định, cần activate riêng; `-Mode Retention` cũng từ chối
khi chưa enabled. Trước bất kỳ delete nào phải list/verify **toàn bộ** candidates; một
incomplete/foreign/corrupt/extra-key/uncertain bundle abort cleanup, giữ objects và fail.
Giữ newest `KeepLast` (ít nhất1), newest từng tuần UTC trong `KeepWeekly` tuần quan sát,
mọi snapshot chưa quá `MinimumAgeDays` và `ProtectedRunIds` (pre-migration do operator ghi).
Delete chỉ hai exact owned keys, từng object với ETag `If-Match`, manifest trước/archive sau,
HEAD xác minh absent. Unsupported conditional delete/error/race không fallback unconditional;
partial/uncertain bundle được giữ cho operator, không sweep wildcard prefix/bucket.

`Retention.ConditionalDeleteVerified=false` là gate riêng, mặc định false cho cả config
v1 cũ thiếu trường này. Không bật `Retention.Enabled` khi chưa có canary trên đúng
endpoint/bucket/CLI: DELETE với ETag cố ý sai phải trả `412 PreconditionFailed` và HEAD/GET
phải chứng minh object vẫn nguyên; ETag đúng mới được xóa object canary. Canary chỉ dùng
object giả đã xác nhận phạm vi riêng, không một backup thật. Nếu provider bỏ qua header,
không hỗ trợ điều kiện hoặc không chứng minh được kết quả, giữ remote pruning tắt.
Boolean này là **attestation của operator**, không phải bằng chứng do tool tự kiểm tra.
Tài liệu [R2 compatibility](https://developers.cloudflare.com/r2/api/s3/api/) hiện không
xác nhận rõ `If-Match` cho DeleteObject; hỗ trợ PUT/GET/HEAD không suy ra DELETE.

Canary trên endpoint R2 thực ngày 2026-10-09 đã xác nhận PUT trùng key và GET sai ETag
bị từ chối, nhưng DELETE với ETag cố ý sai vẫn xóa object giả (HEAD xác nhận absent).
Do đó **không bật `Retention.Enabled` hoặc `ConditionalDeleteVerified`** trên cấu hình
này. Lượt backup/download SHA256/restore bằng dữ liệu giả đã đạt độc lập; điều đó không
nghiệm thu remote pruning. Test harness giữ object mã hóa/evidence khi không thể cleanup
an toàn; không fallback sang DELETE vô điều kiện, không đổi retention của operator.

Local encrypted retention có opt-in **riêng**: top-level `LocalRetentionEnabled=false`
mặc định (v1 config thiếu trường này cũng được coi false), khác `Retention.Enabled`
cho offsite. Cùng policy keep-last/weekly/min-age/protected IDs, nhưng chỉ tính trên các
local payload đang có, thuộc automation này và được verify offsite. `-Mode LocalRetention`
không dump/upload/delete offsite; sau `Backup` hoặc `Retention`, nếu bật cả hai thì local
chạy **trước** offsite prune để còn complete counterpart cho download verification.

Chỉ UUID run root trong OutputRoot có protected ownership ledger `VERIFIED` + cleanup PASS,
local manifest/ciphertext hash khớp ledger và **fresh download/hash verified complete offsite
bundle** mới eligible. Plan toàn bộ local inventory trước delete; foreign/pending/mismatch,
missing/corrupt offsite, junction/reparse, extra file/directory hoặc out-of-scope entry giữ
nguyên payload, fail cleanup/nonzero. Không nhận ownership của backup historical không có
ledger. File đã prune để lại metadata-only run; rerun không tái tạo/xóa metadata.

Chỉ `[IO.File]::Delete` một exact leaf `<OutputRoot>/<runId>/bundle/database.dump.age`,
không recursive/rmdir/wildcard, không xóa ledger, manifest hay file lạ. Hash/layout và offsite
ETags được recheck ngay trước delete; exclusive automation lock/owner-only ACL không thay thế
việc giữ task account/scripts trusted và tránh operator khác mutate cùng root concurrently.
Delete-denied/changed/uncertain trả nonzero, giữ targets còn lại; không rollback payload đã
prune thành công trước một lỗi sau đó. Metadata được giữ để operator đối soát và retrieve
ciphertext offsite khi cần. **Trong task chỉ thử prune synthetic fixtures, không xóa file
operator hoặc backup thật.** Không bật bucket-wide lifecycle bypass protection list.

```powershell
# PLAN ONLY; lệnh actual cần operator approval riêng, chưa thực hiện với config thật.
pwsh -NoProfile -NonInteractive -File tools/database/run-backup-automation.ps1 `
  -ConfigPath 'D:\OperatorSecrets\backup-automation.json' -Mode LocalRetention -DryRun
```

### Chi phí monitor/verification

Monitor hourly hiện **full-download tất cả complete archives** trong owned namespace mỗi
lần để kiểm SHA256; không chỉ HEAD/metadata hay latest ledger. Nếu tổng ciphertext là S GiB,
24 lần/ngày xấp xỉ **24×S GiB download/ngày**, chưa tính uploader verification, local/offsite
retention và restore. Ví dụ 18 archives ×2 GiB =36 GiB/lượt, khoảng864 GiB/ngày. Cần disk cho
verification temp, bandwidth/runtime headroom; task timeout2h có thể không đủ cho inventory
lớn. Không activate hourly task trước khi sizing/approval; operator có thể chọn lịch monitor
riêng đã duyệt. Chưa triển khai candidate-only optimization để không giảm guarantee hash/
complete-bundle validation trong bản vá retention này; không coi HEAD/LastModified là đủ.

## Scheduled Task — plan mặc định, không tự register

```powershell
pwsh -NoProfile -File tools/database/install-backup-automation-task.ps1 `
  -ConfigPath 'D:\OperatorSecrets\backup-automation.json'

# Operator tự thực hiện sau approval, dưới account đã provision DPAPI/Docker/ACL:
$taskCredential = Get-Credential -UserName '<configured-task-account>'
& tools/database/install-backup-automation-task.ps1 `
  -ConfigPath 'D:\OperatorSecrets\backup-automation.json' -Register -Credential $taskCredential
```

Hai tasks có tên theo automation UUID: Backup daily (mặc định02:00), Monitor hourly.
PS7 absolute executable, `-NoProfile -NonInteractive`, không secret command args, privilege
Limited, IgnoreNew overlapping instances, execution limit2h. Task names đã tồn tại bị từ chối,
không `-Force` overwrite. Nếu registration một phần fail, operator inspect **đúng hai names**
trong plan; không bulk unregister và không kết luận không có task sau lost ACK.
Installer không bảo đảm DPAPI/Docker authentication/notification chỉ vì register thành công.
Không bật tự retry task để tạo snapshot/run mới vô hạn; uploader tự bounded retry cùng object.

## Kiểm chứng và gates activation

```powershell
python -m unittest discover -s tools/database/tests -p 'test_*.py' -v
```

Automation tests chạy module/entry behavior qua fake local-backup/S3 CLI adapters, thật file,
ACL, hash, process environment và exit state; không grep source. Nếu thiếu `pwsh`, automation
suite skip rõ ràng; không suy diễn skip là pass. Linux CI có pwsh vẫn dùng temp/portable paths,
không `USERPROFILE` fallback hoặc local username paths. Windows AppContainer không hỗ trợ
operator-only ACL: chạy fixture tests trong exec được cấp quyền, không bỏ gate ACL production.

Native automation drill không dùng Maven (Docker API phải được main/operator xác nhận):

```powershell
$env:SMARTCATTLE_NATIVE_FIXTURE = '1'
try { python tools/database/tests/test_native_backup_automation.py }
finally { Remove-Item Env:SMARTCATTLE_NATIVE_FIXTURE -ErrorAction SilentlyContinue }
```

Chỉ `smartcattle-phase2c-pg` host55432; source/target mới theo GUID, ownership ledger và
database marker. Dùng helper hardened hiện có, DPAPI fixture credential và age identity
ephemeral; custom dump/encrypt/restore thật. Chỉ adapter offsite bị thay bằng fake CLI,
không AWS/R2 calls. Kiểm counts 2/2/2, bytea, Unicode JSON, unique/FK; cleanup chính xác
hai DB fixture và staging, không DROP FORCE. Temp fixture được xóa sau PASS; nếu cleanup
uncertain thì giữ protected temp, trả FAILED/PENDING. Report không secrets/DB names tại
`tmp/backup-automation-drills/<runId>.json`. Lượt native mới còn restore 96 SQL migrations
ứng dụng và các bất biến đã nêu ở trên; không chứng minh toàn bộ luồng nghiệp vụ hoặc DR.

### Lượt native fixture dùng R2 thật (opt-in riêng)

`tests/powershell-automation-harness.ps1 -Scenario native-fixture` mặc định vẫn chỉ dùng
fake offsite. Sau khi operator duyệt đúng bucket/credential và các object giả có thể được
tạo/xóa, chạy từ root repo:

```powershell
pwsh -NoProfile -NonInteractive -File tools/database/tests/powershell-automation-harness.ps1 `
  -Scenario native-fixture `
  -LiveR2ConfigPath 'D:\KLTN\smart-cattle\backups\operator\backup-automation.local.json' `
  -ApproveLiveR2
```

Hai tham số live phải đi cùng nhau và chỉ nhận scenario này. Tool kiểm ACL, bucket riêng
và endpoint trước đọc credential; chỉ kế thừa các reference R2, không kế thừa source DB,
schedule, retention hoặc bật `Enabled` trong file operator. DB/password/age identity,
automation UUID và namespace được tạo riêng cho fixture. Không dùng private identity thật
hay dữ liệu app; chỉ restore **bản tải lại từ R2 đã kiểm SHA256**.

Đọc trường `ok`, `nativeFixture.Status`, `Backup`, `Restore`, `Cleanup` trong JSON;
exit code của harness test không thay thế các trạng thái này. Conditional DELETE không
đạt không cản kiểm backup/restore, nhưng remote cleanup vẫn fail-closed: tổng kết FAILED /
PENDING và giữ encrypted fixture cùng evidence để operator xử lý riêng. Không gọi retention
thật hoặc tự đăng ký lịch. Báo cáo sanitized ở `tmp/backup-automation-drills/<runId>.json`.

Drill Flyway/schema application bằng Java vẫn qua `verify-postgres-restore.ps1`, chỉ sau
khi main xác nhận Maven không chạy concurrently. Cả hai không dùng Spring/jobs/providers
hoặc live rows. Không dùng bằng chứng cũ để nhận là đã chạy automation mới.

Còn activation gates: source/role; age recipient + recovered identity; separate R2 token/INI
và DB DPAPI; config/ACL/task account; writable private OutputRoot; live target approval; tiny
owned R2 canary kiểm conditional PUT/GET/DELETE và negative collision; real snapshot restore;
retention enable/protected runs; timezone/schedule register và alert integration. **Chưa làm**
những thao tác external này trong task code/test. Backup daily không phải PITR/WAL hay DR toàn hệ.

Tham chiếu: [R2 S3 compatibility](https://developers.cloudflare.com/r2/api/s3/api/),
[AWS CLI conditional PUT](https://docs.aws.amazon.com/cli/latest/reference/s3api/put-object.html),
[AWS CLI conditional DELETE](https://docs.aws.amazon.com/cli/latest/reference/s3api/delete-object.html),
[runbook restore](postgresql-backup-restore-runbook.md).
