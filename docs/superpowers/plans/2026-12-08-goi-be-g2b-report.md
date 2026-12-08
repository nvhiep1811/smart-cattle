# Giai đoạn 2 · Báo cáo BE G2b

Ngày 2026-12-08. Hoàn thành reset và nạp seed dev của Task 4b theo phê duyệt ở cuối `goi-giao-tiep.md`.

## Phạm vi và cách chạy

- Đã build `docker-core-service` bằng recipe Compose dev và các override hiện hành cho Core :8090. Build Maven thành công. Lệnh Compose dùng `--env-file /dev/null` và lấy cấu hình từ các container dev đang chạy để so với cấu hình cần áp dụng. Preflight xác nhận cấu hình Core khớp trước khi dựng lại container.
- Sau khi build xong, dừng Core và tạo lại riêng `smartcattle_db` trong container `smartcattle-db` trên cổng 5432. Chạy lại `init.sql` rồi dựng Core bằng `up -d --no-deps --no-build core-service`. Redis, ClamAV, AI và PostgreSQL test :55432 nằm ngoài thao tác reset.
- Chờ readiness `UP` và Flyway báo V256 rồi chạy từng seed bằng `psql -X -v ON_ERROR_STOP=1` qua `docker exec -i smartcattle-db`, theo thứ tự bên dưới.

| Seed | Kết quả lần đầu |
|---|---|
| `seed-dev.sql` | 94 hàng qua lệnh `INSERT`, 2 hàng qua lệnh `UPDATE`. |
| `seed-dev-plans.sql` | Thêm 3 gói công thức. |
| `seed-dev-owner-terms.sql` | Chuyển mặc định sang `OWNER_BASIC`, tắt `DEFAULT`, cập nhật gói gắn với kỳ Free của trại demo. Thêm 1 người dùng, 2 trại, 2 membership và 2 kỳ theo chủ. |

Chạy lại hai seed bổ sung trên chính dev, tất cả lệnh `INSERT` và `UPDATE` báo 0 hàng. File thay đổi là [seed-dev-owner-terms.sql](../../../infrastructure/postgres/seed-dev-owner-terms.sql). GitNexus báo `UNKNOWN` do file SQL chưa có trong chỉ mục. Tìm tên file xác nhận các điểm dùng là lệnh seed dev được ghi trong tài liệu và `OwnerPlanTermIntegrationTest`. Kỳ thanh toán trên hàng mặc định để trống theo điều kiện hiển thị của catalog hiện hành. `formula.freeCows` vẫn là 50.

`git diff --check` đạt. `node .gitnexus/run.cjs detect-changes --scope all --repo . --limit 2000` báo 104 file, 440 symbol, 93 luồng và mức `critical` cho checkout chung. Thay đổi Task 4b trong repo nằm ở seed dev và báo cáo bàn giao.

## Kết quả kiểm tra dev

| Hạng mục | Kết quả |
|---|---|
| Core | `http://localhost:8090`, readiness `UP`, container healthy. |
| Flyway | V256. |
| Catalog | `OWNER_BASIC`, `OWNER_STANDARD`, `OWNER_PROFESSIONAL` đều `ACTIVE`. `OWNER_BASIC` là mặc định duy nhất. `DEFAULT` (Thường) là `DISABLED`. Pro và Ultra Pro không còn trong catalog mới. |
| `demo.owner` | Cơ bản, 50 con, 0 VND, 1 trại, không hết hạn. |
| `demo.standard` | Tiêu chuẩn, 200 con, 3.490.000 VND, 2 trại, còn 353 ngày tại thời điểm kiểm. |
| Số dòng sau seed | 5 người dùng, 3 trại, 8 bò và 2 kỳ theo chủ. Hai kỳ đều có snapshot v3. |
| `GET /api/v1/service-plans` | HTTP 200, đúng 3 gói `OWNER_*`, chỉ `OWNER_BASIC` có `defaultPlan=true`. Đây là route giá công khai của Core và OpenAPI hiện hành. |
| `GET /api/v1/public/service-plans` | HTTP 401. Core hiện đăng ký route `/service-plans`. |

FE có thể thử lại trang Super Admin và đọc bảng giá trên Core dev :8090. Mục #8 phần hợp đồng đơn mua vẫn thuộc Task 8 của chủ dự án.
