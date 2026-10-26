# Bằng chứng vòng đời nghiệp vụ Backend

> **Cập nhật 24/10/2026 — F01–F08 đã khắc phục và kiểm chứng.** Full Core cuối đạt
> 3.638 tests: 3.612 passed, 26 opt-in skipped, không failure/error; package và
> validator artifact đều đạt. Các checkpoint bên dưới vẫn giữ đúng snapshot đã chạy,
> không tự trở thành nghiệm thu FE/provider hoặc chứng nhận không còn lỗ hổng. Xem
> [bằng chứng khắc phục](../architecture/2026-10-24-backend-findings-remediation.md).
> Chưa stage/commit/push; manifest cũ phải được lọc lại để bao gồm các bản sửa.

Ngày rà: 23/10/2026. Baseline source nghiệp vụ: `40b421e`,
`refactor/backend-module-boundaries`; các thay đổi chuẩn bị tích hợp hiện nằm local.
Tài liệu này bổ sung [UC01–UC41](backend-uc-coverage-matrix.md), không thay thế
[OpenAPI](openapi-core-v1.yaml) hoặc [nghiệm thu FE/mobile](frontend-integration-acceptance.md).

## Cách đọc bằng chứng

- **SOURCE**: đã đối chiếu source/test; không có nghĩa vừa chạy lại.
- **FRESH**: có kết quả chạy mới của đúng lớp test trong danh sách cuối tài liệu.
- **BASELINE**: dùng checkpoint regression đã ghi tại
  [bàn giao module](backend-module-boundaries-handoff.md), không nhận là test mới.
- **PENDING**: chưa kiểm chứng tại UI/device/provider/deployment cần thiết.

Không suy số test, tên class hoặc một request thành bằng chứng mọi nhánh đã đạt.
Các test dùng MockMvc/service entrypoint và DB test không thay thế HTTP xuyên
Gateway, UI thật, provider thật, thử nghiệm lâm sàng hoặc chứng nhận bảo mật.

## Ma trận bất biến và khả năng phục hồi

Tên lớp là điểm tra cứu chính xác trong `services/core-service/src/test/java`.
Cột cuối ghi việc phải làm khi triển khai/tích hợp, không phải finding mặc định.

| ID / UC | Chuỗi nghiệp vụ và bất biến | Bằng chứng cụ thể hiện có | Ownership / phần cần kiểm tiếp |
|---|---|---|---|
| L01 / 19 | Đăng ký chờ email → xác minh → cấp owner/farm/default subscription/session; không cấp đầy đủ quyền trước xác minh | SOURCE/BASELINE: email handoff và registration/verification suites; [contract email](core-email-module-handoff.md) | Auth/Farm/Email; PENDING mở link trên web/mobile, gửi mail trong môi trường được chọn |
| L02 / 01,20–24 | Login/refresh/reset/logout/profile/passkey; đổi credential hoặc thu hồi phiên không để quyền cũ tiếp tục ghi | SOURCE/BASELINE: `RefreshRotationIntegrationTest`, auth hardening/profile authorization, `EmailSecurityNoticeIntegrationTest` | Auth/Email; PENDING browser passkey, refresh single-flight và xóa trạng thái client |
| L03 / 02,03,25 | Account → nhiều memberships → quyền từng farm; một lựa chọn farm không mở quyền farm khác, tắt membership không tắt account toàn cục | SOURCE: `MultiFarmIsolationIntegrationTest`, worker management/profile/concurrency và worker entitlement tests | Auth/Farm/Subscription; PENDING chuyển trại, cache/queue và invitation UI |
| L04 / 04,05,16,26 | Nhập bò → intake/expense/history → chuồng/đợt → điều chuyển; replay không nhân dữ liệu, capacity và tenant fence giữ khi cạnh tranh | SOURCE: `CattleLifecycleIntegrationTest` kiểm intake atomicity, concurrent capacity, worker price projection và movement/history | Cattle/Catalog/Operations; PENDING form nhập, chọn danh mục và refresh dữ liệu liên quan |
| L05 / 06,07,09,27,28 | Lịch → phân công → start/progress/complete/cancel; trạng thái thực thi không tự đổi lịch sử và làm trễ không tạo slot vô hạn | SOURCE: `WorkTaskLifecycleConcurrencyTest`, lifecycle/source/auth suites; feeding/care, health/vaccination và occupancy suites ở BASELINE | Operations; PENDING hai tab/thiết bị, conflict UI, legacy thiếu giờ và thực địa tiêm phòng |
| L06 / 08,12,39 | Sửa cân → ADG kế tiếp → list/history/report/export; export cũ là snapshot, export mới phải phản ánh correction | SOURCE: `GrowthCorrectionDerivedDataIntegrationTest.correctingWeightUpdatesListHistoryReportAndFreshExports`; `movingTimeChangesOldAndNewSuccessorsAndPreservesNegativeAdg` | Cattle/Reporting; PENDING correction form/version/reason, đồng bộ cache màn hình |
| L07 / 08,17,26 | Correction/feed/đợt nuôi → FCR; mất số cân biên không được bịa FCR, log thay đổi phải làm confirmation cũ stale | SOURCE: `GrowthCorrectionDerivedDataIntegrationTest.boundaryCorrectionChangesFcrAndMovingItMakesBoundaryMissing`; BASELINE `ExpenseFcrIntegrationTest` rollback và concurrent invalidation | Operations/Cattle/Reporting; PENDING đơn vị, thông báo thiếu dữ liệu và quyền worker |
| L08 / 12,17,39 | Đọc chi phí/doanh thu/tổng hợp → export: cùng phạm vi/kỳ, zero khác missing, không nhân tổng do join nhiều nguồn | SOURCE/BASELINE: `FinancialSummaryIntegrationTest.totalsUseIndependentSourcesAndPreserveExpenseScopes`, `emptyFarmHasZeroTotalsAndCannotReadOtherFarm`; scoped finance và export suites | Reporting/Operations/Sales; PENDING đối chiếu dashboard và file bằng cùng filter |
| L09 / 14,15,18 | Plan không giữ bò; preview không bán; confirm sale hoặc exit kết thúc đúng một lần, không bán một phần khi validation fail | SOURCE: `SaleTransactionIntegrationTest`, `CattleExitIntegrationTest`: replay, terminal race, audit rollback, post-terminal writes, cancelled plans | Sales/Cattle; PENDING confirm double-click/mất response, điều hướng và lịch sử sau kết thúc |
| L10 / 13 | Bootstrap snapshot → changes/push → ACK; correction không sửa snapshot đã mở, binding device không dùng chéo membership | SOURCE: `GrowthCorrectionDerivedDataIntegrationTest.sameIdUpsertKeepsOpenedSnapshotImmutableAndNewSnapshotFresh`, `MultiFarmIsolationIntegrationTest.sameMobileInstallationRequiresSeparateMembershipBoundSyncDevices`, `SyncScopeVersionIntegrationTest`; push/bootstrap/ACK suites BASELINE | Sync/Auth và từng domain producer; PENDING SQLite queue, restart, cursor expiry và mất quyền trên thiết bị |
| L11 / 10 | Preview/dispatch/quota → Save → history/private image; thu hồi quyền thắng lock phải chặn Save, request sau không được đọc ảnh | SOURCE: `DiagnosisSaveRevocationIntegrationTest`; image revocation, metered recovery và scope suites BASELINE | Diagnosis/Auth/Subscription/Vision; PENDING model holdout, UI chụp lại/warning, Gateway + R2 thật |
| L12 / 11 | Tra cứu/tư vấn → proposal → human approval → thực thi/replay; tool không tự approve, quyền hiện tại quyết định thực thi | SOURCE/BASELINE: shared proposal lifecycle, delegated approval concurrency, HumanApproval và MCP session/binding suites; [handoff](delegated-proposals-handoff.md) | BusinessTool/Agent/MCP và domain đích; PENDING host/browser session, CSRF/navigation và provider thật |
| L13 / 29 | Domain event → notification → inbox/preferences; người nhận đúng, replay không nhân event, mất quyền không mở resource cũ | SOURCE/BASELINE: owner/inbox/preference suites; ticket/work/proposal producer tests | Notifications và domain producer; PENDING badge, refresh, đọc/đánh dấu và deep link |
| L14 / 30,31 | Conversation/message retry → cùng resource/sequence; transaction fail không để orphan; attachment phải được phép đọc và đã qua trạng thái an toàn | SOURCE/BASELINE: `FarmChatTransactionIntegrationTest`, support conversation transaction, attachment binding race/recovery suites | Communication/Support/Attachment; PENDING upload/scan/download UI và trạng thái gửi lại |
| L15 / 32,33 | Ticket → bổ sung/tiếp nhận/phân loại/status/reply/close; version conflict không ghi audit/message thứ hai | SOURCE/BASELINE: `SupportTicketWorkflowTransactionIntegrationTest`: concurrent retry, close-vs-reply và rollback; ticket notifications/attachments | Support/Notifications/Attachment; PENDING màn admin và user, stale update và tải file private |
| L16 / 34–38 | Catalog/order → checkout → verified event → entitlement; mất webhook hoặc event lặp không mất nghĩa vụ/cấp hai lần; hủy cuối kỳ giữ quyền đã mua | SOURCE: `PaymentRecoveryIntegrationTest`, `PaymentSettlementIntegrationTest`, `SubscriptionCancellationIntegrationTest`; policy snapshot/timeline/capacity suites BASELINE | Subscription/Payment/Email; PENDING provider sandbox, catalog/policy thực và giao diện pending/unknown |
| L17 / 39–41 | Super Admin đọc aggregate/quản trị metadata/audit; không vượt tenant fence để xem tài chính tác nghiệp; export khớp filter | SOURCE/BASELINE: platform audit/farm revocation, regional report/export và role tests; [platform export](platform-regional-export.md) | Platform/Reporting; PENDING filter/export UI và operator recovery màn riêng |

## Khoảng trống đã phân loại

| Loại | Kết luận và hành động |
|---|---|
| Tài liệu bàn giao | Tracker UC còn trỏ checkpoint tháng 10 cũ. Bổ sung link tới baseline hiện tại và ma trận này; giữ kết quả lịch sử, không viết lại thành test mới. |
| Kiểm thử kết hợp | Đã có test liên domain thật cho correction → report/export/FCR/Sync và sale → lifecycle/history. Không thêm một bản sao chỉ để gọi là end-to-end. Chưa có bằng chứng một UI/device journey duy nhất đi toàn bộ vòng đời. |
| Chi tiết giao diện | 15 luồng ở checklist FE vẫn PENDING. Không tạo mock frontend để rồi tính là FE thật đã nghiệm thu. |
| Provider và production | Các fake/loopback chỉ kiểm logic ở ranh giới I/O. Live provider, holdout độc lập, catalog activation, backup schedule/alert/DR và safe retention là gate riêng. |
| Phạm vi phát triển | Không có yêu cầu thêm MQ, microservice, bệnh mới, tool mới hoặc quyền mới chỉ để lấp ma trận. Lỗi tái hiện mới có thể yêu cầu một lát sửa riêng. |

## Kiểm chứng mới của lượt này

Lượt chọn 13 lớp integration đã kết thúc BUILD SUCCESS: **166 test,
0 failure, 0 error, 0 skip**. Đây là lượt chọn theo rủi ro, không phải full Core.

| Lớp test FRESH | Test pass | Nhóm liên quan |
|---|---:|---|
| CattleExitIntegrationTest | 6 | L09 |
| CattleLifecycleIntegrationTest | 23 | L04, L09 |
| GrowthCorrectionConcurrencyIntegrationTest | 5 | L06, L09 |
| GrowthCorrectionDerivedDataIntegrationTest | 4 | L06, L07, L10 |
| DiagnosisSaveRevocationIntegrationTest | 11 | L11 |
| EmailSecurityNoticeIntegrationTest | 6 | L02 |
| MultiFarmIsolationIntegrationTest | 4 | L03, L10, L12 |
| WorkTaskLifecycleConcurrencyTest | 5 | L05 |
| SaleTransactionIntegrationTest | 18 | L09 |
| PaymentRecoveryIntegrationTest | 11 | L16 |
| PaymentSettlementIntegrationTest | 50 | L16 |
| SubscriptionCancellationIntegrationTest | 20 | L16 |
| SyncScopeVersionIntegrationTest | 3 | L10 |

Chỉ dùng PostgreSQL `smartcattle_test` tại 15432 và Redis test 16379/DB15.
Config lấy từ defaults đã bỏ dotenv imports; credential DB test chỉ giữ trong
bộ nhớ. Email/payment/LLM/R2 thật bị tắt hoặc thay bằng fixture ở ranh giới I/O.

Không gắn nhãn FRESH cho các lớp chỉ được đọc hoặc có trong regression cũ;
FRESH của một nhóm chỉ bao phủ đúng assertions của các lớp được liệt kê.
Không cộng 166 ca này vào số full regression vì chúng chồng lặp.
Raw log/XML là bằng chứng local, không phải tài liệu gửi FE hoặc nơi lưu credential.

Kết luận riêng lượt chọn 166 test: chưa tái hiện lỗi trong các assertions đã
chạy; không sửa production code hoặc tạo test trùng để tăng số lượng.
Kết quả này không chứng minh đã có mọi chức năng đi kèm cần cho sử dụng thật.
Lượt rà độc lập với đặc tả bên dưới đã xác định thêm khoảng trống; vì vậy không
dùng kết quả xanh này để chốt toàn bộ BE hoặc đóng gate bàn giao.

Để lặp lại toàn bộ baseline trên clean checkout và dịch vụ test riêng, dùng
`python tools/ci/backend_gates.py core --isolated-services`; port mặc định 55432,
có thể chọn `--postgres-port 15432`. Nếu dùng credential test local riêng, đọc
help cho `--test-credentials-from-env`, không đưa mật khẩu vào command line.
Runner giữ nguyên guard không nạp dotenv và không cho trỏ vào database dev.

## Rà theo nhu cầu sử dụng, không chỉ theo UC

Phạm vi là backend hiện có: tài khoản/farm/nhân viên; danh mục/bò/cân;
lịch/công việc/chăm sóc/điều trị/tiêm phòng; chi phí/xuất bán/báo cáo;
Sync; chat/support/notification/attachment; Vision/Agent/proposal/MCP;
gói dịch vụ/thanh toán và vận hành. Câu hỏi kiểm tra là: người dùng có bắt đầu,
tìm lại, tiếp tục, sửa sai, kết thúc và phục hồi được một luồng hay không?
Đây là rà theo rủi ro với source, contract và test, không phải khẳng định đã
đọc từng dòng mọi file, chạy mọi journey hoặc chứng nhận không còn lỗ hổng.

### Khoảng trống xác nhận tại baseline trước triển khai

Các điểm sau có sẵn tại baseline `40b421e`, **không phải regression do bảy file
chuẩn bị bàn giao gây ra**. Bảng giữ kết luận của lượt review ban đầu;
đã duyệt triển khai sau đó, xem checkpoint bổ sung phía cuối và
[contract/bàn giao mới](clinical-record-lifecycle-handoff.md) để biết trạng thái hiện tại.

| ID / ưu tiên | Tình huống và khoảng trống | Bằng chứng | Hướng xử lý đề xuất |
|---|---|---|---|
| B01 / ưu tiên cao | Owner đóng trình duyệt, đổi thiết bị hoặc mất local state sau khi chuẩn bị checkout. Nếu mất cả order ID và idempotency key, client không thể tìm lại đơn đang dở; prepare bằng key mới bị 409 khi còn unresolved order. | `SubscriptionOrderController` chỉ có POST collection và GET theo ID; `SubscriptionOrderService.prepare` dòng 44–52 chỉ replay theo key cũ rồi chặn unresolved order. `ActiveSubscriptionDto`/`SubscriptionLifecycleDto` không trả đơn chưa thanh toán. Checkout/reconcile đều cần order ID. | Bổ sung danh sách/tìm đơn đang dở theo farm cho Owner, phân trang và kiểm quyền hiện tại; cho phép đọc lại checkout hiện có qua coordinator. Không bỏ guard chống mua trùng, không tự hủy đơn unknown/đã có dấu hiệu trả tiền. Test mất ID/key, cross-tenant, stale/terminal và provider timeout. |
| B02 / ưu tiên vừa | Dữ liệu hội thoại Agent tồn tại trên server nhưng thiết bị mới không biết ID để mở lịch sử. | `AgentConversationController` dòng 28–48 chỉ create, get theo ID và send. Repository tạo UUID ngẫu nhiên, get bắt buộc farm + creator + ID. Không có list/latest/recovery qua Sync; danh sách delegated proposals không bao phủ các hội thoại chỉ đọc/tư vấn. | Bổ sung list phân trang theo actor + farm, thứ tự ổn định; không gọi LLM hoặc tính quota khi đọc. Không trả nội dung nhạy cảm qua preview/title; giữ kiểm quyền nguồn khi mở message. Test khác người cùng farm, khác farm, mất quyền và quota hết. |
| B03 / ưu tiên vừa, cần chốt semantics | Có thể lưu treatment với `endedAt`/`result` chưa có nhưng không có bước bổ sung kết thúc/kết quả vào cùng hồ sơ sau đó. Tạo lại treatment không phải là cập nhật: có thể sinh thêm chi phí nguồn. | `HealthDtos.TreatmentRequest` dòng 27–31 cho phép hai field null. `HealthController` dòng 29–34 và `HealthService` dòng 52–85 chỉ create/read; create gọi `SourceExpenseService.treatment`. | Chốt treatment là một lần ghi nhận đã hoàn thành hay hồ sơ có vòng đời. Đề xuất cho bổ sung kết thúc/kết quả có version/reason/audit; không tạo khoản chi mới, không sửa ngầm snapshot thuốc hoặc số lượng. Nếu cần liệu trình nhiều lần dùng thuốc, thiết kế thực thể/liên kết riêng, không giả định đang có. |
| B04 / cần quyết định nghiệp vụ trước khi sửa | Nhập nhầm actual chăm sóc, triệu chứng, điều trị hoặc tiêm phòng chưa có cơ chế đính chính/void chung. Care actual hoàn tất lịch; vaccination actual hoàn tất target. Không thể sửa bằng cách POST lại hoặc PATCH danh mục. | `CareService.createRecord`, `HealthService.createHealth/createTreatment`, `VaccinationService.createRecord` và các controller tương ứng chỉ create/read actual. `VaccinationAmendmentService` sửa cohort/material/review, không thay đổi nội dung clinical record; CANCEL session không đảo kết quả đã ghi. Chi phí nguồn không cho sửa bằng `ExpenseService.patch/voidExpense`. | Đề xuất đính chính có truy vết/void có lý do, giữ bản gốc; chốt ai được làm, field nào đổi và ảnh hưởng đến lịch/target/chi phí/báo cáo/Sync/review. Không thêm DELETE hoặc mở lại terminal state tùy ý. Kết thúc điều trị B03 và sửa sai B04 là hai hành vi khác nhau. |

Điểm vào source:

- [Order controller](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/controller/SubscriptionOrderController.java),
  [order service](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/service/SubscriptionOrderService.java),
  [order contract](openapi-subscription-orders-v1.yaml).
- [Agent controller](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/agent/dialogue/AgentConversationController.java),
  [repository](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/agent/dialogue/AgentConversationRepository.java).
- [Health controller](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/health/HealthController.java),
  [DTO](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/health/HealthDtos.java),
  [service](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/health/HealthService.java).
- [Care actual](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/care/CareService.java),
  [vaccination actual](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/vaccination/VaccinationService.java),
  [verification amendment](../../services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/vaccination/verification/VaccinationAmendmentService.java).

### Đã có luồng đi kèm; không mở rộng tùy tiện

| Nhóm | Kết quả đối chiếu / giới hạn |
|---|---|
| Xác thực | Có đổi/quên/đặt lại mật khẩu, refresh rotation, logout/logout-all; passkey đăng ký/đăng nhập/list/xóa và reauthentication. Không có tình trạng chỉ login/register rồi thiếu password recovery như ví dụ lo ngại. |
| Đăng ký/nhân viên | Có verification/resend/expiry/cleanup; invitation accept/resend/expiry, disabled membership và kiểm lại quota. Không quay lại cấp mật khẩu mặc định hoặc tự gắn email đã tồn tại. |
| Dữ liệu và công việc | Có catalog status thay hard-delete, cattle movement/exit/history, sửa cân có truy vết, feed void, manual expense sửa/void, task cancel và legacy thiếu giờ. Không suy từ các luồng đó rằng mọi clinical actual đều đã sửa/void được. |
| Chat/support/file | Có list/read/history/replay; ticket accept/reopen từ trạng thái được phép; attachment intent/upload/status/cancel/recovery/private download. Chưa có quản trị thành viên/đổi tên/rời nhóm chat; đây là mở rộng sản phẩm cần chốt riêng, không phải lỗi BOLA chỉ vì không có CRUD. |
| AI/MCP | Có private diagnosis history/image; usage replay/recovery; proposal approval/reject, delegated withdraw; OAuth consent/revoke và BYOK key delete. Không cần biến mọi thao tác thành tool hoặc cho MCP tự approve để gọi là đầy đủ. B02 vẫn tồn tại dù get-by-ID hoạt động. |
| Thanh toán | Có verified webhook, reconciliation/recovery/operator retry, snapshot entitlement và hủy cuối kỳ. Chúng không thay thế khả năng Owner tự tìm lại pending order ở B01. Hủy gói không đồng nghĩa hủy checkout/refund. |
| Giao dịch đã chốt | Sale/exit immutable bảo vệ lịch sử và chronology. Chưa có reversal nghiệp vụ; không tự thêm vì có thể ảnh hưởng trạng thái bò, doanh thu và sự kiện về sau. Cần quyết định riêng nếu muốn hỗ trợ sửa giao dịch đã xác nhận. |
| Vận hành/triển khai | Có backup/restore tooling và bằng chứng fixture; production activation/DR/safe remote retention vẫn có gate riêng. FE/mobile/provider thật và Vision holdout không biến thành PASS từ test BE. |

Chưa chọn các tính năng như MQ, microservices, social login, sửa email, xóa tài
khoản hoặc chuyển Owner làm điều kiện mặc định cho đợt này. Nếu bổ sung, phải
chốt capability/policy tương ứng; không được đánh đồng tất cả với lỗi kỹ thuật.

Reviewer độc lập đã được khởi chạy nhưng dừng do usage limit, không trả findings;
không ghi nhận là một vòng independent review đạt. Kết luận source ở trên do
main agent đối chiếu trực tiếp. Không gửi source, credential hoặc `.env` sang
dịch vụ review bên ngoài.

### Lượt regression bổ sung sau khi mở rộng câu hỏi review

Chạy mới ngày 23/10, kết thúc `20:34:31 +07:00`: **93 test / 11 lớp,
0 failure, 0 error, 0 skip; BUILD SUCCESS**. Vẫn chỉ PostgreSQL test 15432,
Redis test 16379/DB15; provider là fixture hoặc bị tắt. Không nạp `.env`.

| Lớp test chạy mới | Số test đạt |
|---|---:|
| AuthHardeningTest | 13 |
| AuthServiceTest | 10 |
| PasswordLoginThrottleRedisRegressionTest | 10 |
| FarmEmailVerificationIntegrationTest | 4 |
| AgentConversationModesIntegrationTest | 7 |
| AttachmentRecoveryIntegrationTest | 12 |
| RefreshRotationIntegrationTest | 4 |
| FarmChatTransactionIntegrationTest | 5 |
| FarmWorkerManagementIntegrationTest | 11 |
| SubscriptionOrderIntegrationTest | 10 |
| SupportTicketWorkflowTransactionIntegrationTest | 7 |

Runner regression **25/25**, architecture source **12/12** cũng chạy lại và đạt.
Không cộng những ca này vào full Core baseline hoặc vào 166 ca trước để tạo
một số coverage mới. `SubscriptionOrderIntegrationTest` xác nhận chặn đơn mới
khi có unresolved order; các test hiện có không chứng minh có API tìm lại ID,
liệt kê hội thoại hoặc sửa actual chưa được implement. B01–B04 vẫn mở dù
regression xanh. Lượt này không chạy lại full Core/AI, không phải quét bảo mật
động hoặc nghiệm thu FE/provider/production. JDK 23 compile release 21, không
thay thế kiểm chứng artifact trên Java 21; warning JVM/agent hiện có vẫn giữ.

**Gate tại thời điểm kết thúc lượt review ban đầu (trước triển khai):**
giải quyết B01/B02 và quyết định B03/B04 trước khi gọi BE đầy đủ. Chưa stage,
commit/push hoặc thay đổi production code trong lượt rà này.

## Checkpoint triển khai B01–B04 — 24/10/2026

Đã được người dùng duyệt: Owner sửa/void với reason + expectedVersion + audit,
giữ before/after, cập nhật dữ liệu liên quan trong cùng transaction, không tự
mở lại bò đã bán/loại thải; kiểm chứng lại phần tiêm bị ảnh hưởng.

Source và contract đã bổ sung danh sách đơn, danh sách hội thoại, treatment
completion và clinical correction/void. [Bàn giao](clinical-record-lifecycle-handoff.md)
ghi rõ full-value snapshot (không phải PATCH), expense, lịch/công việc,
re-verification, Sync và rollback sau khi có VOIDED.

Lượt combined GREEN: **41 test / 5 lớp, 0 failure/error/skip**, PostgreSQL test
15432 và Redis test 16379/DB15; không đọc `.env` hoặc gọi provider thật:

| Test | Pass |
|---|---:|
| ClinicalRecordLifecycleIntegrationTest | 15 |
| VaccinationClinicalChangeIntegrationTest | 10 |
| SyncOperationProjectionSerializationIntegrationTest | 7 |
| SubscriptionOrderDiscoveryIntegrationTest | 4 |
| AgentConversationDiscoveryIntegrationTest | 5 |

Các test mới hơn cho HTTP route thiếu, API→re-verification và tool/grounding
clinical đã chạy trong checkpoint riêng bên dưới; không cộng chồng vào 41.
Đã tái hiện và sửa hai lỗi phụ thuộc: tạo treatment liên kết observation VOIDED,
và từ chối đính chính mô tả lịch sử khi end không đổi nhưng bò đã EXITED.
Hai allowlist Sync được cập nhật có chủ đích, giữ nguyên kiểm tra không lộ chi phí.

Architecture **12/12**, CI runner **25/25**; kiểm local OpenAPI **44 tài liệu /
2603 tham chiếu** không lỗi. Full Core/đóng gói và review snapshot cuối còn là
gate, chưa stage/commit/push. Reviewer độc lập không chạy được do usage limit;
không nhận là independent review đạt. Kết quả provider/UI/production vẫn PENDING.

Checkpoint tiếp theo kết thúc 24/10 **07:17:08 +07**: **67 test / 9 lớp,
0 failure/error/skip, BUILD SUCCESS**. Gồm `ClinicalLifecycleOpenApiContractTest`
(3), `OpenApiReferenceIntegrityTest` (1), `AgentAdviceGroundingTest` (10),
`AgentFarmReportReadToolsTest` (5), `AgentReadToolsTest` (5),
`AdditionalReadToolsContractTest` (15), `ClinicalReadProjectionTest` (1),
`VaccinationClinicalChangeIntegrationTest` (11) và
`ClinicalRecordLifecycleIntegrationTest` (16).

Hai điểm bổ sung đã có RED rồi GREEN: route clinical không tồn tại nay trả 404
thay vì 500, không bỏ xác thực; tool đọc giữ trạng thái clinical và tư vấn mới
không lấy bản VOIDED làm dữ kiện hiện tại. Không tạo tool mới hoặc tự cập nhật
nội dung hội thoại lịch sử. Thay đổi handler chung được báo HIGH impact trước sửa.

Vision chạy lại ngoài hạn chế ghi TEMP của sandbox: **85 service tests + 4 lean
runtime tests**, không lỗi/skip, không sửa code/model Vision. Lượt sandbox lỗi
quyền file tạm đã dừng và không được tính PASS. Đây không phải đánh giá holdout
lâm sàng hoặc nghiệm thu provider thật. Tại checkpoint này full Core và đóng
gói còn đang chạy; kết quả chốt nằm ở phần cuối bên dưới.

Checkpoint 24/10 **09:05 +07**: review độc lập phát hiện lỗi void một trong
hai actual tiêm đã hoàn tất làm công việc giữ progress 100% nhưng chuyển sang
IN_PROGRESS, vi phạm ràng buộc DB và rollback. Test REST mới đã tái hiện 409;
sửa ánh xạ trạng thái công việc theo luồng tiêm hiện có, không đổi trạng thái
tổng hợp của lịch hoặc tự giành lại khung giờ. Chạy lại **47/47 test, không
failure/error/skip, BUILD SUCCESS**: clinical lifecycle 17, verification 11,
email maintenance 6 và MCP HTTPS SDK 13.

Full Core r2 trước sửa fixture kết thúc **3.524 test, 1 failure, 2 errors,
26 opt-in skips — BUILD FAILURE**. Failure email do callback lịch nền tranh
chấp với một pass bảo trì được gọi trực tiếp trong test; hai timeout MCP do
fixture raw HTTP thiếu bước initialized. Đã tách scheduler riêng của test
email, bổ sung handshake theo [MCP lifecycle](https://modelcontextprotocol.io/specification/2025-11-25/basic/lifecycle)
và giới hạn chờ đóng HTTP client test. Không đổi production email/MCP hoặc
nới timeout của hai ca SSE; các ca này đều đạt trong lượt 47 test kể trên.
Không cộng chồng các lượt chạy để tạo số coverage hoặc đổi full r2 thành PASS.

### Kết quả chốt BE — 24/10/2026

Full Core r3 kết thúc **09:48:16 +07** trên snapshot source/test/runner 60 file;
đóng gói chỉ chạy sau khi test đạt và kết thúc **09:49:07 +07**.

| Gate | Kết quả thực tế |
|---|---|
| Full Core r3 | 3.525 test tổng; **3.499 đạt**, 26 opt-in skips, 0 failure/error; BUILD SUCCESS |
| Đóng gói | Core executable JAR và attachment-validator JAR đều được tạo; BUILD SUCCESS |
| Validator JAR thật sau đóng gói | 1/1; kiểm cấu trúc artifact, PNG/JPEG/PDF và dọn subprocess/temp |
| Core↔Vision contract và FastAPI loopback | 20/20, không skip; model chủ động tắt để xác minh MODEL_NOT_READY, không phải inference/provider thật |
| Kiến trúc / runner CI chạy lại | 12/12 và 25/25 |
| Cleanup full Core r3 | 153 schema ngẫu nhiên của lượt test không còn; JVM test đã kết thúc; giữ nguyên schema dùng chung/dev |

Hai gate sau đóng gói kết thúc **13:11:59 +07**. Không cộng chồng các lượt test
vào số coverage; 26 skips vẫn là kết quả nguyên bản của full Core, dù artifact
và FastAPI smoke sau đó đã được chạy riêng. Vision service 85 và lean runtime 4
là checkpoint riêng đã ghi ở trên, không có thay đổi code/model Vision trong đợt này.

Source hiện tại đã đối chiếu khớp snapshot đã test; baseline Git vẫn `40b421e`,
đây là working tree chưa commit. Core JAR đã kiểm có controller/effects clinical
và migrations V115/V116; bytecode target Java 21 (major 65). Test chạy bằng JDK 23,
không thay thế kiểm chứng runtime Java 21 hoặc deployment. Shade còn warning
trùng resource LICENSE/NOTICE, không phải lỗi build hoặc trùng lớp ứng dụng;
artifact test kiểm riêng ranh giới dependency của helper JAR.

B01–B04 và finding P1 của review độc lập đã được triển khai, kiểm chứng trong
phạm vi BE đã duyệt. **FE/mobile, provider/scanner/bucket thật, tải và deployment
vẫn là gate riêng**; kết quả này không phải chứng nhận hệ thống không còn lỗi.
Chưa stage/commit/push, migrate hoặc kích hoạt production.
