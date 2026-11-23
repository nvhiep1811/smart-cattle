# Backend architecture hardening — 22/10/2026

## Phạm vi và quyết định

Giữ Core modular monolith, Vision riêng và PostgreSQL làm nơi lưu outbox/job.
Chưa thêm MQ: các việc cần retry hiện vẫn thuộc Core và cần cùng transaction
với dữ liệu nghiệp vụ. Broker không tự giải quyết lỗi commit/outbox hoặc chống
thực thi trùng. Chỉ đánh giá lại khi có consumer độc lập hoặc số liệu tải thực tế.

1. Notice bảo mật được ghi vào outbox **cùng transaction** với thay đổi auth.
   Nếu không ghi được, thay đổi auth rollback; không còn nuốt lỗi enqueue sau
   commit. SMTP/Resend vẫn ở worker, giao nhận at-least-once. Reset token Redis
   đã consume không phục hồi khi SQL rollback: người dùng yêu cầu link mới;
   không tái sử dụng token cũ.
2. Claim email không quét/update toàn bộ backlog. Maintenance mỗi tick xử lý
   tối đa 100 expired, 100 exhausted và 100 retention, độc lập với bật gửi mail.
   Mail hết hạn không được claim/gửi trong lúc chờ maintenance.
3. Checkout thiếu webhook được worker tra cứu theo **channel đã lưu**, không giả
   phiên Owner. Claim/ghi kết quả qua transaction ngắn, provider I/O ở ngoài;
   lease/token chặn worker cũ ghi kết quả. Backoff có giới hạn; hết lượt chuyển
   journal sang `OPERATOR_NEEDED`, không xóa chứng cứ đã thanh toán hay bỏ nghĩa
   vụ cấp quyền. Webhook và reconcile thủ công vẫn kiểm chứng như trước.
4. Operations dùng phương thức/record persistence cụ thể thay cho Table + map
   tên cột truyền từ service. SQL và mapping ở repository; Agent, Sync và timing
   gọi đúng API mới. Không đổi HTTP payload hoặc bịa entity để đủ thư mục.
5. Guard dùng chung chỉ giữ khóa trại, kiểm quyền mới và receipt. Domain truyền
   chính sách replay; preview bán bò mất response không được tự tạo preview mới.
6. Availability lấy policy theo một trang nhân viên, giữ tenant fence, lịch sử,
   nguồn chưa rõ giờ, round/released slot và giới hạn 10.000 row mỗi nhân viên.
   Giới hạn 50 mục hiển thị không được cắt mất đầu vào kiểm tra trùng.
7. Reminder có ngân sách số trại/thời gian và tiếp tục từ trại cuối ở tick sau;
   một trại lỗi không chặn mọi trại phía sau. Ngân sách được kiểm tra **giữa các
   trại**, không hủy transaction đang chạy. Giữ scheduler pool hiện có 5 luồng.

## Vận hành payment recovery

Migration mới: `V113__bounded_payment_recovery.sql` và
`V114__late_checkout_recovery_index.sql`; V112 không sử dụng.
Thêm journal/audit/index, không thay trạng thái settlement hiện hữu hay xóa dữ liệu.

Worker chỉ chạy khi `PAYOS_ENABLED=true` và `PAYMENT_RECOVERY_ENABLED=true`.
Mặc định: batch 25; 8 lượt tự động; backoff 30 giây tăng đôi, trần 6 giờ;
lease 2 phút; dispatch grace 30 giây; reconcile tick 30 giây;
settlement tick giữ 10 giây. Lease phải dài hơn timeout provider.
Tắt recovery là kill switch cho **cả hai** worker, không đóng nghĩa vụ còn chờ.
Checkout đã được xác nhận hết hạn/hủy khi chưa trả tiền vẫn được kiểm tra muộn
theo cùng backoff/budget; giải phóng checkout không đồng nghĩa kết thúc recovery.
Hết budget thì chuyển operator, vẫn có thể retry khi phát hiện tiền đến muộn.
V114 thay index scan cho đúng phạm vi này, không xóa bản ghi thanh toán.

SUPER_ADMIN dùng [contract recovery](openapi-payment-recovery-v1.yaml):

- `GET /admin/payments/recovery?kind=RECONCILIATION|SETTLEMENT&limit=25`.
- `POST /admin/payments/recovery/{kind}/{orderId}/retry` với
  `{ "expectedVersion": 4, "reason": "Đã xử lý nguyên nhân, cho phép thử lại" }`.

Chỉ retry sau khi điều tra/sửa nguyên nhân. API ghi audit, giữ tổng số lượt và
kiểm lại quyền DB; không tự đánh dấu đã thanh toán/cấp gói. Phiên bản cũ hoặc
request lặp trả 409. Không cần `X-Farm-Id`: đây là thao tác operator cấp nền tảng,
không phải API cho chủ trại đọc thanh toán của trại khác.
Listing giới hạn 30/phút, retry 5/phút, theo cả IP và operator; retry body tối đa 8 KiB.
Journal có thể còn READY sau khi webhook xử lý xong: khi đối soát backlog phải
join trạng thái order/settlement, không đếm mọi journal READY như nghĩa vụ chưa giải quyết.

## Theo dõi và rollout

Metric có chiều cố định, không gắn ID người dùng/trại:

- `smartcattle.payment.recovery` (`kind`, `outcome`).
- `smartcattle.work.reminder.tick`, `.farms`, `.failures`, `.cycle.lag.seconds`.

Reminder mặc định tối đa 500 trại/tick, ngân sách 15 giây. Theo dõi độ trễ vòng
quét so với lead window 30 phút; điều chỉnh ngân sách/cadence theo tải thực tế.
Con trỏ reminder nằm trong process và reset sau restart; thông báo có khóa chống
trùng trong DB. Không coi metric/queue summary là nghiệm thu triển khai nhiều instance.

Rollback ứng dụng: tắt recovery trước, giữ schema/journal/audit mới; bản cũ có
thể tiếp tục đọc trạng thái order/settlement cũ. Không chạy down migration xóa
chứng cứ hoặc obligation. Bản cũ không hiểu journal parking/backoff và có thể
retry dày trở lại: không rollback worker mà bỏ qua điều này.
Không tự bật production, đổi secret, đăng ký backup production hoặc gọi provider thật.

## Kiểm chứng

Kết quả ngày 22/10/2026:

- Clean full Core: 3.384 test cases, 0 failure/error (36 ca opt-in skipped ban đầu).
- Chạy bổ sung OpenAPI graph: 1 pass; bật và chạy lại 12 ca opt-in nội bộ:
  Redis throttle thật (10), Core ↔ FastAPI loopback không nạp model (1),
  standalone validator JAR sau package (1): đều pass.
- Tổng hợp Surefire cuối: **3.361 pass, 24 skipped, 0 failure/error**, 522 suite.
  Các ca chưa bật gồm provider/scanner/gateway thật, workload/benchmark, demo
  seed và fixture backup/restore; không được tính là đã nghiệm thu.
- 66 kiểm tra phụ pass: kiến trúc source (10), CI isolation (19), Compose render
  (5), operations probe (4), AI boundary/readiness/scope (28).
- `package` exit 0: Core executable JAR và attachment-validator JAR. Test artifact
  kiểm tra nội dung hai JAR và chạy parser ảnh/PDF thực tế trong process riêng.
- `git diff --check` sạch. Một reviewer độc lập; ba finding được sửa và có
  regression. Không còn finding đã xác định bị để lại trong phạm vi lượt này.

Test dùng PostgreSQL/Redis test riêng, cấu hình public không nạp `.env`, provider
giả ở ranh giới I/O. Không suy kết quả test này thành nghiệm thu FE/mobile,
inbox/provider thật hoặc đảm bảo không còn mọi lỗ hổng.

Kiểm tra kiến trúc bổ sung bytecode [ArchUnit](https://www.archunit.org/userguide/html/000_Index.html)
(test-only): generic, method body, service phẳng và các ranh giới đã chốt.
Danh sách cạnh phối hợp domain hiện hữu được ghi rõ trong test; không tuyên bố
Core đã là tập Modulith module độc lập/không có chu trình.

Checkpoint trên thuộc lượt 22/10. Lượt module-boundary tiếp theo đã loại bỏ
hai SCC domain và chuyển test sang package theo tính năng; xem
[bàn giao hiện tại](backend-module-boundaries-handoff.md) để lấy kết quả ngày
23/10, ownership và các coupling có chủ đích còn giữ lại.
