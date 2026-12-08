# Giai đoạn 2 · BE Task 8 · Lát 1 mua mới

Ngày 2026-12-08. Chủ dự án duyệt lát 1 sau bảng impact, kèm các điều kiện đóng kỳ Free trong transaction quyết toán, chống mở đơn song song theo chủ, xác minh số bò ở server và ghi kỳ đúng một lần khi webhook hoặc apply chạy lại.

## Đã làm

- `PURCHASE` có `herdSize` xác minh quyền chủ trên trại đã chọn, khóa theo chủ, kiểm số bò từ 1 đến 1.000, bước mua và số bò, nhân viên, trại đang dùng. `prepare` tính `PlanFormula.quote` dưới khóa catalog rồi lưu giá VND, kỳ 12 tháng, `owner_user_id`, `herd_size` và snapshot v3 cùng revision công thức. Đường gửi PayOS đọc số tiền từ `offer` đã lưu.
- Prepare và dispatch của đơn v3 cùng dùng khóa chủ sau khóa trại. Dispatch kiểm lại danh tính chủ và hạn đơn sau khi lấy khóa, rồi giữ khóa đến khi ghi xong ý định dispatch. Điều này chặn mua song song ở mốc hết hạn và gửi PayOS cho đơn của chủ cũ.
- Quyết toán đọc metadata dưới các khóa farm, order và settlement hiện hữu. Kỳ mua mới dùng snapshot và giá trên đơn. Kỳ Free cũ có `converted_at` bằng chính mốc kỳ mới bắt đầu. Kỳ trả phí, trạng thái quyết toán và receipt cùng transaction. Khi bằng chứng hoặc quyền chủ không còn phù hợp, đơn chuyển sang `REQUIRES_RECONCILIATION`. `source_order_id` duy nhất và kiểm trạng thái `APPLIED` giữ lần phát lại không tạo kỳ mới.
- V257 mở nhánh `PURCHASE` v3 của ràng buộc snapshot khi có metadata theo chủ. Bộ kiểm v1/v2 dùng chung và các migration cũ giữ nguyên. Chữ ký công khai hiện có vẫn dùng được. Đơn theo trại tiếp tục chạy nhánh cũ; đơn lịch sử có metadata nhưng snapshot v1/v2 vẫn theo dữ liệu đã lưu.
- OpenAPI mô tả `herdSize` khi chuẩn bị đơn, `ownerUserId` và `herdSize` tùy chọn khi đọc đơn, cùng snapshot v3 phản hồi trong đơn và quyền gói. API ghi policy legacy vẫn chỉ nhận v1/v2.

## Impact trước khi sửa

| Điểm | Risk | Caller và quyết định |
|---|---|---|
| `SubscriptionOrderService.prepare` | LOW | `SubscriptionOrderController.prepare`. Thêm nhánh `PURCHASE` có herd size sau kiểm quyền và replay hiện hữu. |
| `PaymentSettlementService.apply` | CRITICAL | `PayOsWebhookService.receive`, `PaymentCheckoutService.tryApplyPending`, `PaymentRecoveryService.settle`, `PaymentEventResolutionService.decide`. Duyệt nhánh v3, giữ apply legacy và nâng gói hiện hữu. |
| `PaymentSettlementRepository.lockForApply` | CRITICAL | `PaymentSettlementService.apply` và `markRetryable`. Giữ hàm, chữ ký, truy vấn và thứ tự khóa. Thêm truy vấn metadata thực hiện dưới khóa hàng đã lấy. |
| `SubscriptionOrderRepository.requireExplicitPolicyForDispatch` | LOW | `PaymentDispatchService.begin` rồi `PaymentDispatchCoordinator.dispatch`. Giữ điều kiện schema 2 cho đơn cũ, thêm nhánh v3 theo chủ và kiểm hết hạn dưới khóa chủ. |
| `SubscriptionOrderRepository.lockOffer`, `insert`, `hasUnresolved` | HIGH | Các caller là chuẩn bị đơn và các luồng nâng gói đang có. Giữ các phương thức cũ, thêm các truy vấn theo chủ trong repository mới. |
| `OwnerPlanTermRepository` | UNKNOWN | GitNexus chưa có ký hiệu G1. Đối chiếu text thấy các caller hiện có từ resolver, quote, overview và fixture. Giữ `insert(OwnerTerm)` và thêm đường ghi kỳ có source order. |
| SQL snapshot và V257 | UNKNOWN | Tìm text thấy `ck_order_entitlement_policy` thuộc V72, validator dùng chung ở V76 và được gọi bởi catalog, kỳ trại, sổ AI, quote. V257 chỉ thay ràng buộc của bảng đơn và dùng validator riêng cho nhánh v3. |
| Hai file OpenAPI | MEDIUM / LOW | Core OpenAPI và các tài liệu subscription tham chiếu. Bổ sung trường đơn và nhánh snapshot đọc v3 theo #8. |

## File đổi

- `SubscriptionOrderService.java`, `PaymentSettlementService.java` và `OwnerPurchaseService.java`.
- `SubscriptionOrderRepository.java`, `PaymentSettlementRepository.java`, `OwnerPurchaseOrderRepository.java` và `OwnerPlanTermRepository.java`.
- `V257__owner_order_purchase.sql`.
- `openapi-subscription-orders-v1.yaml`, `openapi-subscription-entitlements-v1.yaml`.
- `OwnerPurchaseSettlementIntegrationTest.java` và `goi-giao-tiep.md`.

## Kiểm thử

- Trước sửa, nhóm đơn theo trại, dispatch, webhook, quyết toán và thứ tự khóa đạt 96/96 ca.
- Lượt đỏ có năm ca mua theo chủ thất bại vì prepare còn yêu cầu policy v2. Ca hợp đồng đơn còn thiếu `ownerUserId` và `herdSize`.
- Lượt xanh đầu đạt 19/19 ca, gồm năm ca mua theo chủ, bốn ca hợp đồng OpenAPI và mười ca kiến trúc.
- Lượt hồi quy rộng đạt 169/169 ca trên 13 lớp. Test giữ khóa chủ buộc dispatch kiểm lại mốc hết hạn trước khi gọi gateway. Test lỗi ghi kỳ xác nhận rollback `converted_at`, giữ giao dịch đã xác minh và apply lại thành công sau khi bỏ lỗi fixture.
- Ca đổi chủ đỏ trước khi thêm kiểm tra ở dispatch. Lượt cuối đạt 53/53 ca, gồm 8/8 ca mua theo chủ và 4/4 ca hợp đồng OpenAPI. Tổng hợp theo kết quả mới nhất của từng lớp đạt 170/170 ca trên 13 lớp.
- `openapi-typescript` sinh được type từ hai file OpenAPI đã đổi trong thư mục tạm. Type sinh của FE trong repo vẫn do FE cập nhật qua `gen:api`.

Kiểm thử dùng Java 25, PostgreSQL test :55432, Redis test :6380, `APP_AI_ENABLED=false`. Checkout dùng gateway test và xác minh webhook bằng khóa test. Không gửi tiền hoặc gọi PayOS thật.

```sh
mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  -Dspring.flyway.default-schema=task8_legacy_verify \
  -Dspring.jpa.properties.hibernate.default_schema=task8_legacy_verify \
  -Dspring.datasource.hikari.schema=task8_legacy_verify -Dapp.activity.enabled=false \
  '-Dtest=SubscriptionOrderIntegrationTest,SubscriptionOrderTimingTest,PaymentDispatchIntegrationTest,PaymentSettlementIntegrationTest,PayOsWebhookIntegrationTest,PaymentSettlementLockOrderingTest'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  '-Dtest=OwnerPurchaseSettlementIntegrationTest,SubscriptionUpgradeOpenApiContractTest'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  -Dspring.flyway.default-schema=task8_final_verify \
  -Dspring.jpa.properties.hibernate.default_schema=task8_final_verify \
  -Dspring.datasource.hikari.schema=task8_final_verify \
  -Dspring.test.context.cache.maxSize=4 -Dapp.activity.enabled=false \
  '-Dtest=OwnerPurchaseSettlementIntegrationTest,SubscriptionOrderIntegrationTest,SubscriptionOrderTimingTest,PaymentDispatchIntegrationTest,PaymentSettlementIntegrationTest,PayOsWebhookIntegrationTest,PaymentSettlementLockOrderingTest,AiMonthlyPolicyIntegrationTest,LegacyEntitlementCoverageIntegrationTest,PaymentRecoveryIntegrationTest,PaymentEventResolutionIntegrationTest,SubscriptionUpgradeOpenApiContractTest,BackendArchitectureTest'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  -Dspring.flyway.default-schema=task8_final_verify \
  -Dspring.jpa.properties.hibernate.default_schema=task8_final_verify \
  -Dspring.datasource.hikari.schema=task8_final_verify -Dapp.activity.enabled=false \
  '-Dtest=OwnerPurchaseSettlementIntegrationTest,PaymentDispatchIntegrationTest,PayOsWebhookIntegrationTest,SubscriptionUpgradeOpenApiContractTest,BackendArchitectureTest'
```

`git diff --check` đạt. `node .gitnexus/run.cjs detect-changes --scope all --repo . --limit 2000` báo 117 file, 469 symbol, 93 luồng và mức `critical` cho checkout chung. Impact riêng của lát 1 được ghi ở bảng trên.

## Bàn giao

- FE chạy `gen:api` sau khi review hai file OpenAPI. Giá bảo đảm để hiển thị xác nhận trước khi mở link là `offer.price` của đơn đã prepare. Kết quả quote xem trước dùng công thức tại lúc quote; giá chuẩn bị đơn được chốt tại lúc prepare.
- Xem kỳ theo chủ qua `GET /account/overview`. Cờ `purchasable` của catalog hiện hành vẫn phản ánh luồng mua theo trại. Lát 1 dùng `PURCHASE` kèm `herdSize` cho luồng mua theo chủ.
- Dev giữ nguyên. Lát 2 là gia hạn tiếp kỳ theo chủ, có mốc impact và duyệt riêng.
