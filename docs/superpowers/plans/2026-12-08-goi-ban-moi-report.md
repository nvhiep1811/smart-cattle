# #19 · Bản gói theo tài khoản chủ

## Backend

- Quyền bò, nhân viên, AI, FCR và lời lỗ đọc snapshot v3 của kỳ theo chủ. Resolver dùng kỳ ân hạn trong 168 giờ sau hạn, sau đó lấy Free theo công thức mặc định. Lịch chưa dùng hết hiệu lực theo kỳ trả phí. Thống kê nền tảng đọc kỳ theo chủ và doanh thu định kỳ tính một lần cho mỗi tài khoản.
- Đăng ký cấp một kỳ Free trong transaction xác nhận. Chủ đã có tài khoản có thể tạo trại trong hạn mức. Trại và membership được kích hoạt khi transaction thành công. Cùng một suất cuối chỉ một request tranh được. Chạm giới hạn trả 409 `FARM_LIMIT_REACHED` kèm `{limit,planName}`.
- Gỡ các API mua, hẹn đổi và huỷ gói theo trại, active subscription, thao tác nâng gói cũ `UPGRADE`, đường xử lý tín dụng nâng gói, rà soát legacy, nhắc hạn theo trại, `/account/onboarding`, API quản trị policy theo trại và `PATCH /admin/service-plans/{id}/price`. Tạo nháp gói và sửa công thức dùng các API gói hiện tại.
- Giữ đơn `PURCHASE`, `RENEW`, `CHANGE` qua `/farms/{farmId}/subscription/orders*`, webhook/return, lịch sử trả tiền, đối soát thường và biên lai. Đơn cũ đã có sự kiện thanh toán tiếp tục có bằng chứng nguồn và có thể đưa vào đối soát. Giữ các API tài khoản, đồng hồ entitlement theo trại và API hồ sơ đàn `/herd`.

## V262 và seed

- `V262__retire_farm_subscription_plans.sql` bỏ bảng gói theo trại, lịch đổi/huỷ và pha cutover. Giữ nguyên các migration trước. Giữ chứng cứ thanh toán, archive lịch sử lifecycle và các bảng tín dụng/báo giá có ràng buộc với kiểm toán tiền. Các trại cũ đang chờ kích hoạt được chuyển sang SUSPENDED để giữ dữ liệu và trạng thái đóng quyền.
- Nạp lần lượt `seed-dev.sql`, `seed-dev-account.sql`, `seed-dev-barns.sql`, `seed-dev-support.sql` sau Flyway. Hai seed gói rời cũ được thay bằng seed tài khoản. Cơ bản có 50 bò, một trại và dữ liệu nghiệp vụ mẫu. Tiêu chuẩn có hạn mức 200 bò, hai trại và 350 ngày. Grace hết hạn hai ngày. Over-limit hết hạn tám ngày, có 51 bò và đang dùng Free.
- Kiểm PostgreSQL test bằng Flyway V262 và nạp lặp hai lần ổn định. Đã kiểm audit, thống kê không nhân doanh thu khi chủ có hai trại, và các fixture dữ liệu demo.

## Impact

- GitNexus CRITICAL ở `EntitlementResolver.resolve` (entitlements API, feature guard, truy cập trại và quota AI) và `SubscriptionFeatureGuard.requireCapability` (AI Agent, proposal, execute/confirm và kiểm nguồn quyền). Các điểm dùng quỹ và đặt quota dùng cùng owner snapshot.
- `DefaultSubscriptionRepository.enroll` HIGH (tạo trại và xác nhận đăng ký), `PaymentSettlementService.apply` và các điểm khoá/dispatch HIGH hoặc CRITICAL (PayOS, checkout, đối soát và recovery). Vùng ảnh hưởng này thuộc phạm vi #19 đã duyệt.
- Các repository catalog/admin và phần chiếu platform có caller trực tiếp là service/controller tương ứng. Các điểm UNKNOWN được so với Spring MVC mapping, bean injection, repo SQL và test callers. OpenAPI Core HIGH cấp tệp, các tham chiếu trực tiếp là tài liệu.


| Symbol | Risk | Caller trực tiếp và luồng |
| --- | --- | --- |
| `EntitlementResolver.resolve` | CRITICAL | 4 caller và 3 luồng. Đọc entitlement, quyền AI và resolver truy cập trại. |
| `SubscriptionFeatureGuard.requireCapability` | CRITICAL | 7 caller và 1 luồng, gồm execute/confirm và tạo đề xuất AI. |
| `FarmSubscriptionAccessService.resolve/writeDenial` | CRITICAL | Hai caller trực tiếp mỗi hàm và lần lượt 31/33 luồng. Đi qua đọc hồ sơ quyền và admission cho lệnh ghi của trại. |
| `Farm`, `DefaultSubscriptionRepository.enroll` | CRITICAL / HIGH | Lần lượt 22/2 caller và 3/2 luồng. Gồm tenant access, DTO, tạo trại và xác nhận đăng ký. |
| `PaymentSettlementService.accept/apply`, `PaymentSettlementRepository.lockForApply` | CRITICAL | 3, 4 và 2 caller được graph ghi nhận. Webhook, lookup/recovery, đối soát và retry. |
| `OwnerPurchaseService.prepareOrder`, `SubscriptionOrderRepository.find/hasUnresolved/insert` | HIGH | Gồm prepare, gia hạn, checkout, huỷ, reconcile và đọc đơn. Ba hàm repository ảnh hưởng lần lượt 1, 2 và 2 luồng. |
| `AiUsageService` và hàm `resolve` private | MEDIUM / UNKNOWN | Class có 9 caller gồm Trợ lý AI, đề xuất, chẩn đoán và nhập đàn. Đối chiếu văn bản cho thấy `resolve` chỉ gọi trong `admit` trước và sau khóa quỹ. |
| `openapi-core-v1.yaml` | HIGH | 18 tài liệu phụ thuộc trực tiếp, graph không gắn execution flow cho tệp. |


## Hợp đồng FE

Chi tiết payload, mã lỗi và danh sách đường bỏ nằm ở [mục #19 trong bàn giao FE](goi-giao-tiep.md). Backend giữ các đơn theo đường dẫn trại để chọn ngữ cảnh và xác thực quyền sở hữu. `GET /account/capabilities` mới trả hai cờ boolean từ snapshot đang hiệu lực. API tạo trại trả 201 ngay khi tạo và kiểm đủ hạn mức trong cùng transaction. Quyền lợi Free được cấp lúc xác nhận cả tài khoản chưa có trại.

`openapi-typescript docs/api/openapi-core-v1.yaml -o /tmp/goi19/core-types.ts` và `tsc --noEmit --skipLibCheck /tmp/goi19/core-types.ts` đều thành công. Type sinh vào thư mục tạm, để FE cập nhật tệp type của web sau khi review.

## Kiểm thử trên PostgreSQL test

Dùng PostgreSQL `127.0.0.1:55432`, schema riêng cho từng nhóm và Redis test. Hồi quy đi qua API, transaction và Flyway thực. PayOS được mô phỏng trong test. Không gọi nhà cung cấp thật khi kiểm thử.

- RED trước khi sửa: `-Dtest=ServicePlanCatalogIntegrationTest,PlanFormulaAdminIntegrationTest,OwnerEntitlementResolutionIntegrationTest` có ba lỗi mong đợi ở catalog legacy, nháp có giá và quyền Free v3. `OwnerAccountOverviewIntegrationTest#capabilitiesFollowAccountSnapshotAndRequireTheOwner` trả 404 trước khi thêm endpoint. Ca tạo trại và cấp Free cũng đỏ trên backend cũ.
- GREEN cho catalog, công thức, quyền admin được thu hồi, snapshot theo chủ, overview/capabilities và kiểm kiến trúc bằng `-Dtest=ServicePlanCatalogIntegrationTest,PlanFormulaAdminIntegrationTest,ServicePlanAuthorityRevocationIntegrationTest,OwnerEntitlementResolutionIntegrationTest,OwnerAccountOverviewIntegrationTest,BackendArchitectureTest` đạt 48 ca. Lần chạy này dừng với mã 137 khi sang ca OpenAPI. Tách ca OpenAPI và giảm số lần đọc lại cùng một YAML để giữ nguyên kiểm tra liên kết và khoá trùng. Maven `-Dtest=OpenApiReferenceIntegrityTest dependency:properties surefire:test` đạt 1/1, trong 0,9 giây.
- 299 ca theo lần chạy mới nhất (227 ca gói/thanh toán, 70 ca giới hạn body và 2 ca cấu hình email). Chạy `-Dtest=OwnerPurchaseSettlementIntegrationTest,OwnerRenewalSettlementIntegrationTest,OwnerPlanChangeSettlementIntegrationTest,PaymentSettlementIntegrationTest,PaymentDispatchIntegrationTest,PaymentRecoveryIntegrationTest,…` theo nhóm. Tính kết quả mới nhất của các ca kiểm phục hồi, cạnh tranh đặt đơn, sự kiện lặp, đối soát, hoàn tiền, và bảo toàn bằng chứng đơn cũ.
- 22/22 ca `ServicePlanLifecycleIntegrationTest,ServicePlanRenameIntegrationTest,ServicePlanAdminIntegrationTest`. 41/41 ca seed, kỳ theo chủ và bảng thống kê đã chạy, gồm chạy lại seed lần thứ hai và so dấu vết dữ liệu.
- Nhóm tạo trại, đăng ký và bảo vệ quyền có 80/80 ca khi lấy lượt chạy mới nhất của từng lớp. Nhóm tiếp theo 45/45 gồm kiểm OpenAPI onboarding, quỹ theo chủ, lời mời nhân viên, cô lập phiên và quyền ghi của nhân viên. Bốn ca OpenAPI onboarding xuất hiện ở cả hai nhóm.
- 114/114 ca quyền trại trên ba mode OFF/OBSERVE/ENFORCE, AI và nhân viên. Gồm `FarmLifecycle*AdmissionIntegrationTest` (57/57), `FarmAgentLifecycleIntegrationTest`, `AiLifecycleAdmissionIntegrationTest`, `WorkerEntitlementIntegrationTest`, lời mời tranh đồng thời và vị trí trại.
- 13/13 ca `EntitlementReadIntegrationTest,EntitlementObserveIntegrationTest`. Kiểm tổng hợp nhân viên theo người qua hai trại, snapshot trả phí sau khi sửa catalog, BOLA, và OBSERVE đếm đúng một lần cho yêu cầu thêm bò vượt mức.
- 85/85 ca khi chạy `-Dtest=PlanPurchaseQuoteIntegrationTest,AiUsageApiIntegrationTest,AiUsageAdmissionIntegrationTest,AiUsageAdmissionClockIntegrationTest,AiUsageRollout*IntegrationTest,SubscriptionFeatureGuardTest,AiQuotaResolverTest`. Kiểm ranh giới tháng UTC và hết ân hạn trong lúc chờ khoá, dự trữ quỹ chung và đi qua HTTP trên ba mode.
- Lỗi phát hiện trong hồi quy bổ sung: khi cả kỳ đang hiệu lực và công thức Free hợp lệ đều thiếu, `OBSERVE` trả lỗi trước khi ghi chỉ số. Sau khi cập nhật fixture sang v3, `AiUsageBoundaryIntegrationTest#unavailableCommercialPolicyIsObservedOnlyOncePerAdmission` đỏ với `SUBSCRIPTION_POLICY_UNAVAILABLE`. Bản sửa để cơ chế mode hiện tại quyết định từ cùng kết quả không có policy. Sau sửa, `-Dtest=AiUsageBoundaryIntegrationTest,AiUsageAdmissionIntegrationTest#quotaZeroAndMissingPolicyAreNotUnlimitedUnderEnforce` đạt 16/16, gồm OBSERVE đếm đúng một lần và ENFORCE vẫn từ chối.
- 205/205 ca theo lượt chạy mới nhất của nhóm bổ sung lịch sử Flyway, codec, khoá, quota và retry. Lệnh gồm `-Dtest=**/domain/subscription/**/*Test,ServicePlanMigrationIntegrationTest,LegacyPlanPolicyCodecIntegrationTest,AiMonthlyPolicyIntegrationTest,SubscriptionObservationIntegrationTest,AiUsageRecoveryIntegrationTest,AiUsageConcurrencyIntegrationTest,AiUsageBoundaryIntegrationTest,AiGatewayQuotaIntegrationTest`. Lần đầu đạt 203/205. Hai ca boundary đã chạy lại xanh sau khi thay fixture v3 và sửa OBSERVE như trên.

- Nhóm cuối của subscription chạy 29 ca đạt. `AiFarmWorkloadIntegrationTest` là bài đo tải riêng, được bỏ qua mặc định vì cần Redis loopback cổng 16379 và cờ `farm.workload.enabled`.
- Hai ca mock lời mời nhân viên còn gọi overload cũ. Chuyển assertion sang `SubscriptionWorkerCapacity`, giữ kiểm thứ tự khoá, lưu audit và bổ sung so ID nhân viên. `-Dtest=FarmDiagnosisRemainingSqlExtractionFarmTest` đạt 7/7.
- Nhóm farm bổ sung đạt 63/63 theo kết quả cuối của 16 lớp. Bốn ca `MultiFarmIsolationIntegrationTest` ban đầu dùng Free một trại. Đổi fixture sang gói có hai suất rồi chạy lại đạt 4/4. Giữ các kiểm tra BOLA, sync, MCP, credential riêng từng trại và xác nhận hai trại cùng thấy quỹ AI của chủ mà không sao chép bản ghi sử dụng.


## Core dev và lệnh reset đã chạy

- Dựng image bằng `docker build -t docker-core-service:latest services/core-service`. Tạo container ứng viên từ cấu hình Core dev hiện có, bật `FARM_CREATION_ENABLED=true` và `ACCOUNT_ONBOARDING_ENABLED=true`, giữ cổng 8090. Dùng cấu hình container, không đọc `.env`.
- Chỉ thao tác trên Compose PostgreSQL dev `smartcattle-db` (127.0.0.1:5432). Dừng Core, ngắt kết nối tới `smartcattle_db`, chạy `ALTER DATABASE smartcattle_db RENAME TO smartcattle_dev_before_v262;` rồi `CREATE DATABASE smartcattle_db;`. Khởi động Core mới để Flyway chạy tới V262.
- Chạy bốn seed sau Flyway. Lệnh nạp dùng tài khoản của container DB và dừng ngay khi SQL có lỗi.

  ```sh
  for seed_file in seed-dev.sql seed-dev-account.sql seed-dev-barns.sql seed-dev-support.sql; do
    docker exec -i smartcattle-db sh -ec 'test "$POSTGRES_DB" = smartcattle_db &&
      exec psql -X -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
      < "infrastructure/postgres/$seed_file" || exit 1
  done
  ```

- Sau khi xác nhận readiness và seed, chạy `DROP DATABASE smartcattle_dev_before_v262;` trên cùng container dev. Flyway báo `262|t`. DB test cổng 55432 chỉ được dùng để chạy kiểm thử trong schema riêng.
- `GET /api/v1/service-plans` trên 8090 trả ba gói có công thức, đều mua được. Mốc catalog lần lượt Cơ bản 1 bò / 0 đ, Tiêu chuẩn 50 bò / 1.240.000 đ/năm, Chuyên nghiệp 50 bò / 2.240.000 đ/năm. `GET /api/v1/account/capabilities` trả 401 nếu chưa đăng nhập.
- Kiểm SQL trên dev xác nhận `demo.owner` Cơ bản 50/50 bò, 1 trại. `demo.standard` Tiêu chuẩn 200 bò hạn mức, 2 trại và còn 350 ngày. `demo.grace` hết hạn 2 ngày. `demo.overlimit` hết hạn 8 ngày, đã quay về Cơ bản và có 51 bò. Seed để trống lịch sử đơn. Bộ đếm PayOS bắt đầu từ Unix time mili giây để tránh trùng đơn cũ sau reset. Sau khi sửa OBSERVE, dựng lại image và chỉ thay container Core. Đã kiểm readiness, catalog và seed lần nữa trên chính DB V262.


## GitNexus trước bàn giao

`node .gitnexus/run.cjs detect-changes --scope all --repo . --limit 10000` báo CRITICAL trên toàn worktree gồm cả thay đổi có sẵn, 360 tệp, 2.836 symbol và 162 luồng. GitNexus giới hạn danh sách tên symbol dù đã tăng limit. Các nhóm bị ảnh hưởng được đối chiếu với bảng impact và kết quả hồi quy. `git diff --check` qua ở các đường dẫn backend, OpenAPI, runbook và seed.
