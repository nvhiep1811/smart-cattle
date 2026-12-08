# Giai đoạn 2 · Báo cáo BE G2c

Ngày 2026-12-08. Phạm vi A–D sau khi dev đã nạp dữ liệu V256 ở G2b.

## Thay đổi

- **A · #5.** Gói đã lưu công thức có thể chuyển ACTIVE qua API admin hiện hành mà không cần policy v2. BE tính giá catalog tại số con hợp lệ nhỏ nhất, đặt kỳ 12 tháng và giữ kiểm revision của catalog cùng audit phát hành. Nhánh phát hành gói legacy vẫn kiểm giá, kỳ và policy v2. Đề xuất cho phép bỏ `price` và `billingPeriodMonths` khi tạo nháp đã gửi FE ở mục #9. Phiên bản hiện tại tiếp tục nhận request tạo nháp được FE dùng, gồm giá và kỳ.
- **B · Task 7.** `POST /api/v1/subscription/quote` kiểm người gọi là chủ của trại trong `X-Farm-Id`, báo giá theo công thức của gói ACTIVE và đối chiếu hạn mức với mức dùng chung của chủ. API trả `NEW`, `UPGRADE`, `DOWNGRADE` hoặc `RENEW`. Mua mới tính kỳ 12 tháng từ lúc báo giá. Nâng gói giữ hạn cũ. Xuống gói hoặc gia hạn hiển thị ngày áp dụng tại mốc kết thúc hiện tại. Đây là thao tác đọc, không tạo đơn hay kỳ.
- **C · Task 9.** `GET /api/v1/account/overview` trả hồ sơ và chỉ các trại của chủ đã xác minh. Tổng bò và nhân viên lấy từ bộ đếm G1. Mức dùng AI cho Trợ lý và Quét da đọc riêng theo tháng UTC. Mỗi trại có số dùng riêng. Kỳ đang hiệu lực hoặc vừa hết hạn hiển thị dữ liệu từ snapshot. Nếu chưa có kỳ, BE đọc cấu hình Free từ gói mặc định và hiển thị mà không ghi kỳ mới.
- **D · #6.** BE xác nhận chọn `defaultPlan` ACTIVE, dùng số con từ `formula.freeCows` và lưu kỳ v3 không hạn khi luồng cấp Free được triển khai. Dev đã đặt Cơ bản làm mặc định. Tự cấp kỳ khi đăng ký cùng luồng Task 8 theo chốt #6.

## Impact

| Điểm kiểm | GitNexus | Caller |
|---|---|---|
| `ServicePlanAdminRepository.changeStatus` | LOW | `ServicePlanAdminService.changeStatus` trực tiếp và `ServicePlanAdminController.changeStatus` ở tầng kế tiếp. |
| `ServicePlanAdminRepository` | LOW | Các lớp admin catalog, cùng `PlanPolicyService`. |
| `PlanFormulaAdminIntegrationTest` | UNKNOWN | Tìm text chỉ thấy khai báo test. JUnit chạy qua Maven. |
| Hai controller mới | UNKNOWN | Ký hiệu mới chưa có trong chỉ mục. Tìm text thấy hai mapping và các test HTTP tương ứng. |

Task 7 và Task 9 thêm controller, service và repository đọc mới, gọi lại các điểm xác thực và truy vấn hạn mức hiện có. Không đổi chữ ký các hàm đang dùng.

## Quy tắc làm tròn báo giá nâng gói

`UpgradeProration.unusedValue` chia theo thời lượng chính xác tới nano giây và làm tròn nửa lên một lần tới **đồng**. Với chênh 750.000 VND và đúng 353/365 ngày, API trả **725.342 VND**. Hợp đồng đang có ví dụ 725.000 VND vì lấy tròn nghìn sau phép tính. FE đã được hỏi ở mục #9 để hiển thị số `payableVnd` từ API. Hợp đồng JSON giữ nguyên trong lượt này.

## File đổi

- `PlanPurchaseQuoteController.java`, `PlanPurchaseQuoteService.java` và `OwnerPlanCatalog.java`.
- `OwnerAccountOverviewController.java`, `OwnerAccountOverviewService.java` và `OwnerAccountOverviewRepository.java`.
- `ServicePlanAdminRepository.java`.
- `PlanPurchaseQuoteIntegrationTest.java`, `OwnerAccountOverviewIntegrationTest.java` và `PlanFormulaAdminIntegrationTest.java`.
- [goi-giao-tiep.md](goi-giao-tiep.md).

## Kiểm tra

- Trước triển khai, cả 9 ca HTTP của Task 7 và 9 nhận 404 vì route chưa tồn tại.
- Trước chỉnh phát hành, `publishesFormulaDraftWithoutALegacyPolicy` tạo nháp và lưu công thức thành công. Bước chuyển ACTIVE đỏ với 409 do vẫn đòi policy schema 2.
- Nhóm hồi quy 9 lớp có 75/76 ca đạt ở lượt đầu. Ca đỏ là assertion catalog đọc `1.240.000,00` dưới kiểu số thập phân. Lượt chạy lại cả lớp admin đạt 6/6 ca với cùng kỳ vọng giá. Kiểm thử trên PostgreSQL test :55432, Redis test 6380, `APP_AI_ENABLED=false`.
- Bản cuối đạt 26/26 ca trên các lớp báo giá, tổng quan tài khoản, công thức admin và kiến trúc. Tổng hợp theo kết quả mới nhất của từng lớp đạt 76/76 ca trên 9 lớp.

```sh
mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  -Dspring.flyway.default-schema=g2c_regression_verify \
  -Dspring.jpa.properties.hibernate.default_schema=g2c_regression_verify \
  -Dspring.datasource.hikari.schema=g2c_regression_verify \
  '-Dtest=PlanPurchaseQuoteIntegrationTest,OwnerAccountOverviewIntegrationTest,UpgradeProrationTest,BackendArchitectureTest,PlanFormulaAdminIntegrationTest,ServicePlanAdminIntegrationTest,ServicePlanCatalogIntegrationTest,PlanPolicyAdminIntegrationTest,ServicePlanLifecycleIntegrationTest'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  '-Dtest=PlanPurchaseQuoteIntegrationTest,OwnerAccountOverviewIntegrationTest,PlanFormulaAdminIntegrationTest,BackendArchitectureTest'
```

`git diff --check` đạt. `node .gitnexus/run.cjs detect-changes --scope all --repo . --limit 2000` báo 104 file, 443 symbol, 93 luồng và risk `critical` tổng hợp cho checkout chung. Các điểm sửa của lượt này được ghi theo impact riêng ở trên.

## Dev cho FE

Đã rebuild và dựng lại riêng Core :8090 bằng cấu hình Compose hiện có. Readiness trả `UP` và DB V256 của Task 4b tiếp tục được dùng. Smoke qua HTTP xác nhận `demo.owner` thấy Cơ bản 50 con, một trại và không có ngày hết hạn. `demo.standard` thấy Tiêu chuẩn 200 con, hai trại. Báo giá từ 200 lên 250 con trả `UPGRADE`, giá năm 4.240.000 VND và `payableVnd=725314` tại thời điểm gọi, tính theo thời lượng thực còn lại. Cả hai endpoint trả 200. Các phiên demo dùng để kiểm đã đăng xuất.

## Bàn giao còn lại

- #5 chờ FE chốt request tạo nháp không có giá và kỳ.
- Cần chủ dự án sửa hợp đồng schema đơn đã bàn giao ở #8 và luồng quyết toán tạo kỳ theo chủ thuộc Task 8.
