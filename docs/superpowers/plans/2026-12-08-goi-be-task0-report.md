# Giai đoạn 2 · Báo cáo BE Task 0

Ngày 2026-12-08. Mốc bàn giao OpenAPI cho Claude review và sinh type phía web.

## Phạm vi và file đổi

| File | Thay đổi |
|---|---|
| [openapi-core-v1.yaml](../../api/openapi-core-v1.yaml) | Thêm bốn endpoint, schema request/response và lỗi 400 theo trường. Hai endpoint chủ trại dùng `X-Farm-Id` để xác thực trại đang chọn và trả dữ liệu theo tài khoản chủ trại. |
| [openapi-service-plan-admin-v1.yaml](../../api/openapi-service-plan-admin-v1.yaml) | Đổi tham chiếu item của `GET /admin/service-plans` để trả thêm `formula` có thể null và `formulaRevision`. PUT công thức dùng cùng schema trả về. |
| [goi-giao-tiep.md](goi-giao-tiep.md) | Cập nhật bảng Tiến độ và chốt mục #1 với kết quả kiểm tra và bước bàn giao. |

| Phương thức | Endpoint | Dữ liệu trả về |
|---|---|---|
| PUT | `/admin/service-plans/{id}/formula` | Gói đã cập nhật và revision mới. Revision cũ trả 409. |
| POST | `/admin/service-plans/formula/preview` | `PlanQuote` tính từ công thức gửi lên. |
| POST | `/subscription/quote` | Báo giá của chủ trại, loại giao dịch, số tiền phải trả và thời điểm áp dụng. |
| GET | `/account/overview` | Thông tin tài khoản, gói và mức sử dụng toàn tài khoản theo từng chỉ số và từng trại. |

## GitNexus

- Đã chạy `node .gitnexus/run.cjs analyze --index-only` cho checkout `/Users/macos/ROOT/IUH/KLTN/smart-cattle`. Lần đầu bị sandbox chặn ghi khóa registry trong `~/.gitnexus`. Lần chạy có quyền ghi registry hoàn tất và cập nhật index từ `eb56455` lên `8ca59c9`, cùng commit với checkout.
- `node .gitnexus/run.cjs impact docs/api/openapi-core-v1.yaml --direction upstream --repo .` → `HIGH` cấp file, 17 tham chiếu trực tiếp, 47 phụ thuộc tổng cộng. Cả 17 tham chiếu trực tiếp là tài liệu trong `docs/api`, gồm `README.md`, `frontend-integration-acceptance.md` và `subscription-entitlements-handoff.md`. Tiếp tục theo phạm vi bổ sung đã được duyệt ở mục #1.
- `node .gitnexus/run.cjs impact docs/api/openapi-service-plan-admin-v1.yaml --direction upstream --repo .` → `LOW` cấp file, 1 tham chiếu trực tiếp từ `docs/api/README.md`, 10 phụ thuộc tổng cộng. Hai truy vấn ở cấp file trả danh sách luồng rỗng vì loại node này nằm ngoài trục luồng của impact.
- `node .gitnexus/run.cjs detect-changes --scope all --repo . --limit 2000` → exit 0, `critical` cho checkout chung với 72 file, 320 symbol và 55 luồng. Danh sách symbol đến từ các thay đổi code có sẵn trong checkout. Diff riêng của Task 0 chứa hai file OpenAPI và tài liệu bàn giao.

## Kiểm tra đã chạy

- Kiểm tra hợp đồng bằng Python/PyYAML trong thư mục tạm. Trước khi sửa, exit 1 vì thiếu cả bốn route. Sau khi sửa, exit 0 với đủ route, trường request/response, enum, kiểu nullable, header trại và schema danh sách gói.
- Đối chiếu với bản sao hai file YAML trước Task 0. OpenAPI tổng hợp thêm 267 dòng, 0 dòng sửa hoặc xoá. OpenAPI admin có đúng một dòng thay thế tại tham chiếu item của `GET /admin/service-plans`. `git diff --check` đạt.
- Chạy `openapi-typescript` 7.13.0 cho cả hai file, xuất vào thư mục tạm rồi chạy `tsc --noEmit --strict --skipLibCheck`. Cả hai lệnh đạt. Claude phụ trách sinh type vào checkout sau review.
- Maven offline chạy trong container `maven:3-eclipse-temurin-25` với `APP_AI_ENABLED=false`. Lần đầu dừng trước khi chạy test vì bộ nhớ đệm chỉ đọc không cho Maven tạo khóa. Lần sau dùng bản sao cache trong container và đạt **12 test, 0 lỗi, 0 bỏ qua**. Các test này đọc hợp đồng và không khởi động Spring hay PostgreSQL.

```sh
mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  -Dtest=OpenApiReferenceIntegrityTest,SubscriptionUpgradeOpenApiContractTest,PaymentHistoryOpenApiContractTest,PaymentEventResolutionOpenApiContractTest,ClinicalLifecycleOpenApiContractTest
```

| Test | Đạt |
|---|---:|
| `OpenApiReferenceIntegrityTest` | 1 |
| `SubscriptionUpgradeOpenApiContractTest` | 4 |
| `PaymentHistoryOpenApiContractTest` | 2 |
| `PaymentEventResolutionOpenApiContractTest` | 2 |
| `ClinicalLifecycleOpenApiContractTest` | 3 |

## Ghi chú cho review

- `profile.phone` nhận null vì đăng ký tài khoản cho phép bỏ trống số điện thoại. `resets` là trường tuỳ chọn với giá trị `MONTHLY` cho hai chỉ số AI, theo JSON mẫu ở mục 3.
- Ví dụ `payableVnd` ở mục 2 ghi 722.000 VND, còn phép tính minh hoạ ở mục 4 ghi 725.000 VND. OpenAPI mô tả quy tắc tính chênh lệch theo ngày và không đưa số tiền ví dụ vào schema. Task 7 sẽ đối chiếu `UpgradeProration` trước khi kiểm thử số tiền. [Hợp đồng JSON](goi-hop-dong-api.md)
- Task 0 kết thúc ở mốc hợp đồng. Claude review và chạy `npm run gen:api` trước khi BE tiếp tục Task 1.
