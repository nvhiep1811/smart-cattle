# Chuyển chính sách Free theo tài khoản

> Từ V262, xác nhận tài khoản cấp Free trực tiếp và migration bỏ bảng cutover cũ. Hợp đồng hiện hành và cách kiểm sau migration nằm trong [bàn giao #19](../superpowers/plans/goi-giao-tiep.md).

## Kiểm trước khi nâng cấp lên V262

V261.1 dừng trước khi V262 xóa bảng nếu phát hiện kỳ trả phí theo trại còn hiệu lực hoặc đơn theo mô hình cũ chưa chốt. Dấu hiệu trong log là `LEGACY_PAID_COVERAGE_REQUIRES_REVIEW` hoặc `LEGACY_CHECKOUT_REQUIRES_REVIEW`. Không sửa lịch sử Flyway, xóa bản ghi hoặc ép hết hạn để vượt chốt. Đối soát thanh toán và chốt cách giữ quyền lợi đã trả trước khi chạy lại.

Đây là chốt dừng, không phải bước quy đổi hoặc xác nhận dữ liệu đã an toàn. Kiểm kê khi đã dừng các writer cũ để dữ liệu không đổi giữa kiểm tra và cutover. Với DB đã qua V262, chốt mới không thể kiểm lại bảng cũ: đối chiếu snapshot trước cutover và quyền tài khoản hiện tại. Backup phải được [kiểm phục hồi vào DB riêng](postgresql-backup-restore-runbook.md); rollback image không khôi phục PostgreSQL.

## Quy trình lịch sử đến V261

Các lệnh dưới đây chỉ dùng để nghiên cứu hoặc thử lại trên schema lịch sử.

Trạng thái: tooling/fixture đang được kiểm chứng trên database test. Chưa phải phê duyệt chạy dev/production hoặc bật luồng onboarding mới.

## Nguyên tắc

- Migration V151 chỉ mở rộng schema; không tự chụp trại cũ hoặc thu hồi quyền.
- Một Owner có một allocation mới, giữ nguyên khi upgrade/đóng trại. Farm cũ được giữ quyền bằng inventory riêng; Owner có inventory cũ không nhận thêm allocation mới.
- Inventory Free khác inventory paid entitlement đã có; không sửa paid snapshots hoặc usage.
- Không xác minh quyền sở hữu trại ngoài đời hoặc kết luận một account là một cá nhân duy nhất. Hai việc này ngoài phạm vi đợt hiện tại.

## Preflight bắt buộc trước cutover thật

1. Hoàn thành cả onboarding, pending checkout, lifecycle admission và compatibility; không chạy cutover chỉ vì V151 đã migrate được.
2. Có backup/restore đã nghiệm thu và kiểm kê trại/Owner. Trại không có Owner phải được đối soát trước, không tự suy Owner theo người tạo bản ghi.
3. Mọi creation entrypoint phải giữ shared lock trên `onboarding_policy_cutovers` đến hết transaction; apply lấy exclusive lock cùng hàng. Không có writer cũ chưa hiểu giao thức này được chạy song song.
4. Tài khoản operator riêng; file cấu hình local có ACL bảo vệ, không commit. Tool không tìm/đọc `.env` và không tự tải `psql`.

## File cấu hình operator

JSON chứa đúng các key: `host`, `port`, `database`, `username`, `schema`, `passwordEnv`, `psqlPath`, `sslMode`. `passwordEnv` là **tên** biến môi trường của phiên operator, không phải password. `psqlPath` là executable đã cài, không phải shell command. Non-test bắt buộc `sslMode=verify-full` và gate `--allow-non-test`; cấu hình root CA theo môi trường vận hành được kiểm chứng riêng.

Mặc định chỉ cho localhost/127.0.0.1/::1, port 55432 hoặc 15432, DB `smartcattle_test`, schema fixture không phải public. Không truyền password qua command line. Không chép credential dev vào biến test.

## Lập và duyệt manifest

```powershell
python tools/database/account_farm_cutover.py plan --config <operator-json>
```

Lệnh chỉ đọc một snapshot nhất quán và xuất JSON: phiên bản, thời điểm UTC, farm/Owner IDs, số lượng và SHA256. Lưu manifest tại đường dẫn local được bảo vệ; không đưa vào báo cáo công khai hoặc commit inventory khách hàng. Review tổng số, đúng các farm cũ và Owner tương ứng trước khi apply.

```powershell
python tools/database/account_farm_cutover.py apply --config <operator-json> --manifest <reviewed-json> --confirm-sha256 <reviewed-sha256>
```

Apply giữ exclusive policy lock, kiểm tra inventory hiện tại bằng manifest rồi ghi proof + ACTIVE trong cùng transaction. Nếu phát sinh trại mới sau plan, apply từ chối và rollback; lập lại manifest, không tự gộp thêm trại. Cùng manifest đã ACTIVE replay là no-op, không mở rộng danh sách. Manifest khác, trại thiếu Owner, proof capture dở, timeout hoặc lỗi driver đều không được tính là thành công.

Một policy barrier trong transaction + kiểm tra drift thay cho việc duy trì trạng thái "đang capture" qua nhiều phiên operator: plan không mutate database, apply không có cửa sổ cấp Free mới lọt snapshot. Thiết kế này chỉ an toàn khi preflight creation writers đã đạt.

## Sau cutover và rollback

- So sánh phase/count/hash thực tế và manifest; kiểm tra canary account mới, legacy farm, pending paid farm và replay ở môi trường đã được phép.
- Không có lệnh xóa allocation/inventory, reset suất hoặc quay ACTIVE về LEGACY. Tombstone được DB bảo vệ khỏi update/delete thông thường.
- Nếu cần dừng: tắt entrypoint mới theo release runbook, giữ binary hiểu trạng thái mới. Không rollback về app mặc định cấp Free cho mọi farm, không xóa bảng để chạy app cũ.
- Chưa chạy bất kỳ lệnh live trong tài liệu này nếu operator/chủ hệ thống chưa duyệt môi trường và thời điểm thực hiện.

## Kiểm thử

- `python -m unittest discover -s tools/database/tests -p test_account_farm_cutover.py -v`: canonical manifest, SHA/count/tampering, timestamp, UUID/duplicate và giới hạn số lượng.
- Core `FreeCutoverToolIntegrationTest`: chạy SQL do Python tạo trên schema PostgreSQL test thật; kiểm replay, từ chối manifest mở rộng và bất biến proof/cutover.
- Core `FreeEligibilityIntegrationTest`, `FreeAllocationConcurrencyIntegrationTest`, `FreeLegacyCutoverIntegrationTest`: một suất, rollback, legacy, pending và default resolver không tự cấp quyền khi thiếu proof.
