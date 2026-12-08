# Giai đoạn 2 · BE Task 8 · Lát 3 nâng/hạ gói theo chủ

Ngày 2026-12-08. Chủ dự án duyệt lát 3 và chốt chỉ cho lưu lịch gia hạn có giá dương.

## Kết quả

- Đơn nâng theo chủ dùng `CHANGE` kèm số bò và snapshot v3. Quote và prepare tái sử dụng `UpgradeProration.unusedValue`, làm tròn nửa lên một lần tới đồng, rồi áp `app.subscription.upgrade.owner-minimum-vnd` (mặc định 10.000 VND). Tài liệu PayOS có ví dụ tạo link ở 10.000 VND và SDK Go minh hoạ 2.000 VND. Tài liệu không công bố ngưỡng thấp nhất dùng chung cho mọi kênh. Mức 10.000 VND là cấu hình nghiệp vụ của SmartCattle. [payOS API](https://payos.vn/docs/api/) · [SDK Go của PayOS](https://payos.vn/docs/sdks/back-end/golang/)
- `offer.price` chốt khoản PayOS cần thu. V259 lưu giá năm mới riêng trong liên kết đơn với kỳ cơ sở. Quyết toán dùng snapshot trên đơn, cùng transaction đóng kỳ cũ, ghi kỳ mới tới đúng mốc cũ, hoàn thành settlement và gửi biên lai hiện có. Gói, số bò và giá kỳ gia hạn đã trả tiếp tục được đọc từ kỳ đó.
- `GET/PUT/DELETE /account/scheduled-change` đọc, lưu và huỷ lựa chọn hạ gói theo kỳ trả phí hiện tại. Lịch giá bằng nhau cũng được lưu khi gói hoặc số bò thay đổi. Lịch chờ chặn nâng ở quote và prepare, dùng `409 SUBSCRIPTION_STATE_CHANGED`. Sửa hoặc huỷ lịch khi có đơn mở cũng bị chặn để giữ lựa chọn đã đưa vào đơn.
- `RENEW` theo lịch dùng lựa chọn đã lưu và công thức đang phát hành. Kỳ mới có hiệu lực khi kỳ cũ kết thúc sau khi đơn gia hạn được quyết toán. Nếu mức dùng vượt hạn mức đã mua của lịch hạ trong lúc chờ webhook, khoản đã xác minh chuyển đối soát và lịch vẫn chờ. Khi không gia hạn, lịch không tạo kỳ hay thu tiền.
- Báo giá lựa chọn 0 đ trả `DOWNGRADE` với `returnsToFreeOnExpiry=true`. `PUT` trả `400 INVALID_INPUT` theo `planId` cho lựa chọn đó. Việc quay về gói mặc định không hạn sau ân hạn đã ghi ở Task 12.
- Quote và overview có `nextTerm` khi có kỳ nối tiếp đã thanh toán. Overview có `scheduledChange` khi đang chờ. Quote RENEW có `renewalOpensAt` khi cấu hình cửa sổ. Hai đề nghị FE review #11 đều đã cài.

## GitNexus trước khi sửa

Repo `smart-cattle`, checkout `/Users/macos/ROOT/IUH/KLTN/smart-cattle`, HEAD `8ca59c9a`. Chỉ mục sạch lưu riêng ở `/tmp/task8-change-verify/index`.

| Điểm | Risk | Callers, processes và phạm vi |
|---|---|---|
| `PaymentSettlementService.apply` | CRITICAL | `PaymentEventResolutionService.decide`, `PayOsWebhookService.receive`, `PaymentCheckoutService.tryApplyPending`, `PaymentRecoveryService.settle`. Graph không gắn process cho điểm này. Dùng đường gọi snapshot v3 hiện tại. |
| `OwnerPurchaseService` | UNKNOWN theo lớp, HIGH ở `prepareOrder`, CRITICAL ở `apply` | Đối chiếu source và đo theo method. `prepare` và `prepareRenewal` gọi đường chuẩn bị. `PaymentSettlementService.apply` gọi apply. Thêm nhánh CHANGE và xử lý lịch trong RENEW. |
| `SubscriptionOrderService.prepare` | LOW | `SubscriptionOrderController.prepare`. Nhánh CHANGE kèm số bò đi theo tài khoản. |
| `UpgradeProration`, `unusedValue` | MEDIUM / HIGH | `PlanPurchaseQuoteService.quote`, `UpgradeApplicationPolicy.evaluate`, `UpgradeQuoteService.prepare`. Process `quote`, `accept`, `apply`, `prepareCheckout`. Tái sử dụng hàm nguyên trạng. |
| `UpgradeExecutionService`, `SubscriptionChangeActivationService` | UNKNOWN theo lớp | Đối chiếu `UpgradeQuoteController.accept/application` gọi execution và `SubscriptionChangeScheduler.scan` gọi `activateDue` (LOW theo method). Giữ luồng theo trại. |
| `UpgradeCashSettlementService.apply` | CRITICAL | `PaymentSettlementService.apply` gọi nhánh UPGRADE theo trại. Giữ scope quyết toán tiền và tín dụng đó. |
| `SubscriptionOrderRepository.requireExplicitPolicyForDispatch`, `insert` | LOW / HIGH | `PaymentDispatchService.begin` gọi kiểm tra dispatch. `insert` được prepare theo chủ, theo trại và `UpgradeCheckoutService.prepare` gọi, process `prepareOrder` và `prepareCheckout`. Dùng lại hàm ghi đơn. |
| `OwnerPurchaseOrderRepository.bindRenewal`, `lockedRenewalBasis` | LOW / HIGH | `OwnerPurchaseService.prepareOrder` (process cùng tên) và `OwnerPurchaseService.apply`. Bổ sung xác minh lịch đã liên kết. |
| `PlanPurchaseQuoteService.quote`, `OwnerAccountOverviewService.get` | LOW / LOW | Caller là controller tương ứng, process `quote` ở báo giá. |
| OpenAPI core và đơn | HIGH / MEDIUM | Tài liệu và hợp đồng khác tham chiếu. Thêm endpoint lịch, trường tùy chọn và mô tả nhánh CHANGE. |

## File đổi

- `OwnerPlanChangeController.java`, `OwnerPlanChangeService.java`, `OwnerPlanChangePricing.java`, `OwnerPlanChangeRepository.java`.
- `OwnerPurchaseService.java`, `SubscriptionOrderService.java`, `OwnerPurchaseOrderRepository.java`, `SubscriptionOrderRepository.java`, `PlanPurchaseQuoteService.java`, `OwnerAccountOverviewService.java`.
- `V259__owner_plan_changes.sql`, `OwnerPlanChangeSettlementIntegrationTest.java`.
- `openapi-core-v1.yaml`, `openapi-subscription-orders-v1.yaml`, kế hoạch giai đoạn 2 (Task 12) và `goi-giao-tiep.md` (#12).

## Kiểm thử

- TDD ban đầu có 8/9 ca đỏ vì nhánh chuẩn bị nâng, lịch hạ, mức thu tối thiểu và kỳ nối tiếp chưa có. Ca số học 725.342 VND đã xanh trước khi sửa và tiếp tục dùng làm hồi quy. Lượt tích hợp đầu đạt 27/27 ca. Hai ca biên bổ sung đỏ trước khi sửa do báo giá lịch hạ về 0 đ trả lỗi và do mức dùng thay đổi vẫn cho áp kỳ hạ. Bộ chức năng cuối có 11 ca nâng/hạ đều đạt.
- Hồi quy cuối đạt **345/345** trên 23 lớp. Có 45/45 ca nâng gói tiền mặt, 33/33 ca tín dụng, 31/31 ca báo giá nâng theo trại, 23/23 ca xử lý quyết toán nâng, 19/19 ca làm tròn, 8/8 ca migration chính sách AI và 4/4 ca hợp đồng OpenAPI.
- Java 25, PostgreSQL test `:55432` với schema riêng, Redis test riêng `:6380` và `APP_AI_ENABLED=false`. Test checkout dùng gateway test với webhook ký bằng khoá test.
- `openapi-typescript` sinh được kiểu từ hai file OpenAPI vào thư mục tạm. FE chạy lại `gen:api` trong workspace web.

Lệnh Maven trong runner:

```sh
mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository/repository test \
  '-Dtest=OwnerPlanChangeSettlementIntegrationTest'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository/repository test \
  -Dspring.test.context.cache.maxSize=3 \
  '-Dtest=OwnerPlanChangeSettlementIntegrationTest,OwnerRenewalSettlementIntegrationTest,PlanPurchaseQuoteIntegrationTest,OwnerAccountOverviewIntegrationTest'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository/repository test \
  '-Dtest=OwnerPlanChangeSettlementIntegrationTest#aScheduledTargetRepricedToZeroIsInformational+changedUsageAfterDispatchRequiresReconciliationBeforeApplyingADowngrade'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository/repository test \
  -Dspring.flyway.default-schema=task8_change_final_verify \
  -Dspring.jpa.properties.hibernate.default_schema=task8_change_final_verify \
  -Dspring.datasource.hikari.schema=task8_change_final_verify \
  -Dspring.test.context.cache.maxSize=4 -Dapp.activity.enabled=false \
  '-Dtest=OwnerPlanChangeSettlementIntegrationTest,OwnerRenewalSettlementIntegrationTest,OwnerPurchaseSettlementIntegrationTest,PlanPurchaseQuoteIntegrationTest,OwnerAccountOverviewIntegrationTest,SubscriptionOrderIntegrationTest,SubscriptionOrderTimingTest,SubscriptionRenewalWindowTest,PaymentDispatchIntegrationTest,PaymentSettlementIntegrationTest,PayOsWebhookIntegrationTest,PaymentSettlementLockOrderingTest,PaymentRecoveryIntegrationTest,PaymentEventResolutionIntegrationTest,ImmediateCashUpgradeIntegrationTest,ImmediateCreditUpgradeIntegrationTest,PaidUpgradeResolutionIntegrationTest,UpgradeQuoteIntegrationTest,UpgradeBasisIntegrationTest,UpgradeProrationTest,SubscriptionUpgradeOpenApiContractTest,AiMonthlyPolicyIntegrationTest,BackendArchitectureTest'
```

`git diff --check` đạt. `detect-changes --scope all --repo . --limit 2000` báo 122 file, 490 symbol và 81 luồng ở mức `critical` cho checkout dùng chung. Tệp mới chưa theo dõi được đối chiếu riêng trong mục file đổi.

## Bàn giao

- FE dùng hợp đồng #12 và chạy `gen:api`. Đề xuất huỷ `RECONCILIATION_REQUIRED` của #11 vẫn đang mở. Thông báo chuông thuộc Task 13.
- Sau 11 ca chức năng đạt, build ảnh bằng `docker build -t docker-core-service:latest services/core-service`. Sau 345 ca hồi quy đạt, chuyển Core dev sang ảnh đã build với cấu hình Docker đang dùng. V258 được giữ dưới dạng container dừng `smartcattle-core-v258-rollback`. DB dev giữ dữ liệu hiện có.
- `GET /api/v1/actuator/health/readiness` trên `:8090` trả `UP`. Truy vấn chỉ đọc xác nhận `smartcattle_db` đã áp Flyway V259, hai bảng mới có 0 liên kết nâng và 0 lịch hạ, còn `demo.standard` giữ 200 con và 353 ngày. Smoke dev dùng readiness và PostgreSQL. Các ca thanh toán dùng gateway test.
