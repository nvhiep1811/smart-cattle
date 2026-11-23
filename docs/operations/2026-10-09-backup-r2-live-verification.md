# Kiểm chứng backup bucket riêng và R2 thật — 2026-10-09

## Kết luận

Bucket đã chuyển sang `smartcattle-backups`; tool và example chỉ nhận bucket backup
riêng, từ chối `smartcattle-attachments` trước dump/provider I/O. ACL của INI credential
đã được bảo vệ chỉ cho operator. HEAD bucket và upload/download thực bằng credential
riêng đã thành công; không xuất secret và không dùng app `.env`.

Lượt native fixture đạt backup age, download SHA256, decrypt/restore từ **bản tải lại
R2**, 99 SQL migrations và các bất biến dữ liệu. R2 bỏ qua DELETE `If-Match` trên object
canary; remote pruning vẫn bị chặn. Cleanup fixture đã hoàn tất sau approval operator
riêng, không thay đổi retention hoặc thêm DELETE fallback vào automation. **Chưa activation**.

## Phạm vi và bằng chứng

- Chỉ container test `smartcattle-phase2c-pg`, host port 55432; mỗi lượt tạo hai DB
  mới theo GUID và ownership marker. Không đọc/dump dữ liệu DB dev/prod.
- DPAPI credential và age identity của fixture được tạo riêng, không tạo hoặc thay đổi
  credential DB / identity operator. Operator config vẫn disabled, source chưa provision.
- Namespace offsite của fixture có automation UUID ngẫu nhiên, khác operator UUID;
  chỉ hai leaf `database.dump.age`, `manifest.json` và canary riêng. Không list/sweep bucket.
- PUT trùng key với `If-None-Match: *` và GET sai ETag đều bị từ chối 412.
- Download SHA256/size được kiểm tra; restore không dùng bản dump local thay cho remote.
- DELETE sai ETag đã làm canary biến mất, được xác nhận bằng HEAD. Kết quả này không
  được ghi thành `ConditionalDeleteVerified=true`; hỗ trợ PUT/GET không suy ra DELETE.
  [Cloudflare S3 compatibility](https://developers.cloudflare.com/r2/api/s3/api/) cũng
  không liệt kê conditional operations cho DeleteObject.

Lượt đầu dừng tại canary: `tmp/backup-automation-drills/087a3a114b1e48608fad04ef168eb394.json`.
Sau khi xác nhận remote canary và cả hai DB giả không còn, thư mục tạm đúng ownership
đã được dọn (170.482 bytes). Report gốc giữ nguyên để không ghi đè lịch sử FAILED/PENDING.

Lượt thứ hai: `tmp/backup-automation-drills/a6e7d18d67cc44ab8330230f77ec5537.json`.
`Backup=PASS`, `Offsite=VERIFIED_DOWNLOAD_SHA256 (LIVE R2)`, `Restore=PASS`, dữ liệu/ràng
buộc và application schema PASS. Hai DB giả đã được dọn và kiểm tra lại bằng SELECT;
remote/local recovery PENDING tại thời điểm kết thúc drill, nên `ok=false` và tổng kết
`Status=FAILED` là đúng. Cleanup operator riêng đã được reconciliation ở mục tiếp theo.

## Cleanup operator riêng — đã hoàn tất

Sau approval operator riêng, đã xóa đúng hai object giả trong `smartcattle-backups`:

```text
db-backups/3056ba23c27c443593c5f70b2cd2b94d/16c49a27aef24f5ea212ca4171760ed5/database.dump.age
db-backups/3056ba23c27c443593c5f70b2cd2b94d/16c49a27aef24f5ea212ca4171760ed5/manifest.json
```

Recovery root đã dọn:
`C:\Users\nguye\AppData\Local\Temp\sc-offsite-test-48e40bc5c32a452cb38d3749ac0dccfa`.
Preflight đối chiếu ownership/report/ledger, ETag và **tải lại cả hai object kiểm SHA256**
trước xóa; xác nhận hai DB giả và remote staging đều không còn. Xóa exact keys bằng thao
tác operator được duyệt (không phụ thuộc conditional DELETE đã fail canary), HEAD xác
nhận absent rồi xóa exact leaf files và các directory rỗng đã biết; không recursive sweep.
Đã giải phóng **685.099 bytes** (khoảng 669 KiB) local, gồm ciphertext, identity và DPAPI
credential của fixture; không giữ bản phục hồi payload này. Credential/config operator,
backup thật, Docker/container/volume và report gốc giữ nguyên.

Receipt reconciliation mới:
`tmp/backup-automation-drills/cleanup-16c49a27aef24f5ea212ca4171760ed5.json`, `Status=PASS`,
`ObjectsRemoved=2`, local root absent. Report live gốc vẫn FAILED/PENDING như thời điểm
chạy; receipt mới chốt cleanup, không viết lại lịch sử hoặc coi conditional DELETE đạt.
Automation/lịch/remote retention chưa bật; đây không phải production pruning fallback.

## Kiểm tra

- Red/green bucket riêng và chặn bucket app: 2/2 pass.
- Opt-in live: thiếu approval hoặc scenario không đúng bị chặn trước đọc config: 2/2 pass.
- Canary có conditional support, provider bỏ qua DELETE, DELETE-denied: 3/3 pass;
  nhánh không an toàn không bật attestation và không fallback/prune.
- Full suite tooling backup/native: **66/66 pass, không skip**, bao gồm native
  PostgreSQL/age thật + fake offsite; log `tmp/backup-r2-regression-20261009.log`.
- Kiểm tra ACL thư mục fixture được bổ sung sau full suite: đo quyền trước tạo secret,
  bảo vệ root/control của recovery đang giữ; ACL/source guards **2/2 pass** và native/
  failure follow-up **4/4 pass**, cleanup native PASS. Log
  `tmp/backup-r2-acl-native-followup-20261009.log` và report
  `tmp/backup-automation-drills/0e4773888c88415ba8ad0eb2da3aea7b.json`.
  Đây là các rerun riêng, không biến lượt 66 tests thành full invocation của 67 tests mới.
- Không chạy lại regression Core/AI: thay đổi chỉ ở tooling backup/test và runbook.

## Gate còn lại trước activation

1. Giữ `Retention.Enabled=false` và `ConditionalDeleteVerified=false`; cần quyết định
   retention phù hợp R2 trước khi bật automated remote deletion. Không đổi policy để
   khiến canary thất bại thành PASS.
2. Xác nhận trên dashboard bucket không có Public Development URL/custom domain công
   khai; credential backup chỉ scope bucket này và credential app không truy cập được.
   HEAD/upload thành công không chứng minh các cấu hình quyền này.
3. Provision nguồn DB/backup role least-privilege, DPAPI credential operator, public age
   recipient cùng private identity phục hồi offline, task account và sizing/schedule.
4. Kiểm snapshot/restore dưới credential operator thực và cảnh báo vận hành; chưa
   register task, bật automation, lifecycle, bucket lock hoặc thay policy provider.

Không commit/push trong lượt kiểm chứng này. Tham chiếu
[runbook automation](postgresql-backup-automation.md).
