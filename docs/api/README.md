# Hướng dẫn bàn giao API cho Web/Mobile

[OpenAPI Core](openapi-core-v1.yaml) là mục lục chung. Các file theo nghiệp vụ là nguồn của từng đường dẫn. Danh sách có cả tính năng cần bật riêng.

- Tài khoản: `GET /account/overview`; phiên thiết bị: `GET /auth/sessions`.
- Giá: `POST /account/quote` (`/subscription/quote` là bí danh tương thích). Tạo đơn: `POST /farms/{farmId}/subscription/orders`. Thay đổi kỳ tiếp theo: `PUT` hoặc `DELETE /account/scheduled-change`, không phải hủy đơn.
- Quản trị: `PUT /admin/service-plans/{id}/fixed-pricing` và `PUT /admin/subscription-shared-caps`. Policy v4 dùng hạn mức AI theo cửa sổ thời gian; giữ v1–v3 để đọc dữ liệu cũ.
- Nhân viên đã nghỉ: khi bật `FARM_EXISTING_WORKER_INVITATIONS_ENABLED`, chủ trại gửi `POST /farms/{farmId}/worker-invitations` với `intent: REHIRE` và `Idempotency-Key`. Nhân viên đăng nhập mới, tự xác nhận qua `POST /account/worker-invitations/accept`. Mã chỉ được trả ở lần cấp đầu. Không dùng endpoint kích hoạt tài khoản mới hoặc gọi trực tiếp `/rehire`.
- Chủ trại xem và lưu phiếu nhập kho của công việc qua `GET` và `PUT /work-tasks/{id}/stock-receipt`.

[Lịch sử giao dịch thanh toán Owner](payment-history-handoff.md) và
[OpenAPI riêng](openapi-payment-history-v1.yaml): timeline chỉ đọc theo trại,
từng provider event/hoàn tiền đã ghi nhận/biến động credit tách biệt; không cộng gộp cash với credit.

[Đối soát và ghi nhận hoàn tiền theo giao dịch](payment-event-resolution-handoff.md),
[OpenAPI operator](openapi-payment-event-resolution-v1.yaml): SUPER_ADMIN kiểm lại chứng cứ,
áp dụng khoản đủ điều kiện hoặc ghi nhận hoàn thủ công; API không tự chuyển tiền.

[Bàn giao thông báo đa kênh](notification-delivery-handoff.md) và [runbook](../operations/notification-delivery.md):
sự kiện/kênh độc lập cho bảy nhóm nghiệp vụ; [registry thiết bị](openapi-notification-delivery-v1.yaml)
có đăng ký/chuyển tài khoản và phục hồi secret, mặc định tắt; chưa nghiệm thu gửi push/email.
Không diễn giải việc bật preference là đã có bảo đảm giao thông báo ra thiết bị/hộp thư.

[Account → tạo trại và nhận việc đa trại](account-farm-onboarding-handoff.md):
đăng ký tài khoản riêng, một suất Free bền vững, pending paid/read-only,
lời mời EMAIL/CODE cho account hiện hữu và thu hồi phiên trong phạm vi từng trại.
Luồng mới mặc định OFF, cần cutover được operator duyệt; không tự nâng Worker thành Owner.

[Đo độ trễ preview chẩn đoán](diagnosis-performance-observability.md): timer từng chặng
Core/AI/R2/DB, phân biệt request mới và replay; không đổi contract nghiệp vụ.

[VI/EN phía BE](backend-i18n-handoff.md): chọn `Accept-Language`, phản hồi hệ thống
Agent/draft, metadata thông báo mới và các trang MCP/phê duyệt; giữ nguyên lịch sử/replay.

Tài liệu này là điểm bắt đầu khi tích hợp FE với Core API. [OpenAPI tổng hợp](openapi-core-v1.yaml) là mục lục máy đọc được cho các route ứng dụng đã triển khai trong Core Service; các Path Item theo miền được lưu ở những tệp OpenAPI lân cận và được tham chiếu bằng đường dẫn tương đối. Các endpoint framework như Swagger UI/OpenAPI và Actuator không thuộc contract ứng dụng này; API admin có kiểm soát quyền như attachment readiness vẫn được ghi trong contract. Nếu ghi chú nghiệp vụ và schema khác nhau, dùng request/response trong OpenAPI cùng ghi chú của miền tương ứng để xác định hành vi.

[Checklist nghiệm thu Backend ↔ Web/Mobile](frontend-integration-acceptance.md)
chốt baseline, feature mode, quy tắc consumer và 15 luồng cần kiểm xuyên hệ thống.
Các hàng chưa chạy với FE không được coi là đã nghiệm thu từ test BE.

[Ma trận vòng đời nghiệp vụ](backend-business-lifecycle-evidence.md) liên kết đủ
41 UC baseline với 17 nhóm bất biến liên domain, bằng chứng sẵn có và lượt chọn
166 test integration ngày 23/10. Không thay thế nghiệm thu UI/device/provider.
Lượt rà theo nhu cầu sử dụng còn ghi B01–B04: tìm lại đơn thanh toán/hội thoại
và hoàn tất/đính chính hồ sơ thực tế. Đã bổ sung source/contract của các luồng này;
[bàn giao vòng đời hồ sơ](clinical-record-lifecycle-handoff.md) nêu command,
version/replay, expense, công việc, kiểm chứng tiêm phòng và Sync liên quan.
Kết quả kiểm chứng/gate hiện tại nằm trong ma trận bằng chứng; không nhầm
test xanh với nghiệm thu FE hoặc khẳng định hệ thống không còn lỗi.

[Khắc phục findings backend](../architecture/2026-10-24-backend-findings-remediation.md)
ghi trạng thái kiểm chứng mới nhất. Các command JSON chat/support có budget
64 KiB trước MVC (không áp cho binary attachment upload); payload vượt budget trả
413/`REQUEST_TOO_LARGE`. Giới hạn thành viên, hội thoại và contract response hiện
có được giữ nguyên; V117 chỉ làm schema expense khớp reason clinical 2.000 ký tự.

## Lưu ý bảo mật khi tích hợp

Lượt [hardening kiến trúc backend](backend-architecture-hardening-handoff.md) bổ sung
durable auth notice, payment recovery/operator retry, typed Operations và batch availability.
Các payload nghiệp vụ FE hiện có được giữ nguyên; API recovery mới chỉ dành SUPER_ADMIN.

[Bàn giao module backend](backend-module-boundaries-handoff.md) mô tả ownership,
tổ chức thư mục/test, kết quả hồi quy và các giới hạn nghiệm thu của bản hiện tại.

Các quyết định đa trại, payment boundary và quy tắc kết hợp JPA/JDBC được chốt tại
[tài liệu kiến trúc hiện hành](../architecture/smartcattle-architecture-decisions.md).
Báo cáo đề xuất không thay thế contract/handoff; việc BE kiểm chứng không tự bật
feature, migrate môi trường đang dùng hoặc nghiệm thu FE/mobile.

MCP có [session, Apps preview và URL navigation tùy chọn](mcp-session-apps-handoff.md),
mặc định OFF. View/Accept của AI client không phê duyệt; quyết định vẫn qua phiên Core và CSRF.

AI Agent có [BYOK/Hybrid theo trang trại](ai-byok-hybrid-handoff.md) và
[OpenAPI quản lý key](openapi-ai-credentials-v1.yaml). Owner nhập key qua HTTPS,
không đọc lại secret; mặc định OFF, lưu key không tự đổi payer. Không dùng key này cho Vision/MCP.

Agent/MCP ghi cân và điều chuyển bò có [bàn giao hai proposal SELF](cattle-action-proposals-handoff.md):
không tự ghi dữ liệu trước khi người khởi tạo duyệt, không mở OWNER delegation,
preview/basis bất biến và yêu cầu reader V110 trước khi rollout.

Giao việc chống trùng: đọc [khung giờ và lượt cho ăn](work-assignment-occupancy-handoff.md)
trước khi tích hợp availability, legacy repair, group/split, Agent và Sync.
`busyUntil` không phải `dueAt`; command luôn kiểm lại sau preflight.

Đọc [tên nhân viên theo trại và FCR tác nghiệp](worker-profile-fcr-handoff.md): alias
không đổi tên tài khoản chung; worker được đọc FCR nhưng không export/finance/confirmation.
Vận hành DB có [runbook backup/restore](../operations/postgresql-backup-restore-runbook.md)
và [bằng chứng drill](../operations/postgresql-restore-verification.md); không phải nghiệm thu DR toàn hệ thống.

UC10 thêm assessment snapshot và ảnh private: đọc [bàn giao diagnosis](diagnosis-assessment-image-access-handoff.md).
Gate đối tượng riêng: đọc [Vision Input Scope Gate](vision-input-scope-gate-handoff.md).
Hướng dẫn sàng lọc additive: đọc [Controlled Screening](vision-controlled-screening-handoff.md)
cho `result.screeningGuidance`, legacy snapshot, rollout Core trước AI và checklist FE/mobile.
Model gate đã train/export và kiểm ONNX thật cùng luồng Core/Gateway trên dev opt-in;
chưa nghiệm thu production vì còn thiếu holdout độc lập. Compose cơ sở vẫn OFF.
Cảnh báo mềm không chặn Save; tải ảnh cần authenticated fetch với JWT + X-Farm-Id, không public URL.

Sửa cân online: đọc [bàn giao correction UC08](growth-record-corrections-handoff.md) trước khi dựng biểu mẫu; API mới dùng version/key/reason và giữ contract tạo/list cân cũ.

Đọc [bàn giao bản vá bảo mật backend](backend-security-patch-handoff.md) cho ảnh hưởng
tới FE, kết quả kiểm chứng, lưu ý reset link cũ và trình tự triển khai Core.

Các field được khai báo `number`/`integer` nên gửi bằng JSON number
(ví dụ `purchasePrice: 10000.50`). Vẫn giữ tương thích chuỗi số hợp lệ ngắn;
chuỗi decimal vượt giới hạn numeric parser (mặc định 1.000 ký tự) bị từ chối với HTTP 400
trước khi trim/parse. Field văn bản, ngày và mã định danh giữ nguyên contract.
Tạo/replay đơn gói dịch vụ, checkout và đối soát thủ công đều kiểm lại quyền sau khi lấy
khóa trang trại: quyền bị thu hồi trong lúc chờ sẽ trả HTTP 403, không gọi provider.
Bằng chứng thanh toán đã được tiếp nhận hợp lệ vẫn được lưu qua luồng hoàn tất nội bộ.

## Tệp đính kèm dùng chung — chưa bật deployment

Đọc [bàn giao attachment](core-attachments-handoff.md) và [OpenAPI attachment](openapi-attachments-v1.yaml)
cho chat, hội thoại hỗ trợ và ticket. Chỉ bind file READY; download phải là BOUND và còn quyền đọc.
Đã có bằng chứng fixture ClamAV/private R2 thật A7, nhưng không coi tài liệu này là
cho phép bật production. `GET /admin/attachments/readiness` dành riêng SUPER_ADMIN, tách khỏi
health text chat; DEPENDENCIES_READY không xác nhận bucket private. Đọc handoff để phân biệt fixture, deployment và FE acceptance.

## Kiểm chứng tiêm phòng

Đọc [bàn giao kiểm chứng tiêm phòng](core-vaccination-verification-handoff.md) và
[OpenAPI kiểm chứng](openapi-vaccination-verification-v1.yaml): clinical COMPLETED khác VERIFIED,
session/lot/balance, ảnh private, reviewer độc lập, samples và amendment LATE versioned.
Không đưa samples/evidence/GPS vào Sync; FE/mobile và quy trình thực địa vẫn là gate riêng.

## Quyền gói dịch vụ hiện hành

[Bàn giao quyền/hạn mức](subscription-entitlements-handoff.md) và [ma trận thương mại v1](commercial-plan-policy-v1.md) ghi lại giai đoạn trước khi áp dụng giá cố định. Không dùng số fixture test làm quota bán hàng.

SUPER_ADMIN đọc hai nhóm counter would-deny tại `GET /admin/subscription/observation`;
đọc giới hạn [telemetry theo tiến trình](subscription-entitlements-handoff.md#đọc-telemetry-observe)
trước khi đánh giá rollout. Đây là API ứng dụng có kiểm soát quyền, không mở
general Actuator metrics. Đã build và kiểm chứng trên Docker dev ngày 02/10/2026;
môi trường khác cần deploy Core chứa endpoint mới trước khi dùng.

## Auth/onboarding hiện hành

Tạo thêm trại cho Owner đã xác minh: xem [bàn giao multi-farm](multi-farm-ownership-handoff.md)
và [contract multi-farm](openapi-multi-farm-v1.yaml). Feature mặc định tắt; mặc định
tối đa 5 trại sở hữu. Đây không phải đăng ký tài khoản mới và không mở rộng MCP grant cũ.

AI tháng: đọc [contract metering/retry và gate rollout](ai-monthly-usage-handoff.md)
trước khi tích hợp inference. Tasks 1–8 đã qua kiểm chứng backend và review/package
sau sửa; quota thương mại v1 đã duyệt, còn áp dụng catalog thực, activation và FE/mobile acceptance là gate riêng.
Kiểm chứng provider/hạ tầng mới nhất: [backend runtime acceptance 02/10/2026](backend-runtime-acceptance-2026-10-02.md).

Probe tải BE 100/500 bò và bản sửa JDBC đã qua regression pool nhỏ: [farm workload 02/10/2026](backend-farm-workload-2026-10-02.md).

Đọc [bàn giao module email](core-email-module-handoff.md) trước khi tích hợp đăng ký và nhân viên:

- `POST /onboarding/farms` trả `202 EMAIL_VERIFICATION_REQUIRED`, **không trả session**. Xác minh email mới tạo chủ trại/trang trại và cấp session.
- Nhân viên nhận lời mời qua email, tự chọn mật khẩu rồi đăng nhập; chủ trại không cấp mật khẩu tạm. Xem [UC03](uc03-farm-workers.md).
- User response không có `mustChangePassword` hoặc `role` tài khoản cũ; quyền dùng `platformRole` và `memberships[].role`. Luồng đổi/khôi phục mật khẩu thông thường vẫn còn.
- `/auth/register` đã bị loại bỏ. Web/mobile demo trong repo không phải nguồn contract cho FE tích hợp mới.

Cấu hình mẫu hiện dùng `APP_AI_BASE_URL`/`APP_AI_REQUEST_TIMEOUT`, `DIAGNOSIS_MAX_IMAGE_BYTES` và các giới hạn `AI_MAX_*`; các biến demo `AI_SERVICE_URL`, `AI_SERVICE_TIMEOUT`, `MAX_FILE_SIZE_MB`, `ALLOWED_IMAGE_TYPES`, `APP_NAME`, `APP_ENV` không có consumer backend và đã được bỏ khỏi `.env.example`. Core R2 dùng endpoint, access key, secret key và bucket; `R2_ACCOUNT_ID`/`R2_PUBLIC_DOMAIN` không còn được yêu cầu bởi Compose. Không công khai bucket để thay thế URL ký; không cần xóa hoặc ghi đè `.env` hiện có.

## Địa chỉ và cấu hình local

| Thành phần | Địa chỉ local | Ghi chú |
| --- | --- | --- |
| Core API trực tiếp | `http://localhost:8080/api/v1` | Dùng để debug Core riêng |
| API Gateway | `http://localhost/api/v1` | Gateway dev lắng nghe cổng 80; dùng cho smoke test tích hợp |
| Vision Service nội bộ | `http://vision-service:8000` | Chỉ Core gọi trong Docker network; Web/Mobile không gọi trực tiếp |

Web Admin mặc định dùng `VITE_API_URL=/api/v1`. Vite proxy mặc định chuyển `/api` đến Core ở `http://localhost:8080`. Khi cần kiểm tra qua Gateway, khởi chạy Vite với biến môi trường `APP_BASE_URL=http://localhost` để proxy đi qua cổng 80. Ứng dụng mobile phải dùng `EXPO_PUBLIC_API_URL=http://<IP-máy-chạy-Gateway>/api/v1`; trên điện thoại thật không dùng `localhost`.

Không ghi đè `.env` đang dùng. Nếu cần bật inference local, chỉ bổ sung các biến dưới đây vào `.env` hiện có (cùng giá trị token cho cả hai service):

```dotenv
APP_AI_ENABLED=true
APP_AI_BASE_URL=http://vision-service:8000
AI_SERVICE_TOKEN=<secret-local-random>
```

Các biến đã được khai báo trong `.env.example` và Compose dev chuyển tiếp token đến Vision Service, đồng thời ánh xạ token sang `APP_AI_SERVICE_TOKEN` cho Core. Mặc định `APP_AI_ENABLED=false`; thiếu cấu hình không làm lộ token hay giả lập kết quả. Sau khi `pyproject.toml` hoặc `uv.lock` đổi dependency, cần build lại riêng image `vision-service`; source và model trong `src/` được bind-mount ở cấu hình dev. `GET /api/v1/ai/health` chỉ xác nhận process sống; trước khi thử inference, readiness phải trả 200 tại `GET /api/v1/ai/ready`.

## Quy ước request

UC29 mới: [lịch chưa phân công và thông báo sức khỏe](uc29-owner-notifications.md),
gồm quy tắc người nhận và ánh xạ resource để FE mở chi tiết. API inbox không đổi.

UC27/28: [giao việc và tiến độ](uc27-28-work-lifecycle.md) — đọc trước khi tích hợp task list, enum `IN_PROGRESS` và queue offline.

- Gửi `Authorization: Bearer <accessToken>` cho API cần đăng nhập. API theo trang trại cần `X-Farm-Id` của trang trại đang thao tác; header này chỉ chọn phạm vi, không cấp quyền.
- Backend là nguồn quyết định quyền của `SUPER_ADMIN`, `FARM_OWNER` và `FIELD_WORKER`. Ẩn menu/nút theo role để hỗ trợ UX nhưng không thay thế kiểm tra quyền phía server.
- Chỉ gửi `Idempotency-Key` cho command mà contract yêu cầu. Khi retry do mất response, giữ nguyên key và payload; nếu payload thay đổi, tạo thao tác/key mới.
- Core trả envelope `ApiResponse` (`code`, `message`, `data`). Với danh sách, contract hiện tại dùng `data.items` và `data.page`; trang bắt đầu từ 0, `size` tối đa 50.
- Bám format của từng trường ngày/giờ trong OpenAPI; không tự chuyển mọi giá trị sang UTC hoặc đổi `LocalDate` thành timestamp.
- Phân biệt lỗi xác thực/quyền (`401`/`403`), xung đột nghiệp vụ (`409`), validation (`400`/`422`) và giới hạn/tạm quá tải (`413`/`429`/`503`). Không hiển thị nguyên văn exception nội bộ.

## Luồng chẩn đoán ảnh UC10

Web/Mobile gửi ảnh đến Core (`POST /api/v1/diagnoses/preview`), kèm quyền và dữ liệu cá thể theo OpenAPI. Core mới là nơi xác thực người dùng, giới hạn farm/cattle, gọi Vision Service nội bộ và tạo bản xem trước. Sau khi người dùng xác nhận, gọi `POST /api/v1/diagnoses/{id}/save`; lịch sử đọc qua `GET /api/v1/diagnoses`. Không gửi `X-Service-Token` từ FE và không gọi `/api/v1/ai/diagnose` trực tiếp từ trình duyệt/thiết bị.

Preview bắt buộc `Idempotency-Key` dạng `YYYY-MM:<UUID>` theo tháng UTC server.
Retry giữ nguyên key, cattleId, byte ảnh/media type và note; không cần giữ multipart
boundary hay tên file. Thành công replay cùng preview, không suy luận/upload lần nữa.
`409 AI_REQUEST_IN_PROGRESS` trả `{operationId,deadline}` và `Retry-After` 1–5 giây;
giữ key khi chờ, không tự rekey kể cả sang tháng. `AI_USAGE_LIMIT_EXCEEDED` là hết
pool tháng, không phải throttling `429`; save/history không dùng thêm lượt suy luận.
Usage tháng có trong `GET /farms/{farmId}/subscription/entitlements`; status riêng
ở `GET /farms/{farmId}/ai-requests/{operationId}`. Xem [luồng polling/retry](subscription-entitlements-handoff.md#usage-tháng-và-status-riêng-của-người-gọi).
Status không trả ảnh/prompt/nội dung AI và owner không được đọc operation của worker.
Preview có giới hạn kỹ thuật theo IP lẫn tài khoản (mặc định 10/phút), khác pool tháng.
Kiểm chứng backend Tasks 7–8 không đồng nghĩa đã nghiệm thu FE/mobile hoặc bật quota thương mại trên môi trường thật.

Model hiện phân loại ảnh toàn bộ theo hai nhãn `HEALTHY` và `LSD`; confidence là điểm mô hình, không phải xác suất lâm sàng đã hiệu chuẩn. Kết quả chỉ hỗ trợ sàng lọc sơ bộ, không phải chẩn đoán hoặc chỉ định điều trị. Thông tin model, tiền xử lý và giới hạn xem [Vision Service README](../../services/vision-service/README.md) và [Vision contract](phase1e-vision-foundation.md).

## OpenAPI theo miền

- Quản lý nhân viên UC03: [OpenAPI](openapi-farm-workers-v1.yaml), [ghi chú tích hợp](uc03-farm-workers.md). Chủ trại tạo tài khoản mới và bật/tắt membership; không tự gắn tài khoản đã có.
- Hồ sơ cá nhân UC24: [profile-update.md](profile-update.md); quản trị tài khoản UC25: [platform-accounts.md](platform-accounts.md), [OpenAPI](openapi-platform-accounts-v1.yaml). Checklist FE chưa kiểm thử được ghi riêng trong từng tài liệu.
- Xuất thống kê nền tảng UC39 (Super Admin): [platform-regional-export.md](platform-regional-export.md), [OpenAPI](openapi-platform-regional-export.yaml); doanh thu trong báo cáo là doanh thu gói dịch vụ.
- Nền tảng, xác thực, farm, cattle, diagnosis và mục lục đầy đủ các route Core: [openapi-core-v1.yaml](openapi-core-v1.yaml); metadata/audit cấp nền tảng: [OpenAPI Platform Administration](openapi-platform-admin-v1.yaml), [ghi chú UC41](uc41-platform-audit-completion.md); chi tiết lifecycle/fixture: [Phase 1C FE handoff](phase1c-frontend-handoff.md).
- Cho ăn, chăm sóc, công việc: [openapi-operations-v1.json](openapi-operations-v1.json); sức khỏe/tiêm phòng: [openapi-health-v1.json](openapi-health-v1.json); FCR: [openapi-fcr-v1.json](openapi-fcr-v1.json).
- Kế hoạch bán, giao dịch bán, kết thúc nuôi: [openapi-sale-plans-v1.yaml](openapi-sale-plans-v1.yaml), [openapi-sale-transactions-v1.yaml](openapi-sale-transactions-v1.yaml), [openapi-cattle-exits-v1.yaml](openapi-cattle-exits-v1.yaml); cả ba contract đều được tham chiếu trong OpenAPI tổng hợp.
- Tài chính và báo cáo: [chi phí](openapi-finance-v1.json), [tổng hợp](openapi-financial-summary-v1.yaml), [theo cá thể/đợt](openapi-scoped-financial-v1.yaml), [chi tiết](openapi-financial-details-v1.json), [tăng trưởng](openapi-growth-report-v1.yaml), [xuất báo cáo](openapi-report-export-v1.yaml).
- Thông báo và trao đổi: [inbox](openapi-notification-inbox-v1.json), [preferences](openapi-notification-preferences-v1.json), [farm chat](openapi-farm-chat-v1.yaml); hỗ trợ người dùng và quy trình quản trị hỗ trợ: [OpenAPI Support](openapi-support-v1.yaml). Các ghi chú nghiệp vụ theo lát cắt `phase2c*.md` vẫn nêu các giới hạn và quy tắc chi tiết.
- Gói dịch vụ/thanh toán: [catalog](openapi-service-plan-catalog-v1.yaml), [quản trị gói](openapi-service-plan-admin-v1.yaml), [đơn hàng và checkout](openapi-subscription-orders-v1.yaml), [PayOS webhook](openapi-payos-v1.yaml). Webhook là luồng server-to-server, không gọi từ FE. [Payment boundary](payment-boundary-handoff.md) giữ nguyên contract; hiện chỉ payOS/VND, chưa hỗ trợ đổi merchant khi còn đơn chờ hoặc failover tự động.
- Mobile offline: [device registry](openapi-sync-devices-v1.yaml), [push](openapi-sync-push-v1.yaml), [changes](openapi-sync-changes-v1.yaml), [bootstrap](openapi-sync-bootstrap-v1.yaml), [ack](openapi-sync-ack-v1.yaml), [quy tắc UC13](phase2d-offline-sync-contract.md). Backend contract không đồng nghĩa mobile queue đã tích hợp/kiểm chứng.

- AI Agent: [OpenAPI Agent](openapi-agent-v1.yaml), [phạm vi backend](phase3a-agent-contract.md), [tám action và checklist FE](uc11-agent-completion.md), [tư vấn dựa trên dữ liệu và danh mục](uc11-grounded-advice-handoff.md). Action routes tắt mặc định; đọc handoff để phân biệt checkpoint backend với nghiệm thu FE/mobile/provider.

Quyền gói, báo giá và thay đổi gói hiện theo tài khoản chủ. Xem phần account/subscription trong OpenAPI Core và hợp đồng đơn hàng ở trên.

## Gate bàn giao và giới hạn đã biết

Baseline kiểm chứng BE ngày 23/10/2026 nằm trong
[bàn giao module backend](backend-module-boundaries-handoff.md);
[checklist tích hợp](frontend-integration-acceptance.md) dùng để nghiệm thu với FE.
[Backend handoff 2026-10-08](backend-handoff-2026-10-08.md) là checkpoint lịch sử,
không thay thế các contract/handoff cập nhật sau đó hoặc trạng thái deployment thực tế.

Trước khi chốt tích hợp, chạy API smoke qua Gateway với tài khoản/fixture phù hợp từng role; xác nhận đăng nhập/refresh, chọn farm, một read và một write có idempotency cho mỗi nhóm FE đang làm. Với UC10, kiểm tra readiness, upload ảnh qua Core, kết quả, xác nhận lưu và đọc lịch sử bằng model ONNX thật. Với UC13, kiểm tra queue SQLite, mất mạng/khởi động lại, retry, replay/conflict và chỉ chuyển sang `SYNCED` sau server ACK.

Vision Service có test và container smoke riêng, nhưng các kết quả đó không thay thế kiểm tra Web/Mobile → Gateway → Core → ONNX → lưu lịch sử. Tích hợp mobile offline cũng là gate riêng trước khi tuyên bố UC13 và Phase 2 đã hoàn tất. Benchmark tải đồng thời là hardening riêng, không chặn FE bắt đầu tích hợp chức năng thông thường.

## Operational handoff (2026-10-09)

- [Queue telemetry contract](openapi-operations-health-v1.yaml): SUPER_ADMIN aggregate-only endpoint.
- [Monitoring and approved retention](../operations/backend-operations-monitoring.md): 30-day email payload minimization; 90-day business replay window and `IDEMPOTENCY_REPLAY_EXPIRED` (409). FE must reconcile through read APIs, not silently resend with a new key.
- [Production PostgreSQL roles](../operations/postgresql-roles.md): explicit existing-volume migration; no automatic reset.
## Support flows

- [Hai luồng hỗ trợ](support-flows-handoff.md): ticket có quy trình xử lý và hội thoại trao đổi; giữ quyền riêng, không tự đồng bộ hai luồng.

# Worker → Owner delegated approval

- [Contract](openapi-delegated-proposals-v1.yaml) — JWT source/read routes and separate native human forms.
- [FE/mobile handoff](delegated-proposals-handoff.md) — attribution, metadata, retry and acceptance checklist.
- [Operator runbook](../operations/delegated-approval-runbook.md) — opt-in HTTPS, drain and data-preserving rollback.
