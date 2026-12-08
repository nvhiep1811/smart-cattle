# Giai đoạn 2 · Báo cáo BE G1

Ngày 2026-12-08. Phạm vi gồm kỳ gói theo tài khoản, phân giải quyền gói, hạn mức dùng chung và seed cho lần reset dev được duyệt.

## Thay đổi

- **Task 4.** V256 tạo `owner_plan_terms` và thêm `owner_user_id`, `herd_size` nullable vào đơn mua. Khoảng hiệu lực `[bắt đầu, kết thúc)` có ràng buộc loại trừ theo chủ tài khoản. Repository lưu policy snapshot v3 cùng revision vào kỳ gói. Phần chuẩn bị đơn lấy chủ từ quyền đã kiểm theo trại, giữ metadata herd size nếu có và kiểm cả metadata khi replay idempotency key. Chữ ký công khai của repository và các constructor cũ vẫn dùng được.
- **Task 5.** Resolver tìm kỳ gói của chủ ACTIVE trước. Khi chưa có kỳ theo chủ, resolver đọc kỳ theo trại và Free theo thứ tự cũ. Trại có nhiều chủ ACTIVE trả `SERVICE_UNAVAILABLE`. Tra cứu owner nghiêm ngặt dùng cho phép đếm theo tài khoản. Nhánh fallback vẫn phục vụ dữ liệu legacy chưa có membership chủ ACTIVE.
- **Task 6.** Kỳ v3 dùng tổng bò ACTIVE chưa xoá, số nhân viên khác nhau và số trại ACTIVE cùng chủ. Lời mời có danh tính nhân viên đã được đếm ở trại khác dùng cùng một chỗ. Lời mời chưa định danh vẫn giữ một chỗ đặt trước. Guard tạo trại áp trần của kỳ chủ theo OFF/OBSERVE/ENFORCE. Giới hạn vận hành và trạng thái kích hoạt hiện hành của API tạo trại vẫn áp dụng.
- **AI dùng chung.** Quota v3 được kiểm theo tổng `used + reserved` của các bucket cùng chủ. Trong transaction READ COMMITTED, admission khoá theo chủ, meter và tháng UTC trước khi đọc tổng và giữ lượt. Ca từ trại khác phải đợi transaction đó hoàn tất. Replay và receipt tiếp tục gắn với trại đã phát sinh thao tác. Receipt mới từ kỳ v3 giữ phần quyền AI trong định dạng snapshot v2 mà ledger theo trại đã dùng.
- **Task 4b.** Seed bổ sung `demo.owner` Cơ bản 50 con và `demo.standard` Tiêu chuẩn 200 con, hai trại, còn 353 ngày. Script dùng lại `seed-dev-plans.sql` và chuyển gói tháng cũ sang DISABLED trong lần nạp lại dữ liệu. Reset dev có mốc duyệt riêng.

## Impact và phạm vi duyệt

GitNexus trên checkout `smart-cattle` ở `8ca59c9a`. Kết quả cấp phương thức được dùng cho phép sửa.

| Điểm sửa | Risk | Caller hoặc luồng |
|---|---|---|
| `SubscriptionOrderRepository.insert`, `map` | HIGH | `insert` có 2 caller là đơn mua và nâng gói. `map` có 3 caller là tìm, replay và danh sách. Cả hai ảnh hưởng `prepareCheckout`. |
| `SubscriptionOrderService.prepare` | LOW | `SubscriptionOrderController.prepare` là caller trực tiếp. |
| `EntitlementResolver.resolve` | CRITICAL | 4 caller trực tiếp, 24 phụ thuộc. Gồm `EntitlementReadService`, `SubscriptionFeatureGuard`, `FarmSubscriptionAccessService` và `AiQuotaResolver`. |
| `EntitlementUsageRepository.count` | CRITICAL | 2 caller trực tiếp, 15 phụ thuộc. Nhánh đếm cũ được giữ và thêm truy vấn đếm theo chủ. |
| `SubscriptionFeatureGuard.requireIncrease` | CRITICAL | 3 caller trực tiếp, 22 phụ thuộc. Gồm nhập bò, đổi trạng thái tài khoản và hạn mức nhân viên. |
| `AiQuotaResolver.resolve` | CRITICAL | 2 caller trực tiếp, 11 phụ thuộc. Luồng đọc mức dùng, gửi yêu cầu và preview. |
| `AiUsageService.admit` | HIGH | 4 caller trực tiếp, 17 phụ thuộc. Gồm Trợ lý AI, nháp AI, preview chẩn đoán và quét khi nhập bò. |
| `AiUsageRepository` | LOW | 3 phụ thuộc trực tiếp gồm `AiResultEvidenceReader`, `AiUsageRecoveryService` và `AiUsageService`. |
| `SubscriptionWorkerCapacity.requireIncrease` | CRITICAL | 6 caller trực tiếp, 18 phụ thuộc. Gồm luồng cấp lời mời, nhận lời mời, kích hoạt và cấp lại chỗ nhân viên. |
| `FarmCreationService.create`, `EntitlementReadService.get`, `AiUsageReadService.get` | LOW | Các controller gọi trực tiếp. Đọc mức dùng AI còn qua `EntitlementReadService`. |
| `ExistingWorkerInvitationService.issue`, `FarmWorkerInvitationService.replacePending` | LOW | Controller lời mời, resend và rotate code. Chỉ thêm truyền ID nhân viên đã xác định. |
| `AiMonthlyPolicyIntegrationTest.v75UpgradePreservesSnapshotsAndChecksums`, `CommercialPlanPolicyIntegrationTest.capacityAcceptsTheBoundaryRejectsOverageAndExcludesOwner` | UNKNOWN | Không có cạnh upstream trong GitNexus. Tìm theo tên lớp và phương thức cho thấy chỉ JUnit gọi. |
| `PlanPolicyAdminIntegrationTest` | UNKNOWN | Không có cạnh upstream. Tìm tên lớp trong source chỉ thấy khai báo test và một comment tham chiếu fixture v1. |

Chủ dự án duyệt các điểm HIGH/CRITICAL với điều kiện giữ chữ ký, giữ hành vi khi chưa có kỳ theo chủ và chạy hồi quy. Phạm vi AI và lời mời được duyệt riêng cho phần đếm và giữ lượt. Kết quả UNKNOWN trên hai DTO đơn mua, lớp `AiQuotaResolver` và enum `Capacity` đã đối chiếu bằng tham chiếu constructor và caller theo tên. Kiểm tra chỉ đọc trước khi làm xác nhận dev ở V255 và cả 3 trại đều có một chủ ACTIVE.

## File đổi

| Nhóm | File |
|---|---|
| DB và seed | `V256__owner_plan_terms.sql`, [seed-dev-owner-terms.sql](../../../infrastructure/postgres/seed-dev-owner-terms.sql) |
| Kỳ theo chủ và đơn | `OwnerPlanTermRepository.java`, `PrepareSubscriptionOrderRequest.java`, `SubscriptionOrderDto.java`, `SubscriptionOrderRepository.java`, `SubscriptionOrderService.java` |
| Resolver và hạn mức | `FarmOwnerLookup.java`, `EntitlementResolver.java`, `EntitlementDtos.java`, `EntitlementReadService.java`, `EntitlementUsageRepository.java`, `SubscriptionFeatureGuard.java` |
| Tạo trại và nhân viên | `FarmCapacity.java`, `FarmCreationService.java`, `WorkerCapacity.java`, `SubscriptionWorkerCapacity.java`, `ExistingWorkerInvitationService.java`, `FarmWorkerInvitationService.java` |
| Quỹ AI | `AiQuotaResolver.java`, `AiUsageRepository.java`, `AiUsageReadService.java`, `AiUsageService.java` |
| Test | `LegacyFarmEntitlementCompatibilityIntegrationTest.java`, `OwnerPlanTermIntegrationTest.java`, `OwnerEntitlementResolutionIntegrationTest.java`, `OwnerUsageIntegrationTest.java`, `OwnerFarmCapacityIntegrationTest.java`, `OwnerWorkerInvitationIntegrationTest.java` |
| Hồi quy theo duyệt | `AiMonthlyPolicyIntegrationTest.java`, `CommercialPlanPolicyIntegrationTest.java`, `PlanPolicyAdminIntegrationTest.java` |
| Bàn giao | [goi-giao-tiep.md](goi-giao-tiep.md) |

Chủ dự án đã duyệt hai chỉnh sửa test sau khi tái hiện lỗi. Test V75 thêm hai giá trị `null` vào bản kỳ vọng rồi vẫn so toàn bộ đơn, snapshot và checksum như trước. Test hạn mức v1/v2 liệt kê rõ `ACTIVE_CATTLE` và `WORKER_SEATS` cùng comment giải thích vì sao `FARMS` thuộc kỳ theo chủ. Test HTTP mới gửi policy v3 Tiêu chuẩn 200 con có `farms` đến API legacy và kiểm phản hồi 400, audit cùng revision.

## Kiểm tra

Maven Java 25 offline, PostgreSQL `smartcattle_test` tại `127.0.0.1:55432`, `APP_AI_ENABLED=false` và Redis test 6380.

| Mốc | Kết quả |
|---|---|
| Hồi quy trước khi sửa resolver | 27/27 ca, gồm fixture kỳ theo trại, Free, ranh giới hết hạn, chặn vượt hạn mức và các test guard/quota/renewal cũ. |
| Task 4 trước và sau triển khai | Đỏ vì thiếu repository. Sau V256 và đọc/ghi metadata, 12/12 ca với hồi quy legacy và renewal. |
| Task 5 trước sửa resolver | 2/4 ca đỏ vì kỳ theo chủ chưa áp dụng cho cả hai trại và trại hai chủ chưa bị từ chối. |
| Task 6 trước cài | Đỏ vì thiếu API đếm theo chủ và guard hạn mức mới. |
| Nhóm tập trung G1 | 49/49 ca. Gồm POST tạo trại, POST lời mời cùng chủ, quỹ AI legacy theo trại, quỹ chung và race hai trại tranh lượt cuối, cùng kiểm tra kiến trúc. |
| Seed trên schema `owner_term_verify` | Kiểm thủ công hai lượt trong giao dịch rollback. Lượt đầu tạo 2 kỳ và 2 trại của `demo.standard`. Lượt hai thêm 0. Sau đó `OwnerPlanTermIntegrationTest` qua 5/5 ca, gồm `plansSeedIsIdempotent`. |
| Hồi quy rộng trước khi ngắt | 45 lớp có kết quả, 425/429 ca đạt. Một ca V75 thấy hai cột V256 mới mang giá trị `null`. Ba ca policy legacy lặp thêm giá trị `FARMS` của enum và đòi giới hạn trại ở policy v1/v2. |
| Tái hiện lỗi riêng | Cùng bốn lỗi ở đúng assertion. Test V75 cho thấy các giá trị cũ của đơn vẫn trùng nhau. Policy legacy không có limit trại. Giới hạn theo kỳ v3 có test HTTP riêng. |
| Lượt hồi quy tiếp tục | Maven chạy 703 ca. Có 699 ca đạt và 4 ca OpenAPI thiếu file trong runner. Kết quả sau khi bổ sung file ở dòng OpenAPI nâng gói. |
| Lớp kiểm chế độ thực thi khai báo khác tên file | 49/49 ca trên 5 lớp `AiEntitlementObserveIntegrationTest`, `AiEntitlementOffIntegrationTest`, `AiUsageRolloutOffIntegrationTest`, `FarmLifecycleEnforceAdmissionIntegrationTest`, `FarmLifecycleObserveAdmissionIntegrationTest`. |
| AI workload và quota BYOK | 4/4 ca với Redis test 16379. Gồm hai mức tải HTTP của `AiFarmWorkloadIntegrationTest` và hai ca `AiByokPreDispatchQuotaIntegrationTest`. |
| OpenAPI nâng gói | Lượt tiếp tục thiếu mount `docs/api`, làm cả 4 ca đỏ. Chạy lại với các file OpenAPI có sẵn cho kết quả 3/4. Ca `oldOrderRequestRemainsThreeOperationsButResponsesDescribeCreditAppliedHistory` đòi danh sách trường khớp chính xác record và báo thiếu `ownerUserId`, `herdSize` trong schema `Order`. |
| Chạy lại sau khi duyệt test | 41/41 ca trên 6 lớp. V75 đạt 8/8, policy thương mại đạt 15/15 và API policy admin đạt 10/10. Codec v1/v2, codec v3 và giới hạn trại qua HTTP đạt 8/8 ca còn lại. |
| Tổng hợp lần chạy mới nhất theo lớp | 1.186/1.187 ca đạt, 126 lớp, 0 lỗi thực thi và 0 ca bỏ qua. Còn một ca hợp đồng đơn ở mục #8. |

```sh
mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  -Dspring.flyway.default-schema=g1_regression_verify \
  -Dspring.jpa.properties.hibernate.default_schema=g1_regression_verify \
  -Dspring.datasource.hikari.schema=g1_regression_verify \
  -Dspring.test.context.cache.maxSize=4 \
  '-Dtest=**/subscription/**/*Test,*Subscription*Test,*Entitlement*Test,*AiUsage*Test,*WorkerInvitation*Test,*FarmCreation*Test,*FarmCapacity*Test,BackendArchitectureTest'
```

Lượt tiếp tục dùng cùng cờ Maven và schema với danh sách lớp còn thiếu thay cho mẫu `-Dtest` trên. Runner tạm dùng cùng nguồn code và gắn các thư mục dữ liệu test ở chế độ chỉ đọc.

```sh
mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  '-Dtest=AiMonthlyPolicyIntegrationTest#v75UpgradePreservesSnapshotsAndChecksums,CommercialPlanPolicyIntegrationTest#capacityAcceptsTheBoundaryRejectsOverageAndExcludesOwner,OwnerPlanTermIntegrationTest'

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository \
  dependency:properties surefire:test -Dfarm.workload.enabled=true \
  -Dspring.flyway.default-schema=g1_probe_verify \
  -Dspring.jpa.properties.hibernate.default_schema=g1_probe_verify \
  -Dspring.datasource.hikari.schema=g1_probe_verify \
  -Dtest=AiFarmWorkloadIntegrationTest,AiByokPreDispatchQuotaIntegrationTest

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository \
  dependency:properties surefire:test -Dtest=SubscriptionUpgradeOpenApiContractTest

mvn -o -B -ntp -Dmaven.repo.local=/tmp/maven-repository test \
  -Dspring.flyway.default-schema=g1_approved_test_verify \
  -Dspring.jpa.properties.hibernate.default_schema=g1_approved_test_verify \
  -Dspring.datasource.hikari.schema=g1_approved_test_verify \
  '-Dtest=AiMonthlyPolicyIntegrationTest,CommercialPlanPolicyIntegrationTest,PlanPolicyAdminIntegrationTest,LegacyPlanPolicyCodecIntegrationTest,OwnerPlanPolicyCodecTest,OwnerFarmCapacityIntegrationTest'
```

`git diff --check` đạt. Sau khi chỉnh test, `node .gitnexus/run.cjs detect-changes --scope all --repo . --limit 2000` báo 104 file, 440 symbol, 93 luồng và risk tổng hợp `critical` cho checkout chung, gồm phần G2a và thay đổi của các luồng khác ngoài G1.

## Bàn giao còn lại

- **Task 4b.** Dev đã được reset sau khi chủ dự án duyệt. Kết quả nạp seed, Flyway V256 và API dev :8090 nằm trong [báo cáo G2b](2026-12-08-goi-be-g2b-report.md).
- **Gói Free cho tài khoản mới.** Seed v3 dùng `OWNER_BASIC` cho tài khoản demo. Resolver tiếp tục đọc Free theo `is_default=true`, `ACTIVE`, giá 0 khi rơi vào nhánh cũ. G1 chưa tự cấp kỳ v3 khi đăng ký. Đề xuất chốt `defaultPlan` và lấy số con miễn phí từ `formula.freeCows` cho luồng cấp kỳ mới. Chi tiết ở mục #6 trong `goi-giao-tiep.md`.
- **Schema cho FE.** Mục #8 trong `goi-giao-tiep.md` chờ xác nhận về snapshot v3 trên GET quyền gói và metadata tùy chọn của đơn. Ca OpenAPI đối chiếu đơn còn đỏ do schema cũ thiếu hai trường mới. Cần chủ dự án sửa hợp đồng phần thanh toán sau khi chốt với FE. Các file hợp đồng giữ nguyên trong lượt G1.
- **Cần chủ dự án sửa khi làm Task 8.** `PaymentSettlementRepository.lockForApply` cần đọc metadata chủ/herd size của đơn. `PaymentSettlementService.apply` có thể nhận diện đơn theo chủ từ metadata rồi ghi kỳ qua `OwnerPlanTermRepository` trong cùng transaction quyết toán. Đường dispatch cũ ở `SubscriptionOrderRepository.requireExplicitPolicyForDispatch` vẫn yêu cầu schema 2 cho đơn theo trại. Đường kích hoạt/trả trạng thái khi tạo thêm trại của tài khoản đã có gói cần được chốt cùng luồng mua mới. API tạo trại hiện trả `FREE` hoặc `PENDING_PAYMENT`.
