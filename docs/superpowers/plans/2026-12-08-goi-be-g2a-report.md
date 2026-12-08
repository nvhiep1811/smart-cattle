# Giai đoạn 2 · Báo cáo BE G2a

Ngày 2026-12-08. Đợt 1 gồm Task 1, Task 2 và dữ liệu mẫu cho trang Super Admin.

## Đã làm

- `PlanFormula.quote` tính giá năm, nhân viên theo bước 50 con và hai hạn mức AI riêng. Số bò từ 1 đến mức miễn phí hợp lệ, phần vượt mức miễn phí phải khớp bước mua. Ảnh và câu dùng làm tròn nửa lên. Hai hạn mức AI trả null khi tính năng tương ứng tắt.
- `PUT /admin/service-plans/{id}/formula` lưu JSONB, tăng `formulaRevision`, ghi audit `UPDATE_FORMULA` và kiểm revision dưới khoá hàng catalog. `POST /admin/service-plans/formula/preview` tính giá và hạn mức. `GET /admin/service-plans` trả thêm `formula` và `formulaRevision`, với các projection cũ dùng chung cho những trường catalog hiện có.
- Lỗi Bean Validation trả map trong `data` theo tên trường, ví dụ `formula.perCowVnd`, `formula.stepCows` và `formula.scanPerCow`. Thông báo bằng tiếng Anh với cả request dùng `Accept-Language: fr`. PUT trả 409 với revision cũ và 403 cho chủ trại.
- Codec đọc và ghi policy v3 với `farms`, `FCR_REPORT` và `LOT_PROFIT`. Hai constructor `PolicyLimits` 2 và 4 tham số gọi canonical mới với `farms=null`. JSON v1/v2 giữ nguyên thứ tự, nội dung và tập khoá. API policy catalog theo trại tiếp tục nhận v1/v2 để khớp ràng buộc PostgreSQL hiện tại.

## GitNexus và phạm vi duyệt

Phân tích upstream trên checkout `smart-cattle` tại `8ca59c9a`.

| Mục | Risk | Caller và luồng đã kiểm |
|---|---|---|
| `EntitlementDtos` | CRITICAL | 40 trực tiếp, 104 tổng. Gồm resolver, feature guard, AI quota, catalog, order và settlement repository. |
| `EntitlementPolicyCodec` | HIGH | 15 trực tiếp, 55 tổng. Gồm catalog, AI usage, quote, order và settlement. Graph cấp lớp nêu luồng `choose` của giải quyết nâng gói. |
| `decode`, `encode`, `validate` | CRITICAL | Lần lượt 14, 8, 5 caller trực tiếp. Các luồng gồm `apply`, `accept`, `prepareCheckout`, `choose` và `measuredPreview`. |
| `decodeUpdate` | LOW | Một caller trực tiếp là `PlanPolicyController.update`. |
| `ServicePlanAdminRepository`, `findAll`, `mapAdminPlan` | LOW | Repository có hai caller trực tiếp là `PlanPolicyService` và `ServicePlanAdminService`. `list` gọi `findAll`, `findAll` gọi mapper. |
| `ServicePlanAdminService` và `list` | LOW | Một caller trực tiếp là controller admin. |
| `ServicePlanAdminController` và `list` | UNKNOWN | Đã xác nhận route GET qua Spring và các caller HTTP hiện có bằng tìm theo `/admin/service-plans`. |
| Assertion `AiMonthlyPolicyIntegrationTest.v75UpgradePreservesSnapshotsAndChecksums` | UNKNOWN | Test được JUnit gọi. Tìm lại theo tên lớp và phương thức xác nhận chỉ có khai báo và tham chiếu tài liệu. |

Chủ dự án duyệt rủi ro HIGH/CRITICAL để hỗ trợ v3, với điều kiện chạy hồi quy v1/v2 trước, giữ constructor cũ và giữ byte JSON cũ. Chủ dự án duyệt riêng việc thêm component thứ năm vào canonical. Tìm theo `new ...PolicyLimits(` xác nhận production chỉ gọi trực tiếp ở `EntitlementPolicyCodec.decode`. Caller trực tiếp trong test hiện có gồm `EntitlementPolicyCodecTest`, `SubscriptionFeatureGuardTest`, `SubscriptionRenewalWindowTest`, `UpgradePolicyComparisonTest`, `AiQuotaResolverTest`, `EntitlementTimelineIntegrationTest` và `SubscriptionOrderTimingTest`. Tất cả lời gọi cũ tiếp tục dùng overload 2 hoặc 4 tham số.

`node .gitnexus/run.cjs detect-changes --scope all --repo . --limit 2000` chạy xong với 83 file, 374 symbol và 65 luồng trong toàn checkout. Mức tổng hợp là `critical`, bao gồm các thay đổi có sẵn từ đợt khác và các đường gọi qua codec đã được duyệt. `git diff --check` đạt.

## File đổi

| Nhóm | File |
|---|---|
| Công thức | `PlanFormula.java`, `PlanQuote.java`, `PlanFormulaTest.java` |
| Admin | `ServicePlanAdminController.java`, `ServicePlanAdminService.java`, `ServicePlanAdminRepository.java`, `AdminServicePlanWithFormulaDto.java`, `PlanFormulaRequests.java`, `PlanFormulaAdminIntegrationTest.java` |
| Policy | `EntitlementDtos.java`, `EntitlementPolicyCodec.java`, `OwnerPlanPolicyCodecTest.java`, `LegacyPlanPolicyCodecIntegrationTest.java` |
| Migration và seed | `V255__plan_formula.sql`, [seed-dev-plans.sql](../../../infrastructure/postgres/seed-dev-plans.sql) |
| Hồi quy migration | `AiMonthlyPolicyIntegrationTest.java` |
| Bàn giao | [goi-giao-tiep.md](goi-giao-tiep.md) |

Trong `v75UpgradePreservesSnapshotsAndChecksums`, catalog mong đợi sau nâng cấp có thêm đúng hai mặc định từ V255 là `formula=null` và `formula_revision=0`. Test vẫn so toàn bộ map của từng hàng catalog, toàn bộ so sánh snapshot đơn/kỳ và checksum cũ. Thay đổi này đã được chủ dự án duyệt sau khi tái lập lỗi riêng.

## Kiểm tra đã chạy

Chạy Maven Java 25 offline với `APP_AI_ENABLED=false`. Test tích hợp dùng `smartcattle_test` tại `127.0.0.1:55432` và Redis test 6380. Fixture admin dùng schema `plan_formula_verify`.

| Lệnh hoặc lớp | Kết quả |
|---|---|
| `mvn -o -B -ntp test -Dtest=PlanFormulaTest` | Đỏ trước khi có hai lớp mới vì thiếu symbol. Xanh sau khi cài, 13/13 ca. |
| `PlanFormulaAdminIntegrationTest` trước cài | 5 ca đỏ vì các route/formula mới chưa có. |
| `PlanFormulaTest,PlanFormulaAdminIntegrationTest,ServicePlanAdminIntegrationTest,BackendArchitectureTest` | 33/33 ca sau khi cài endpoint. |
| `LegacyPlanPolicyCodecIntegrationTest,EntitlementPolicyCodecTest,AiMonthlyPolicyCodecTest,OwnerPlanPolicyCodecTest` trước sửa codec | 46/46 ca v1/v2 đạt. Hai ca đọc/ghi v3 đỏ đúng lý do và hai ca kiểm dữ liệu sai đạt. |
| `EntitlementPolicyCodecTest,AiMonthlyPolicyCodecTest,OwnerPlanPolicyCodecTest,PlanFormulaTest` sau sửa codec | 60/60 ca. |
| `AiMonthlyPolicyIntegrationTest#v75UpgradePreservesSnapshotsAndChecksums` | Tái lập riêng lỗi so cột catalog trước khi cập nhật assertion. |
| `AiMonthlyPolicyIntegrationTest,CommercialPlanPolicyIntegrationTest` | 23/23 ca khi chạy lại với assertion V255 và fixture policy chính thức của repo trong runner. |
| `PlanFormulaAdminIntegrationTest#negativeOrInsaneValuesAreRefused` trước khi đặt thông báo cố định | Đỏ đúng vì provider trả thông báo tiếng Pháp theo locale. |
| `PlanFormulaAdminIntegrationTest,FreeCutoverToolIntegrationTest,LegacyPlanPolicyCodecIntegrationTest,OwnerPlanPolicyCodecTest,EntitlementPolicyCodecTest,AiMonthlyPolicyCodecTest,PlanFormulaTest` | 69/69 ca trên bản cuối. FreeCutover chạy với Python 3.12 và công cụ chính thức của repo trong runner. |
| Nhóm lớp còn lại sau khi JVM dừng | 156/156 ca. Runner dùng `JAVA_TOOL_OPTIONS="-Xmx1536m -XX:ActiveProcessorCount=4"` và cache Spring 4 context. |
| `mvn -o -B -ntp test -Dtest=AiFarmWorkloadIntegrationTest -Dfarm.workload.enabled=true` | 2/2 ca chạy riêng với Redis loopback 16379 theo guard của test. |
| `mvn -o -B -ntp -Dmaven.test.skip=true package` | `BUILD SUCCESS` trên Java 25 với bản code cuối. |

Hồi quy toàn nhóm chạy bằng bộ lọc sau. Bộ lọc gồm package subscription, tên lớp Subscription/Entitlement và test kiến trúc.

```sh
mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  -Dspring.flyway.default-schema=g2a_subscription_verify \
  -Dspring.jpa.properties.hibernate.default_schema=g2a_subscription_verify \
  -Dspring.datasource.hikari.schema=g2a_subscription_verify \
  -Dspring.test.context.cache.maxSize=8 \
  '-Dtest=**/subscription/**/*Test,*Entitlement*Test,*Subscription*Test,BackendArchitectureTest'
```

Lượt toàn nhóm ghi nhận 875 ca, 16 failures, 1 error và 1 skip trước khi JVM thoát 137 trong `ImmediateCreditUpgradeIntegrationTest`. Trong 17 ca đỏ, một ca thuộc assertion catalog V255, 15 ca thiếu fixture policy trong runner và một ca thiếu Python cho FreeCutover. Các lớp có lỗi và các lớp chưa có kết quả đều được chạy tiếp. Nhóm thanh toán đã qua các ca webhook, lịch sử thanh toán, nâng gói bằng tiền, nâng gói bằng tín dụng và `UpgradeProrationTest`.

Tổng hợp kết quả mới nhất từng lớp qua các lượt cho **1.092 ca đạt trên 109 lớp, 0 lỗi, 0 bỏ qua**. Kết quả gồm 2 ca workload đã chạy riêng thay cho dòng skip ở lượt đầu.

Nhóm 156 ca chạy tiếp dùng mẫu lệnh trên với schema `g2a_subscription_retest_verify`, cache Spring 4 context và bộ lọc dưới đây. Hai lớp `AiEntitlementOffIntegrationTest` và `AiEntitlementObserveIntegrationTest` cùng nằm trong file `AiEntitlementModesIntegrationTest.java` và đã chạy ở lượt toàn nhóm.

```text
PayOsWebhookRateLimitPolicyTest,EntitlementPolicyMigrationIntegrationTest,SubscriptionFeatureGuardTest,SubscriptionPolicyPropertiesTest,PaymentSettlementLockOrderingTest,PaymentDispatchDescriptionTest,PaymentReceiptEmailPublisherTest,PaymentRecoveryCoordinatorTest,PaymentRecoveryPolicyTest,SubscriptionContractedPriceTest,SubscriptionLifecycleEmailPublisherTest,SubscriptionRenewalWindowTest,ImmediateCreditUpgradeIntegrationTest,SubscriptionCreditLedgerIntegrationTest,UpgradeQuoteIntegrationTest,AiPeriodTest,AiQuotaResolverTest,AiRequestKeyTest,AiUsageConfigurationTest,AiUsagePropertiesTest,AiUsageWiringTest
```

## Dev và cách chạy Core cho FE

Dev PostgreSQL `smartcattle_db` trên cổng 5432 đã lên V255 bằng Flyway. Flyway xác thực 254 migration cũ và áp dụng đúng một migration mới. Seed đã chạy hai lần, lần đầu thêm 3 hàng, lần hai thêm 0. Kiểm tra trong giao dịch xác nhận cả bốn hàng catalog đã có giữ nguyên toàn bộ giá trị, gồm các gói có lịch sử `DEFAULT`, `PRO` và `ULTRA_PRO`.

| Mã gói | Tên | Trạng thái | Kỳ | Revision |
|---|---|---|---:|---:|
| `OWNER_BASIC` | Cơ bản | ACTIVE | 12 tháng | 1 |
| `OWNER_STANDARD` | Tiêu chuẩn | ACTIVE | 12 tháng | 1 |
| `OWNER_PROFESSIONAL` | Chuyên nghiệp | ACTIVE | 12 tháng | 1 |

Query từ formula đã lưu cho đúng cả năm ví dụ của hợp đồng.

| Gói | Bò | Giá năm (VND) | Nhân viên | Ảnh | Câu |
|---|---:|---:|---:|---:|---:|
| Cơ bản | 50 | 0 | 3 | 50 | 20 |
| Cơ bản | 200 | 1.500.000 | 6 | 200 | 80 |
| Tiêu chuẩn | 200 | 3.490.000 | 7 | 300 | 200 |
| Tiêu chuẩn | 250 | 4.240.000 | 8 | 375 | 250 |
| Chuyên nghiệp | 200 | 5.990.000 | 10 | 800 | 500 |

Readiness của container dev hiện tại là `UP` sau khi nạp DB. Container trên host cổng **8090** vẫn là bản từ trước đợt này. Để FE thử qua trình duyệt, chạy lệnh rebuild Core dưới đây từ gốc repo với các biến dev hiện có đã export. Compose cần `POSTGRES_PASSWORD`, `REDIS_PASSWORD` và `JWT_SECRET`. Dùng cùng `POSTGRES_DB` và `POSTGRES_USER` của dev. Redis dev ở cổng 6379 và Core lắng nghe cổng 8080 trong container.

```sh
APP_AI_ENABLED=false SUBSCRIPTION_ENTITLEMENTS_MODE=observe \
  docker compose --env-file /dev/null -p docker \
    -f infrastructure/docker/docker-compose.dev.yml \
    -f .agents/skills/smartcattle-engineering/assets/core-port-override.yml \
    -f .agents/skills/smartcattle-engineering/assets/core-attachments-override.yml \
    -f .agents/skills/smartcattle-engineering/assets/core-checklist-override.yml \
    up -d --build --no-deps core-service
```

Web Vite dùng `APP_BASE_URL=http://127.0.0.1:8090` và `VITE_API_URL=/api/v1`. Đăng nhập Super Admin và mở trang Gói dịch vụ để thử GET danh sách, preview và lưu công thức. Mốc nghiệm thu trình duyệt là FE review đợt này.

## Còn lại

- G1 chờ FE chốt G2a trong file trao đổi. Task 4b dùng lại seed ba gói khi thực hiện reset dev được duyệt.
- Khi mở quyết toán gói theo tài khoản ở Task 8, **cần chủ dự án sửa** chỗ tạo kỳ/snapshot theo chủ trong luồng settlement. Ràng buộc đơn theo trại tại `SubscriptionOrderRepository.requireExplicitPolicyForDispatch` hiện yêu cầu schema 2 và cần được đối chiếu khi thêm đường mua gói mới.
