# PostgreSQL — backup mã hóa và restore vào database mới

Tooling operator Windows/PowerShell 7+, không phải API FE. Đối chiếu
[bằng chứng fixture](postgresql-restore-verification.md) trước khi dùng. Không tự đăng ký
schedule, upload offsite, prune backup, đổi password hay restore đè database đang có.
Automation opt-in mới được mô tả trong
[backup automation](postgresql-backup-automation.md); chưa có lịch/credential/R2 deployment
được kích hoạt bởi thay đổi code này. Hai tool backup/restore thủ công vẫn giữ nguyên.

## Điều kiện

- Docker CLI và engine; pg_dump/pg_restore trong container cùng major với server.
- `age`, `age-keygen` chính thức; phiên kiểm tra dùng bản người dùng cài v1.3.2.
  Tool tìm PATH hoặc WinGet Links chuẩn; không cài/download tự động.
- Dùng recipient public `age1...` của operator. Cất private identity riêng, giới hạn quyền,
  có bản phục hồi khóa ngoài host; không tái sử dụng JWT/email key. Drill dùng identity tạm.
- Output/staging là absolute path, không junction/symlink. Windows ACL được giới hạn
  tài khoản operator. Plaintext tồn tại ngắn hạn trên disk; xóa không phải secure erase SSD.
  Đảm bảo disk còn đủ cho dump + bản mã hóa/giải mã trước chạy.
- Credential dùng SecureString prompt, không `-Password '...'`, URI chứa mật khẩu,
  command history hoặc log Docker inspect. Local pgpass được bảo vệ rồi copy binary-safe,
  chmod600 trong container staging riêng; scripts xóa đúng file sở hữu sau khi job dừng.
- Không nhận dump từ user/nguồn không tin cậy. Restore có thể thực thi SQL/code.
  Hash + age decrypt kiểm integrity/khóa, **không xác thực nguồn tạo archive**.
  Manifest và ciphertext phải được bảo quản cùng nhau ở vùng access-controlled.

## Lệnh operator

Chạy từ root repo, thay các placeholder bằng **định danh đã xác minh**. DryRun không
tạo artifact/DB, không prompt password; không chứng minh authentication hoặc decrypt đã đạt.

```powershell
# Private identity tạo/cất riêng, không commit. Recipient là public key.
$recipient = & age-keygen -y 'D:\OperatorSecrets\backup-identity.txt'

& .\tools\database\backup-postgres.ps1 `
  -Container '<verified-container>' -Database '<source_db>' -User '<backup_role>' `
  -OutputDirectory 'D:\ProtectedBackups\smartcattle' -Recipient $recipient -DryRun

$backup = & .\tools\database\backup-postgres.ps1 `
  -Container '<verified-container>' -Database '<source_db>' -User '<backup_role>' `
  -OutputDirectory 'D:\ProtectedBackups\smartcattle' -Recipient $recipient

# Chỉ database đích mới. Không dùng tên database hiện hành.
& .\tools\database\restore-postgres.ps1 `
  -Container '<verified-container>' -TargetDatabase '<new_restore_db>' -User '<restore_role>' `
  -ManifestPath $backup.ManifestPath -IdentityPath 'D:\OperatorSecrets\backup-identity.txt' `
  -StagingDirectory 'D:\ProtectedBackups\restore-staging' -DryRun

$restore = & .\tools\database\restore-postgres.ps1 `
  -Container '<verified-container>' -TargetDatabase '<new_restore_db>' -User '<restore_role>' `
  -ManifestPath $backup.ManifestPath -IdentityPath 'D:\OperatorSecrets\backup-identity.txt' `
  -StagingDirectory 'D:\ProtectedBackups\restore-staging'
```

Mỗi run tạo subdirectory UUID riêng. Backup trả RunId/ArchivePath/ManifestPath/BackupStatus
và CleanupStatus/RemainingTargets; restore trả RestoreStatus và trạng thái cleanup.
Hai entrypoint trả lỗi/nonzero khi cleanup PENDING, dù dump/restore đã hoàn thành;
không chạy lại mù quáng hoặc coi exit0 là đủ nếu wrapper đã nuốt lỗi PowerShell.
Khi PENDING, JSON trạng thái không chứa secret được in trực tiếp và giữ tại
`<runDirectory>/operation-result.json`, tránh mất thông tin archive/target khi pipeline throw.
không overwrite bundle đang có. Manifest v1 ghi UTC, source/image/Git+dirty, major,
custom-format, số byte và SHA256 ciphertext, không chứa row/credential/private key.
Nếu lệnh fail, không coi bundle dở dang là usable. Giữ last-known-good.

Restore kiểm strict manifest/hash, major, decrypt, major thực trong TOC và đọc/decode
toàn bộ payload ở script mode (`--file=/dev/null`, không kết nối DB) **trước CREATE DATABASE**;
target đã có hoặc xuất hiện trong race bị từ chối, không attach. Dùng
`--exit-on-error --single-transaction --no-owner --no-privileges`, không `--clean/--create`.
Ordinary restore không tự drop database mới khi fail. `restore-attempt.json` ghi run,
container ID và tên đích trước CREATE. Mất acknowledgement trả `creationState=UNKNOWN`:
DB có thể đã được tạo; không tự nhận ownership, attach, drop hoặc kết luận DB chưa tồn tại.
Sau preflight, toàn bộ exec/cp/control/cleanup pin immutable container ID, không theo tên
container có thể được tái sử dụng. Endpoint biến mất sẽ fail, không chuyển sang container mới.
Cleanup PENDING là gate, không PASS; chỉ cancel job có đúng run application_name/user/DB,
không kill Docker/WSL hay terminate connection khác. Không có backend trong pg_stat_activity
không chứng minh remote process đã dừng. Khi Docker CLI/job acknowledgement lỗi, giữ staging
remote PENDING, không tự retry trong cùng context. Operator xác minh completion trên đúng
container/run trước xử lý các đường dẫn được báo; không xóa cả `/tmp` hay staging của run khác.

## Drill an toàn

```powershell
& .\tools\database\verify-postgres-restore.ps1 -DryRun
& .\tools\database\verify-postgres-restore.ps1 `
  -Container smartcattle-phase2c-pg `
  -OutputDirectory 'D:\KLTN\smart-cattle\backups\restore-drills'
```

Chỉ container test trên host55432, chỉ `sc_restore_src_<runId>`/`sc_restore_dst_<runId>`
mới tạo. Fixture migrate toàn bộ version hiện hành, seed dữ liệu giả; không đọc/copy
business rows DB dev/test chung. Java JDBC-only, không Spring/jobs/Redis/SMTP/R2/Gemini/PayOS.
Report ghi encryption/negative boundaries/restore/schema-data-constraint verification và cleanup.
Cleanup đối chiếu containerId, ledger, marker cấp database và connections; không DROP FORCE.
Identity/pgpass/plaintext được gỡ, report và encrypted fixture bundle ignored được giữ.

## Quyền và vận hành production — còn phải provision riêng

Backup role phải có CONNECT/USAGE/SELECT đúng dữ liệu; restore role cần quyền tạo DB mới
và object theo runbook đã duyệt. Logical dump không mang cluster roles/tablespaces;
không dùng pg_dumpall chứa mật khẩu. Vì restore bỏ owner/ACL, operator phải cấp ownership/
least-privilege grants từ cấu hình tin cậy; không dùng superuser làm datasource application.

Đề xuất: daily02:00 Asia/Ho_Chi_Minh; RPO24h/RTO4h; giữ14 daily/4 weekly thành công
và pre-migration; encrypted/private offsite khác host/volume; drill hàng tháng và trước
migration lớn. Đây là **mục tiêu**, chưa phải SLA. Đã có code entrypoint Windows PS7,
uploader/remote retention/freshness và installer schedule opt-in, nhưng chưa provision
credential/recipient/activation. Bucket backup riêng được chọn là `smartcattle-backups`,
namespace riêng `db-backups/<automationId>/<runId>/`: chỉ ciphertext age và manifest.
Không dùng app `.env`, không upload backup đã có hoặc gọi R2 nếu chưa được xác nhận riêng.
Cảnh báo backup failure, last verified offsite snapshot quá24h, thiếu disk/khóa và drill failure.
Không prune last-known-good chỉ vì có archive mới; incomplete/changed/foreign bundles
được giữ và cleanup trả lỗi. Local encrypted retention đã có opt-in riêng, mặc định tắt;
chỉ prune exact ciphertext payload có owned VERIFIED ledger và complete offsite vừa download/
hash verify. Giữ ledger/manifest/file lạ; không xóa backup cũ không có ledger hoặc run uncertain.

Lượt [R2 live fixture ngày 2026-10-09](2026-10-09-backup-r2-live-verification.md) đã đạt
upload/download SHA256 và restore 99 migrations từ dữ liệu giả. DELETE sai ETag lại xóa
canary, nên remote retention vẫn phải tắt; chưa nghiệm thu activation hoặc cleanup offsite.

## Sau restore thật, trước mở ingress/outbound

1. Cô lập DB/application; giữ **tất cả** jobs/provider outbound tắt, không chỉ email delivery.
   Kiểm migration, model/image/config và least-privilege grants.
2. Snapshot auth có thể cũ hơn logout/revoke: theo quy trình được duyệt, thu hồi refresh,
   tăng token epoch/version và rotate JWT key khi cần trước mở traffic. Drill không đổi auth policy.
3. Redis không chỉ cache: reset token, quota reservation và idempotency state cần đối soát.
   Không flush Redis chung hoặc restore token cũ tùy tiện.
4. Bảo quản các thế hệ email outbox key; kiểm invitation/verification hết hạn, ciphertext,
   leases và email đã gửi sau snapshot trước bật delivery.
5. Đối soát PayOS event/settlement/receipt với provider hiện tại trước replay; đối soát
   R2 objects/attachment/diagnosis cleanup để tránh gửi trùng hoặc xóa object hợp lệ.
6. Có recovery riêng cho R2/model/secrets/roles/config; application smoke cô lập và
   FE/mobile/provider acceptance riêng trước bật từng nhóm jobs/traffic.

Daily logical dump không phải PITR/WAL recovery hay backup cả volume/Redis/R2.
DB fixture PASS không chứng minh disaster recovery toàn SmartCattle hoặc tải production.

Tham chiếu: [pg_dump16](https://www.postgresql.org/docs/16/app-pgdump.html),
[pg_restore16](https://www.postgresql.org/docs/16/app-pgrestore.html),
[age chính thức](https://github.com/FiloSottile/age).
