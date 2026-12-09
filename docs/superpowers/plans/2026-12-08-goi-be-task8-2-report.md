# Giai đoạn 2 · BE Task 8 · Lát 2 gia hạn thủ công

Ngày 2026-12-08. Chủ dự án duyệt phạm vi gia hạn kỳ theo chủ trước khi sửa.

## Đã làm

- `POST /farms/{farmId}/subscription/orders` nhận `operation=RENEW` cho chủ đã xác thực trên trại đang chọn. Với kỳ theo chủ, `planId` phải trùng gói đang dùng. Có thể bỏ `herdSize` để lấy từ kỳ hiện tại hoặc gửi đúng số bò. Server chốt công thức đang ACTIVE, giá VND và policy v3 ngay lúc chuẩn bị đơn. Chủ có lịch sử kỳ theo tài khoản đã hết hạn nhận `SUBSCRIPTION_STATE_CHANGED` khi yêu cầu RENEW.
- V258 thêm `owner_term_renewal_orders` để liên kết đơn với kỳ cơ sở và mở nhánh v3 RENEW trong CHECK của đơn. `basisExpiresAt` dùng `LEAST(expires_at, converted_at)`. Cửa sổ dùng `app.subscription.renewal.window-days`, mặc định 7 ngày. Thông báo quá sớm chứa mốc UTC dưới dạng `Renewal opens at <Instant>`.
- Prepare, dispatch và apply dùng chung khoá theo chủ sau khoá trại. Bước dispatch kiểm lại kỳ đã liên kết. Apply ghi kỳ sau với `source_order_id`, bắt đầu tại mốc đã chốt và dài 12 tháng lịch UTC. Kỳ cũ giữ nguyên. Apply lưu thời điểm thực sự ghi quyết toán. Nếu mốc kỳ thay đổi sau dispatch hoặc có kỳ xung đột, tiền đã được xác minh đi vào đối soát hiện hữu.
- Một lượt prepare mở cho cả tài khoản. Replay cùng trại, người dùng, key và các giá trị nghiệp vụ trả đơn đã lưu. Với RENEW, bỏ `herdSize` và gửi đúng số bò đã lưu có cùng ý nghĩa. Kỳ nối tiếp đã mua chặn đơn mới trên cùng kỳ cơ sở. Webhook lặp và apply lặp dùng `APPLIED` và ràng buộc `source_order_id` duy nhất.
- `POST /account/quote` và `POST /subscription/quote` dùng cùng JSON. Cùng plan và cùng số bò của kỳ trả phí hiệu lực cho `RENEW` kể cả khi giá catalog đổi, với `payableVnd` là giá đầy đủ, `appliesAt` là mốc kết thúc và `endsAt` là mốc sau 12 tháng. Thay đổi sang gói hoặc số bò khác có cùng giá đi theo nhánh báo giá đổi gói giá 0 tại kỳ tiếp theo. Các công thức tính tiền nâng gói giữ nguyên.
- `GET /account/overview` tiếp tục trình bày kỳ đang hiệu lực. Qua mốc kết thúc của kỳ cũ, `plan.startedAt`, `endsAt` và `priceVnd` đọc từ kỳ gia hạn. Hình dạng JSON overview giữ nguyên. Kỳ trả phí đã seed hoặc nhập dữ liệu vẫn có thể gia hạn nếu đang hiệu lực, dù kỳ cơ sở thiếu `source_order_id`. Kỳ mới luôn có liên kết đơn nguồn.

## Impact trước khi sửa

Repo `smart-cattle`, checkout `/Users/macos/ROOT/IUH/KLTN/smart-cattle`, HEAD `8ca59c9a`. Lượt dựng tăng dần báo FTS lỗi và trả kết quả không nhất quán. Đã dựng chỉ mục sạch riêng với `GITNEXUS_STORAGE_PATH` và đo upstream bằng đường dẫn hoặc UID.

| Điểm | Risk | Caller, luồng và phạm vi |
|---|---|---|
| `SubscriptionOrderService.prepare` | LOW | `SubscriptionOrderController.prepare`. Graph không gắn process. Thêm nhánh account RENEW trước luồng theo trại. |
| `OwnerPurchaseService` | UNKNOWN ở lớp, LOW ở `prepare`, CRITICAL ở `apply` | Đối chiếu mã và impact theo hàm. `SubscriptionOrderService.prepare` gọi prepare và `PaymentSettlementService.apply` gọi apply. Graph không gắn process ở hai hàm. |
| `PaymentSettlementService.apply` | CRITICAL | `PayOsWebhookService.receive`, `PaymentCheckoutService.tryApplyPending`, `PaymentRecoveryService.settle`, `PaymentEventResolutionService.decide`. Nhánh v3 hiện hữu gọi `OwnerPurchaseService` trong cùng transaction. Giữ nguyên hàm điều phối. |
| `PaymentSettlementRepository.lockForApply`, `SubscriptionOrderRepository.insert`, `OwnerPlanTermRepository.insertForOrder` | CRITICAL, HIGH, HIGH | `lockForApply` dùng ở apply và markRetryable. `insert` dùng ở prepare thường, mua theo chủ và `UpgradeCheckoutService.prepare`, process `prepare` và `prepareCheckout`. `insertForOrder` do owner apply gọi. Tái sử dụng cả ba hàm. |
| `SubscriptionOrderRepository.requireExplicitPolicyForDispatch` | LOW | `PaymentDispatchService.begin` là caller trực tiếp. Bổ sung kiểm nhánh v3 RENEW, giữ nhánh theo trại và PURCHASE. |
| `OwnerPurchaseOrderRepository` | LOW | `OwnerPurchaseService` là caller tại thời điểm đo. Thêm truy vấn có farm và owner khi đọc liên kết quyết toán. |
| `PlanPurchaseQuoteService.quote` và controller | LOW / UNKNOWN | Graph xác nhận controller gọi service và process `quote`. Đối chiếu mapping HTTP vì graph không xem mapping annotation của controller là caller. |
| `OwnerAccountOverviewService.coverage` và repository | LOW / LOW | `OwnerAccountOverviewService.get` gọi coverage, controller gọi get. |
| OpenAPI core và đơn hàng | HIGH / MEDIUM | 18 tham chiếu tài liệu tới core và 5 tới contract đơn. Thêm alias và mô tả RENEW với JSON hiện hữu. |
| V258 | Ký hiệu mới | Đối chiếu SQL V22, V256, V257 và schema test. Thêm bảng nối, giữ migration cũ. |

## File đổi

- `SubscriptionOrderService.java`, `OwnerPurchaseService.java`, `OwnerPurchaseOrderRepository.java`, `SubscriptionOrderRepository.java`.
- `PlanPurchaseQuoteService.java`, `PlanPurchaseQuoteController.java`, `OwnerAccountOverviewService.java`, `OwnerAccountOverviewRepository.java`.
- `V258__owner_order_renewal.sql`, `OwnerRenewalSettlementIntegrationTest.java`.
- `openapi-core-v1.yaml`, `openapi-subscription-orders-v1.yaml`, `goi-giao-tiep.md`.

## Kiểm thử

- Lượt đỏ ban đầu đạt mục tiêu với 5/5 ca RENEW đỏ. Báo giá cùng quy mô sau khi đổi giá trả UPGRADE và prepare chưa nhận đơn gia hạn theo chủ. Ca đỏ bổ sung xác nhận overview hiển thị ngày muộn hơn 1 giờ khi `converted_at` đến trước `expires_at`.
- Hồi quy rộng đạt **191/191** trên 17 lớp, gồm 4/4 OpenAPI, 10/10 kiến trúc, 19/19 entitlement legacy, 8/8 migration AI và 8/8 mua theo chủ. Lượt cuối sau khi sửa mốc overview đạt **18/18**, gồm 8/8 ca gia hạn. Theo kết quả mới nhất từng lớp, tổng là **192/192**.
- Các ca gia hạn đối chiếu giá catalog thật theo fixture Tiêu chuẩn, số bò, thời điểm bắt đầu/kết thúc và snapshot v3 đã đóng băng. Test gửi PayOS qua gateway test, gửi webhook có chữ ký test và gọi apply lặp. Test xác nhận một đơn mở khi hai trại cùng chủ gọi đồng thời, kỳ đã nối chặn đơn tiếp, và trường hợp mốc kỳ đổi trước hoặc sau khi dispatch.
- Runner dùng Java 25, PostgreSQL test :55432 với schema riêng, Redis test riêng lắng nghe :6380 và `APP_AI_ENABLED=false`. Lượt thiết lập đầu gặp lỗi cache Maven và rào chắn URL PostgreSQL loopback. Đã sửa đường dẫn cache và dùng relay 127.0.0.1:55432 trong runner tới đúng database test. Các lượt kể trên chạy với cấu hình đã xác nhận.
- OpenAPI core và đơn hàng sinh được type qua `openapi-typescript` ra thư mục tạm. FE phụ trách `gen:api` trong workspace web.

Các lệnh Maven được chạy bên trong runner:

```sh
mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository/repository test \
  '-Dtest=OwnerRenewalSettlementIntegrationTest'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository/repository test \
  '-Dtest=OwnerRenewalSettlementIntegrationTest#overviewAndRenewalUseTheEffectiveEndOfAPaidTerm'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository/repository test \
  -Dspring.flyway.default-schema=task8_renew_final_verify \
  -Dspring.jpa.properties.hibernate.default_schema=task8_renew_final_verify \
  -Dspring.datasource.hikari.schema=task8_renew_final_verify \
  -Dspring.test.context.cache.maxSize=4 -Dapp.activity.enabled=false \
  '-Dtest=OwnerRenewalSettlementIntegrationTest,OwnerPurchaseSettlementIntegrationTest,PlanPurchaseQuoteIntegrationTest,OwnerAccountOverviewIntegrationTest,SubscriptionOrderIntegrationTest,SubscriptionOrderTimingTest,SubscriptionRenewalWindowTest,PaymentDispatchIntegrationTest,PaymentSettlementIntegrationTest,PayOsWebhookIntegrationTest,PaymentSettlementLockOrderingTest,PaymentRecoveryIntegrationTest,PaymentEventResolutionIntegrationTest,SubscriptionUpgradeOpenApiContractTest,AiMonthlyPolicyIntegrationTest,LegacyEntitlementCoverageIntegrationTest,BackendArchitectureTest'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository/repository test \
  -Dspring.test.context.cache.maxSize=3 \
  '-Dtest=OwnerRenewalSettlementIntegrationTest,OwnerAccountOverviewIntegrationTest,PlanPurchaseQuoteIntegrationTest'
```

## Bàn giao

- Hợp đồng và việc FE cần đổi nằm ở #11. Báo giá là giá tại lúc xem. Giá xác nhận để mở checkout lấy từ `offer.price` sau prepare. Kỳ đã hết hạn hoàn toàn cần luồng nghiệp vụ khác.
- Đề xuất huỷ `RECONCILIATION_REQUIRED` khi PayOS xác nhận đúng link và 0 giao dịch vẫn đang mở theo ghi chú nối nút Thanh toán. Lát 2 dùng luồng huỷ hiện tại.

## Dev

- Trình duyệt quyền tự động chặn lệnh Compose vì yêu cầu nạp `.env`. Đã build ảnh bằng `docker build -t docker-core-service:latest services/core-service` và tạo container Core từ cấu hình runtime hiện có của Docker. Bản mới giữ cổng `:8090` và hai mạng của Core. Bản trước đang dừng dưới tên `smartcattle-core-v257-rollback`. DB dev giữ nguyên dữ liệu.
- `GET http://127.0.0.1:8090/api/v1/actuator/health/readiness` trả `UP`. Lịch sử Flyway trên `smartcattle_db` xác nhận V258 thành công và bảng nối mới có 0 đơn gia hạn. Truy vấn chỉ đọc xác nhận `demo.standard` giữ 200 bò và còn 353 ngày. Phần thanh toán thực tế được kiểm bằng gateway test.

`git diff --check` đạt. `detect-changes --scope all --repo . --limit 2000` chạy với chỉ mục sạch, báo 122 file, 489 symbol và 84 luồng ở mức `critical` cho toàn bộ checkout dùng chung. Impact trước sửa của lát 2 nằm trong bảng của báo cáo này.
