# Quyền gói dịch vụ — bàn giao Backend/FE

> **Tài liệu lịch sử.** Không dùng các bước cấu hình hoặc URL đời cũ để tích hợp mới. Xem [API hiện hành](README.md) và [OpenAPI Core](openapi-core-v1.yaml) cho gói tháng/năm, báo giá và hạn mức.

Contract: [OpenAPI tổng hợp](openapi-core-v1.yaml), [quyền/policy](openapi-subscription-entitlements-v1.yaml), [catalog](openapi-service-plan-catalog-v1.yaml), [đơn mua](openapi-subscription-orders-v1.yaml). Đây là phần bổ sung cho các UC hiện có, không phải một luồng thanh toán mới.

## FE tích hợp

- `GET /api/v1/farms/{farmId}/subscription/entitlements`: chủ trại và nhân viên đang hoạt động được đọc `effective`, `usage`, `mode`, `aiUsage`. Bearer token bắt buộc; `X-Farm-Id` tùy chọn nhưng phải khớp route. Không trả danh tính nhân viên hoặc dữ liệu thanh toán.
- `effective.snapshot.policy` là nguồn quyền máy đọc. `features`/`limits` cũ vẫn là mô tả, không được dùng để suy quyền từ tên gói, giá hoặc text.
- `mode=OFF/OBSERVE`: thông tin tư vấn, không tuyên bố server đang chặn theo gói. `ENFORCE`: server chặn thao tác mới vượt quyền/hạn mức. Mọi chế độ vẫn kiểm tra tenant, vai trò, trạng thái tài khoản/trại và các giới hạn kỹ thuật.
- `EXPLICIT`: snapshot schema 1 giữ tương thích; schema 2 thêm `aiAgentMonthly`, `aiVisionMonthly` bắt buộc là số nguyên không âm hữu hạn. Capabilities chỉ `AI_AGENT`, `AI_VISION`. `activeCattle`, `workerSeats` vẫn phải có: `null` là capacity không giới hạn được khai báo rõ; `0` không cho tăng dung lượng. Không dùng null làm unlimited AI tháng. Thiếu policy không có nghĩa là unlimited.
- `UNCONFIGURED`: snapshot null; hiển thị chưa cấu hình, không tự suy quota. `LEGACY_COMPAT`: giữ hành vi cũ cho thời gian đã mua có chứng cứ; snapshot null, ngày hết hạn hữu hạn. Không hiển thị một con số quota được tưởng tượng.
- Catalog trả thêm `policyState`, `policyRevision`, `policy`, `purchasable`. Chỉ đề xuất checkout khi `purchasable=true`; gói mặc định không phải offer trả phí. Gói cũ chưa cấu hình có thể còn hiển thị nhưng không mua mới được.
- Đơn mua trả thêm `policyState` và `policySnapshot`. Hiển thị quyền đã đóng băng của đơn, không lấy policy mới nhất từ catalog. Snapshot policy riêng biệt với `offer.features/limits`; sửa catalog không đổi quyền đã mua. Gia hạn cùng gói có thể có policy mới ở kỳ tiếp theo, không thay giữa kỳ đang chạy.
- Cập nhật UI sau mutation, đổi trang trại, xác minh thanh toán hoặc quay lại từ background. Response đọc không giữ chỗ; backend kiểm tra lại khi nhận thao tác. Giữ key/payload khi retry command idempotent; không sinh key mới chỉ vì mất response.

## Các thao tác được bảo vệ

| Phạm vi | Yêu cầu mới | Vẫn được phép theo quyền nghiệp vụ |
| --- | --- | --- |
| AI Agent | Tạo conversation, gửi message suy luận, draft, tạo/confirm proposal, thực thi lần đầu cần AI_AGENT | Đọc lịch sử, reject, replay confirm đã xác nhận và execution đã thành công |
| AI Vision | Tạo preview mới cần AI_VISION | Lịch sử chẩn đoán; lưu preview hợp lệ đã có mà không suy luận mới |
| Bò | Tạo bò ACTIVE cần còn activeCattle | Đọc/sửa, ghi chăm sóc, thức ăn, khối lượng, sức khỏe, tiêm phòng, bán/xuất trại và giảm usage |
| Nhân viên | Tạo hoặc tái kích hoạt chỗ chưa được giữ cần còn workerSeats | Owner không chiếm seat; nhận/resend lời mời còn hiệu lực không chiếm thêm seat; vô hiệu hóa giảm usage |

Đếm bò ACTIVE không bị xóa; SOLD/EXITED không chiếm chỗ. Đếm từng membership FIELD_WORKER ACTIVE đúng một lần nếu tài khoản enabled **hoặc** có invitation PENDING còn hạn. Token hết hạn giải phóng reservation ngay theo thời gian server, không đợi scheduler; resend sau hết hạn phải giữ chỗ mới. Bật tài khoản có nhiều trang trại cũng kiểm tra từng seat mới theo thứ tự khóa ổn định.

Hạ gói/usage vượt quota không xóa dữ liệu và không tự tắt tài khoản. Trại vượt quota vẫn đọc, ghi nghiệp vụ thường và giảm usage. Quyền thương mại không mở thêm tool cho nhân viên, bỏ xác nhận AI hoặc bỏ xác minh thanh toán.

AI đã được nhận vào trước khi quyền thay đổi có thể hoàn thành; không giữ khóa DB qua network. Lượt mới kiểm tra lại. Proposal có mutation tiếp theo phải kiểm tra quyền hiện tại. Preview hết hạn không được cứu bằng replay. Quota AI tháng theo schema 2 tính chung theo farm: messages/drafts cùng AGENT, preview riêng VISION; save/confirm/execute/history không tính lượt inference mới. Chưa có trần thương mại theo từng nhân viên, tính phí vượt mức hay bảo đảm ngân sách provider.

## Usage tháng và status riêng của người gọi

`aiUsage.period.start/end` là tháng UTC do server quyết định; `end` cũng là mốc reset
cho request mới. Đọc này dùng cùng snapshot policy/counter với entitlement. Mỗi meter
trả `state`, `limit`, `used`, `reserved`, `remaining`, `purchasedCoverageEnd`.
`reserved` là đang chờ xử lý/xác minh, không phải lượt hoàn tất. Không có bucket thì
usage bằng 0; thiếu monthly policy vẫn `UNCONFIGURED`, không trở thành unlimited.
Quyền schema 1 đã mua còn hạn trả `LEGACY_UNMETERED`, limit/remaining null và coverage
hữu hạn. Đổi người dùng/thêm nhân viên không sinh thêm pool tháng cho farm.

1. Trước request inference mới, tải entitlement lấy tháng UTC và tạo key
   `YYYY-MM:<UUID>`. Lưu key cùng payload gốc trước khi gửi.
2. Khi mất response, retry chỉ cùng key/payload. `409 AI_REQUEST_IN_PROGRESS` trả
   `{operationId,deadline}`; tôn trọng `Retry-After` 1–5 giây.
3. Poll `GET /api/v1/farms/{farmId}/ai-requests/{operationId}` bằng chính actor đó.
   Owner không được poll operation riêng của worker. Response không chứa prompt,
   ảnh, câu trả lời AI hay dispatch proof; status không làm thay đổi quota.
4. `SUCCEEDED` có safe reference; dùng POST replay cùng key/payload để khôi phục đúng
   response gốc, hoặc GET resource/proposal phù hợp. Status không trả nội dung AI.
   `FAILED/ABANDONED` trả stored errorCode; không tự tạo request/key mới.
5. Qua tháng mới, refresh entitlement để tạo **request mới**; retry request cũ vẫn
   giữ key cũ. Pending tháng trước không chiếm bucket tháng mới. Không tự rekey
   timeout/uncertain. Resource hết hạn/mất trả `AI_REQUEST_EXPIRED`; quyền bị thu hồi
   vẫn chặn đọc/replay dù key từng hợp lệ.

`409 AI_USAGE_LIMIT_EXCEEDED` là hết quota tháng; `429 TOO_MANY_REQUESTS` là throttling
kỹ thuật. OFF/OBSERVE vẫn ghi usage và bắt buộc ledger/key bền vững. Không hứa hẹn
request trước thất bại chỉ vì trả 503 hoặc mất mạng.

Giới hạn kỹ thuật cho inference giữ cả hai cửa sổ trượt Redis: IP và tài khoản
đã xác thực, độc lập cho từng endpoint. Messages 20/phút, drafts 10/phút; Vision
mặc định 10/phút, cấu hình bằng `app.ai.usage.vision-requests-per-minute`.
Tài khoản đổi IP hoặc chuyển farm không reset cửa sổ cá nhân; hai tài khoản dùng
chung mạng vẫn có thể chạm trần IP chung. Retry cùng key cũng đi qua throttling,
nhưng không tính thêm usage tháng hay gọi provider lại. Redis không khả dụng thì
fail closed `503 SERVICE_UNAVAILABLE`, không bỏ qua limiter để gọi inference.

Usage/status cùng rollout wiring và sửa admission-clock đã qua backend regression
tại checkpoint tương ứng (243 suites / 1.753 tests, zero failure/error, ten opt-in
skips), package Boot 4.1.1 và review độc lập. Checkpoint full mới nhất sau sửa
query Agent, test policy thương mại và telemetry admin là 251 suites / 1.788 tests, zero
failure/error, 13 opt-in skips; workload
pool nhỏ và live provider BE có các lượt kiểm chứng riêng.
Đọc [runtime acceptance](backend-runtime-acceptance-2026-10-02.md) để xem phạm vi
và receipt. [Quota thương mại v1](commercial-plan-policy-v1.md) đã duyệt riêng;
mapping/áp dụng catalog thực, FE/mobile và activation vẫn chưa chốt.
Đọc [bàn giao monthly AI](ai-monthly-usage-handoff.md) để phân
biệt contract retry, technical knobs và gate chọn quota. Fixture không phải chính
sách thương mại đã duyệt.

Draft đã được nhận xử lý có thể lưu kết quả và proposal sau khi quyền thay đổi;
đây chưa phải bản ghi nghiệp vụ. Backend vẫn kiểm tra lại tenant, người thực hiện,
conversation và target khi lưu. Xác nhận mới và thực thi lần đầu vẫn cần quyền
hiện tại; việc nhận một proposal không bảo đảm thao tác tiếp theo được phép.

## Lỗi FE cần xử lý

- `403 FEATURE_NOT_INCLUDED`: thao tác AI mới không nằm trong policy hiện tại. Khác với `FORBIDDEN` do tenant/vai trò.
- `409 SUBSCRIPTION_LIMIT_EXCEEDED`: không tăng dung lượng; không có account/email/bò/chi phí ghi dở dang. Tải lại usage; không retry vô hạn.
- `503 SUBSCRIPTION_POLICY_UNAVAILABLE`: chưa xác định quyền an toàn; không tự coi là free/unlimited. Hiển thị tạm chưa sử dụng được và liên hệ hỗ trợ khi kéo dài.
- `400 INVALID_INPUT`: selector/route hoặc policy sai; `409 CONFLICT` khi policy/catalog version cũ thì tải lại trước khi gửi. Các lỗi xác thực, confirmation/expiry, rate limit và ingestion hiện có vẫn độc lập.

## Admin cấu hình

SUPER_ADMIN dùng GET/PUT `/api/v1/admin/service-plans/{id}/policy`. PUT gửi `expectedVersion` là **catalog version**, cùng policy đủ khóa. Update tăng catalog version và policyRevision, ghi audit trước/sau, không tự publish hoặc đổi giá. Default/subscribed plan được sửa policy riêng; các restriction sửa marketing/giá vẫn giữ nguyên. Policy mặc định được resolve hiện tại, nên sửa policy default có hiệu lực ngay với quyền default; policy đã mua giữ snapshot theo kỳ.

Các số 50/10/1 trong test chỉ là fixture, không phải quota thương mại hay giá trị nạp lên môi trường thật. [Ma trận v1 đã duyệt](commercial-plan-policy-v1.md) cung cấp ba file schema-2; operator ánh xạ UUID và GET version trước PUT qua API hiện có. Không tự nạp bằng commit/build/migration, không đổi giá hoặc snapshot đã mua. Activation ENFORCE vẫn là bước riêng.

## Rollout vận hành

`.env.example` đề xuất `SUBSCRIPTION_ENTITLEMENTS_MODE=observe` cho dev/test (chỉ ghi nhận, mức dùng có thể vượt hạn mức). Compose prod mặc định `enforce` (23/11/2026): phát hành mà quên biến thì vẫn chặn theo gói; nếu chưa làm legacy review, Core từ chối khởi động với `LEGACY_REVIEW_REQUIRED` thay vì chạy không giới hạn. Compose dev và Core vẫn fallback `off`. `SUBSCRIPTION_ENTITLEMENTS_LEGACY_REVIEW=none`. Copy file mẫu và rebuild không thay thế kiểm tra policy/legacy coverage; chưa bật ENFORCE trên môi trường thật.

1. Operator kiểm tra DB/backup và trạng thái payment reconciliation; cấu hình policy hợp lệ cho default và mọi ACTIVE paid plan. Không bật ENFORCE khi còn offer hoặc quyền đã mua chưa rõ.
2. Giữ OFF/OBSERVE, chọn `SUBSCRIPTION_ENTITLEMENTS_LEGACY_REVIEW=inspect` cho một lần khởi động Core. Đây là đọc-only: log tổng hợp readiness, số blockers, nhóm nguyên nhân và số legacy terms/orders; không ghi token, prompt, credential hoặc ID người dùng/trang trại. Xem inventory/đơn liên quan trực tiếp trong DB quản trị nếu cần đối chiếu chi tiết.
3. Sau đối chiếu, operator chọn `review` cho một lần khởi động trong OFF/OBSERVE. Nó khóa review rồi các farm theo thứ tự, backfill chỉ phần quyền đã mua được inventory đóng băng chứng minh, và ghi trạng thái reviewed trong transaction. Có mâu thuẫn thì rollback và từ chối startup; không đoán quyền, kéo dài kỳ hay sửa order/provider. Thao tác có thể giữ nhiều farm lock: làm trong cửa sổ bảo trì, không coi đây là request thường xuyên.
4. Khôi phục `legacy-review=none`, dùng OBSERVE và xem hai metric `smartcattle.subscription.would_deny` và `smartcattle.ai.usage.would_deny` qua API admin bên dưới (reason/target/meter hữu hạn, không nhãn farm). Offer mới vẫn bắt buộc policy dù runtime OFF/OBSERVE. Giải quyết old preparation chưa dispatch; giữ nguyên dispatched/verified reconciliation và kỳ trả trước.
5. Sau hồi quy, review contract và UI, operator mới chọn ENFORCE. Startup sau Flyway từ chối nếu policy default/offered hoặc coverage/review chưa sẵn sàng. Không gộp INSPECT/REVIEW với ENFORCE trong cùng lần khởi động. Protected work tiếp tục resolve quyền hiện tại; startup green không biến dữ liệu thiếu/sai về sau thành unlimited.

Quay về OBSERVE/OFF là rollback việc chặn thương mại, không phải rollback Flyway, xóa snapshot/terms, xóa dữ liệu hoặc bỏ verification PayOS. `legacy-review` là cấu hình vận hành nội bộ, không có tenant HTTP endpoint để kích hoạt. Không tự sửa `.env`, migrate/reset DB dev hay chạy REVIEW thật trong kiểm thử backend.

## Đọc telemetry OBSERVE

`GET /api/v1/admin/subscription/observation` yêu cầu JWT của SUPER_ADMIN; anonymous
trả 401, Chủ trang trại/Nhân viên trả 403 dù có `X-Farm-Id`. API trả `ApiResponse`
với `mode`, `processStartedAt`, `collectedAt`, `scope=PROCESS_LOCAL`,
`subscriptionWouldDeny` (reason/target/count) và `aiUsageWouldDeny`
(reason/meter/count). Không có tên metric tùy ý, tenant/user ID, prompt hoặc secret.
Không sửa policy, ledger, order, snapshot; `Cache-Control: no-store`. Chỉ đọc snapshot
bộ nhớ, không quét toàn bộ farm/usage DB. Poll tối đa một lần/phút; giới hạn kỹ thuật
30 request/60 giây và Redis rate-limit vẫn áp dụng.

Counter cộng dồn của **một JVM**, reset khi restart, không bền vững và không tự cộng
qua nhiều replica. Hai nhóm không phải snapshot nguyên tử; không cộng chúng thành
số request duy nhất vì một thao tác có thể ghi cả hai nhóm. Mảng rỗng chỉ nói chưa
có counter trong tiến trình, **không chứng minh** không có would-deny trong quá khứ,
đã có đủ tải đại diện, hoặc sẵn sàng ENFORCE. Operator lưu mẫu ngoài backend theo
`processStartedAt` và `collectedAt`, không lấy delta qua lần restart; nếu có nhiều
replica cần thu thập riêng từng instance bằng kênh vận hành được quản lý. Lát cắt
này không mở general Actuator `/metrics`, không cung cấp API đổi mode hoặc reset counter.

Ngày 02/10/2026, endpoint đã được build và kiểm chứng trên Docker dev qua cả Core
trực tiếp và gateway: SUPER_ADMIN 200, owner 403, anonymous 401, `no-store`, mode
OBSERVE. Catalog, quyền đã mua, audit policy và Flyway không đổi; PostgreSQL,
Redis, AI và gateway không bị recreate. Counter rỗng sau khởi động **không** phải
nghiệm thu cửa sổ tải OBSERVE hoặc cho phép bật ENFORCE. Các môi trường khác cần
deploy phiên bản Core có endpoint này.

## Kiểm chứng và phần FE còn lại

Backend: API owner/worker/BOLA, policy strict validation và audit, immutable checkout/timeline, legacy cutoff, cạnh tranh last-slot bò/nhân viên, invitation/account enablement, AI downgrade/replay/admitted work, OFF/OBSERVE và startup ENFORCE. Các test dùng PostgreSQL test 55432, Redis test 16379 và schema riêng; nhóm hồi quy policy dùng provider doubles, không gọi provider thật. Test ENFORCE dùng bootstrap policy synthetic nằm trong `src/test`, không có bypass production. Live Gemini/ONNX/R2 BE opt-in đã được kiểm chứng riêng và ghi trong [runtime acceptance](backend-runtime-acceptance-2026-10-02.md); không coi đó là nghiệm thu FE/mobile hoặc production.

Chốt backend ngày 01/10/2026: **214 suites / 1.440 test, 0 failure/error**, clean/package thành công, giữ Spring Boot 4.1.1. Có 10 conditional skips: live Gemini (6), live Vision (1), optional demo seed (1), retention benchmarks (2). Review độc lập phát hiện lỗi draft đã admit bị mất kết quả khi downgrade giữa request; đã tái hiện cả hai nhánh proposal và sửa, qua 91 test tập trung cùng toàn bộ hồi quy cuối. Compose dev/prod hợp lệ với OFF/NONE; 35 tài liệu API và 1.655 reference nội bộ đã kiểm tra. Không xem kết quả này là bằng chứng đã chạy test FE hoặc provider thật.

FE/mobile vẫn cần kiểm thử: hiển thị usage/policy/mode; phân biệt lỗi thương mại với BOLA/role; invitation links; quota/expiry/downgrade UX; paid-renewal boundary; retry offline và replay thành công; refresh usage khi đổi farm; luồng thanh toán và AI thật theo cấu hình tích hợp. Chưa tuyên bố FE/mobile đã tích hợp hay enforcement đã được kích hoạt.
