# Bàn giao tài khoản, tạo trại và nhân viên đa trại

> Phần tạo trại và cấp Free bên dưới mô tả bản đến V261. Với V262 trở lên, xem [bàn giao #19](../superpowers/plans/goi-giao-tiep.md) và [OpenAPI Core](openapi-core-v1.yaml) để nối đăng ký, thêm trại và thanh toán.

Phạm vi: Core Modular Monolith, các consumer JWT/Sync/AI/MCP/human approval và gateway.
Source đã bổ sung; các feature mới mặc định OFF. Tài liệu không tự cho phép migrate dev/prod,
bật feature, gửi mail thật hoặc nghiệm thu FE. Không đọc/chỉnh `.env` trong lượt triển khai này.

Contract: [API account/consent](openapi-account-farm-onboarding-v1.yaml),
[tạo trại](openapi-multi-farm-v1.yaml), [entitlements](openapi-subscription-entitlements-v1.yaml),
[Worker](openapi-farm-workers-v1.yaml). Root [Core OpenAPI](openapi-core-v1.yaml) index đủ các route.

## 1. Tài khoản không đồng nghĩa với trang trại

1. `POST /auth/registrations` nhận username/email/displayName, bỏ qua mật khẩu gửi kèm, trả 202 trung tính.
2. Khi mở `/verify-account#token=...`, chủ hộp thư nhập lại tên đăng nhập và đặt mật khẩu.
   `POST /auth/registrations/verify` nhận token, username, password và displayName (nếu có).
   Bước này chỉ tạo tài khoản, không tạo trại.
3. Response là session ứng dụng với `user.memberships: []`. FE cho khám phá/hướng dẫn,
   không tự đăng xuất, tạo trại hoặc sử dụng dữ liệu thật của một trại demo chung.
4. `GET /account/onboarding` không cần `X-Farm-Id`. Chỉ trả memberships của mình,
   canCreateFarm/freeAvailable, allocatedFreeFarmId, legacyOwner và cap sở hữu hiện tại.
5. Người dùng chủ động tạo trại sau khi chọn cách kích hoạt. API dữ liệu trại vẫn cần quyền tương ứng.

Token email sống 24 giờ, draft 7 ngày. Resend đổi token cũ, không kéo dài draft. Username/email
đã có không bị reset hoặc tự gắn vào account khác. Throttle IP và email áp dụng đồng thời.
Link fragment không được ghi vào analytics/log/crash report; FE đọc rồi xóa khỏi thanh địa chỉ.

Chỉ `REGISTRATION` đã chứng minh hoặc inventory Owner cũ đóng băng mới đủ điều kiện sở hữu.
`emailVerified` của Worker là trạng thái kích hoạt tương thích, **không** chứng minh tự đăng ký Owner.
Worker-origin muốn sở hữu trại phải đăng ký account Owner riêng; không có API chuyển vai trò toàn cục,
bổ sung email bắt buộc hay tự đổi account làm việc thành Owner.

## 2. Một suất Free bền vững, không phải mỗi trại một suất

```http
POST /api/v1/farms
Authorization: Bearer <application-token>
Idempotency-Key: <UUID for this creation intent>
Content-Type: application/json

{"name":"Trại mới","countryCode":"VN","activationMode":"FREE"}
```

Sau cutover, không cần trại nguồn. `X-Farm-Id` nếu gửi vẫn phải thuộc trại có quyền sở hữu hiện tại;
không gửi một selector cũ/ngoại trại. Mặc định cap 5 trại, tính cả pending/stopped và Owner membership
bị disable; Worker membership không tiêu cap sở hữu.

| activationMode | Kết quả |
|---|---|
| AUTO (mặc định) | Dùng suất Free nếu có; nếu không, tạo trại chờ trả phí. |
| FREE | ACTIVE/FREE và ghi allocation nguyên tử; hết suất trả 409 FREE_ALLOCATION_UNAVAILABLE. |
| PAID | PENDING_ACTIVATION/PENDING_PAYMENT, chưa có gói/quyền nghiệp vụ; giữ suất Free chưa dùng. |

Response 201 có farmId, membershipId, farmStatus, accessState; đây là snapshot lúc tạo/replay,
không phải trạng thái live. Cùng key/body chuẩn hóa không tạo thêm trại; khác body trả CONFLICT.
Receipt cũ fingerprint v1 vẫn replay với AUTO; không đổi sang PAID/FREE bằng cách reuse key.
Sau 90 ngày giữ tombstone, trả IDEMPOTENCY_REPLAY_EXPIRED và không thực thi lại.

Allocation không hồi lại khi upgrade, hết gói hay đóng trại. Farm/Owner cũ được bảo toàn bằng
inventory đóng băng, không tự suy từ emailVerified hoặc số trại hiện tại. Web hiện dùng `/onboarding/farms` để đăng ký cả tài khoản và trại.
Cả hai cờ ACCOUNT_ONBOARDING_ENABLED và FARM_CREATION_ENABLED phải bật. Khi mở liên kết
(kể cả liên kết cũ), gọi POST `/auth/email/verification/preview` với token để xem lại thông tin.
Chỉ sau khi người dùng đặt mật khẩu và đồng ý điều khoản mới gọi POST `/auth/email/verification/confirm`
với token, password và acceptedTerms=true. Không dùng mật khẩu từ bản nháp hay gắn trại vào tài khoản có sẵn.

## 3. Đọc trạng thái, setup và thanh toán

`GET /farms/{farmId}/subscription/entitlements` là nguồn accessState hiện tại:

| accessState | Hành vi |
|---|---|
| FREE / PAID | Quyền thực tế theo policy/capacity/AI usage và phân quyền hiện hành. |
| PENDING_PAYMENT | Chỉ Owner được xem setup/billing/lifecycle; không chat/Worker/AI/chăn nuôi. |
| READ_ONLY | Giữ dữ liệu/quyền đọc; chặn hồ sơ/phân chuồng mới, nghiệp vụ, chat nội bộ và AI mới. Vẫn cho hỗ trợ/tệp hỗ trợ và thao tác bảo vệ quyền: disable, sign-out, offboard (kể cả bàn giao việc cũ) theo kiểm quyền hiện có. |

PENDING_PAYMENT và READ_ONLY không có effective policy hoặc aiUsage; null/thiếu trường **không** là unlimited.
SUSPENDED/CLOSED không thành READ_ONLY để mở quyền hỗ trợ/setup; đình chỉ vẫn có hiệu lực riêng.
Không tự cấp DEFAULT khi hết gói nếu thiếu bằng chứng Free.

`GET/PATCH /farms/{farmId}/setup` dành riêng Owner còn quyền, gồm pending. PATCH nhận
expectedVersion + ít nhất một field name/address/countryCode/provinceCode và Idempotency-Key.
Field bỏ qua được giữ; null chỉ xóa field nullable. Không đổi status/Owner/gói hoặc tiêu thêm Free.
Version stale trả 409; replay trả snapshot ban đầu. Body 16 KiB.

Checkout/settlement dùng pipeline thanh toán hiện có, không tin redirect FE. Chỉ settlement hợp lệ
mới activate pending farm cùng transaction. Khoản đã xác minh nhưng trại bị dừng trước áp dụng
được giữ VERIFIED/REQUIRES_RECONCILIATION, không bắt đầu kỳ, tự hoàn tiền hay tự mở lại trại.
Quyền gói đã mua/snapshot và hợp đồng chống thực thi trùng được giữ nguyên.

## 4. Hai purpose lời mời, không dùng chung màn hình

| Trường hợp | Luồng |
|---|---|
| Account Worker mới | Owner tạo Worker bằng route cũ; EMAIL hoặc CODE cho phép tự đặt mật khẩu kích hoạt một lần. CODE không bắt buộc email. |
| Account đang hoạt động | Owner `POST /farms/{farmId}/worker-invitations`; người nhận đăng nhập đúng account và `POST /account/worker-invitations/accept` bằng token EMAIL hoặc CODE. Không nhập mật khẩu mới. |

EMAIL nhắm email hiện có, CODE nhắm username chính xác (không dùng profile.phone để tra identity).
Người nhận có thể làm cho trại thuộc các Owner khác nhau; Owner cũng có thể làm Worker ở trại khác.
Issuer không nhận userId/profile/trại khác của target; unknown/ineligible/duplicate-pending trả receipt trung tính.
Mỗi yêu cầu trung tính mới giữ một seat có giới hạn 24h, **kể cả decoy** để counter không lộ account tồn tại.
Owner thu hồi yêu cầu nhập nhầm bằng DELETE route theo invitationId; TTL/decline cũng giải phóng seat.
Seat không tính hai lần khi accept. Giới hạn Actor/IP 10/15 phút và target đã hash 3/15 phút.

CODE tám ký tự chỉ hiển thị lần issue đầu (XXXX-XXXX), server không lưu plaintext. Replay chỉ trả
id/channel/expiresAt, code null/không có; mất response phải revoke/reissue, không thể “xem lại mã”.
Idempotency-Key là chuỗi 1..128 ký tự; cửa sổ receipt 90 ngày. API không autocomplete identity.

Inbox `GET /account/worker-invitations` trả tối đa 100 lời mời hợp lệ của chính người nhận,
không trả token/code. `POST /account/worker-invitations/{id}/decline` chỉ từ chối của mình,
không cấp quyền trại; vẫn giải phóng lời mời nếu trại đã dừng. Decline/revoke đã terminal là no-op,
không tự offboard membership đã accept.

JOIN không tự biến thành REHIRE. Người đã nghỉ cần lời mời `intent=REHIRE` kèm membershipId cũ,
expectedVersion, reason và startDate mới. Worker đăng nhập mới và consent; hệ thống dùng lại membership,
giữ lịch sử, snapshot kỳ làm cũ vào audit trước cập nhật. Route rehire trực tiếp cũ trả 409, không mở lại quyền.
Accept/replay luôn kiểm lại farm, issuer, target, version, cutoff và seat; không hồi sinh membership đã offboard.

EMAIL accept chứng minh mailbox đang bound, không tạo provenance Owner. CODE không chứng minh email.
V157 chỉ backfill mailbox khi còn evidence EMAIL đã consume và recipient/outbox khớp. EMAIL evidence
đã redacted hoặc CODE không được suy là verified. Worker đã provision nhưng chưa chứng minh mailbox
không nhận token reset qua email employer nhập; legacy identity không rõ nguồn giữ contract recovery cũ.
Mất toàn bộ credential ở account không email là gate hỗ trợ xác minh danh tính, chưa có automated recovery mới;
Owner không được reset shared account. Không thêm bắt buộc email cho CODE để “vá” khoảng trống này.

## 5. Quyền tại trại không phải quyền sở hữu tài khoản nhân viên

- Owner chỉnh farmDisplayName và hồ sơ việc làm; PATCH displayName bị từ chối. Tên account tự quản qua /auth/me.
  Khi READ_ONLY, thay đổi hồ sơ/alias/chuồng bị chặn; no-op đúng version không ghi dữ liệu vẫn được trả lại.
- Offboard có thể bàn giao công việc cũ trong cùng giao dịch thu hồi quyền, kể cả READ_ONLY. Operations
  kiểm lại Owner, version, đúng người đang giữ việc, target hợp lệ và lịch không trùng; không mở PATCH công việc
  nói chung. Giao dịch offboard/version quản lý chống lặp, giữ audit/Sync/thông báo, không tạo receipt PATCH độc lập.
- Disable/offboard/sign-out chỉ đổi membership, scoped devices và cutoff login origin tại trại đó.
  Không đổi password, global tokenVersion, passkey, tên chung hoặc refresh sessions của trại khác,
  kể cả khi nhân viên không còn trại nào khác.
- Bearer/refresh/browser/MCP giữ nguyên origin đăng nhập. Refresh không vượt cutoff. 403
  `FARM_REAUTHENTICATION_REQUIRED` nghĩa là đăng nhập credential mới, không phải tự retry refresh vô hạn.
  401 vẫn là credential tài khoản không còn hợp lệ. Enable membership không hồi sinh token cũ.
- Sau đăng nhập mới, active membership có thể dùng lại. Sync installation đã revoked vẫn terminal 409:
  FE phải tái bind/bootstrap theo contract, không tự reuse deviceId hoặc cursor cũ.
- Tự logout-all, đổi/reset mật khẩu vẫn thu hồi account toàn cục. Generation mới không reset khi đổi mật khẩu.
  Khóa/refresh account kiểm dữ liệu committed mới nhất sau chờ để tránh mất cập nhật từ login ở thiết bị khác.
- Human approval vẫn cần phiên người dùng + CSRF; MCP write chỉ proposal. Client MCP không được tự approve,
  không dùng app JWT thay OAuth token, không bổ sung tool mời Worker/tạo farm trong đợt này.

## 6. Biên giao dịch và module

| Nhóm | Chủ sở hữu và điểm kiểm tra |
|---|---|
| Đăng ký/identity/proof | Auth owns drafts, provisioning provenance, mailbox proof, login origin và generation. Farm chỉ gọi Auth API hẹp; không SQL vào bảng identity trong service. |
| Tạo trại/Free | Shared policy barrier → actor lock → cap/receipt → farm/membership/allocation/enrollment nguyên tử; cutover exclusive lock cùng barrier. |
| Lời mời nhận việc | Farm lock → account participants theo UUID đã sort → invitation lock; kiểm quyền sau chờ, membership/profile/barns/audit/seat trong cùng transaction. Không lock target→issuer đảo thứ tự giữa trại. |
| Setup/billing | FarmBillingAccess kiểm fresh membership/session, khóa farm rồi kiểm lại; không dùng pending như ACTIVE. |
| Ghi nghiệp vụ | FarmCommandGuard và lifecycle admission; Catalog/Worker/Attachment/Chat/Operations/Agent/MCP giữ các gate mới/replay đã kiểm. READ_ONLY support dùng exception riêng, không mở chat/AI. |
| Tác vụ đã nhận | Diagnosis/AI completion và replay giữ hợp đồng hữu hạn đã chốt; vẫn kiểm quyền account/membership/origin cuối, không tự thực thi lại hoặc tạo quota mới. |
| SQL và đối soát | Repository/projection typed; FK/binding/terminal trigger bảo vệ ledger, invitation và payment. Không sửa migration cũ hay xóa proof để rollback. |

## 7. Rollout / rollback

Schema mới: V151–V158 (allocation/cutover, account drafts/mailbox proof, receipt snapshots,
stopped-settlement reconciliation, cancellation without default, login origins, provenance, consent invitations).
Chạy migration trên môi trường thật cần quyền riêng; chưa chạy trong lượt code/test này.

1. Đủ test/readers/caller gates, backup/restore và inventory được duyệt; dùng
   [runbook cutover](../operations/account-farm-cutover.md). Không chạy binary cấp Free cũ song song.
2. Cấu hình email encryption/origin và policy default an toàn. Kiểm tra các legacy Worker chưa có mailbox proof
   để có hỗ trợ xác minh, không “backfill” từ emailVerified. Manifest phải đúng snapshot farm/Owner, không mở rộng sau đóng băng.
3. Triển khai reader hiểu schema/state mới; dừng entry tạo mới trong cửa sổ cutover đã được operator duyệt.
4. Cutover bằng tooling được duyệt, rồi bật ACCOUNT_ONBOARDING_ENABLED + FARM_CREATION_ENABLED đồng bộ FE.
   FARM_EXISTING_WORKER_INVITATIONS_ENABLED chỉ bật khi FE phân biệt activation/consent và scoped session đã sẵn sàng.
5. Canary signup → Free/pending → billing/history → invitation → scoped sign-out; tắt feature nếu lỗi.

Cả ba flag mặc định false và được forward qua Compose dev/prod. Cleanup vẫn cần hoạt động để giải phóng
token/reservation khi tắt entrypoints (hai scan-delay mặc định PT1H). Khi policy ACTIVE nhưng onboarding
entry tắt, creation từ chối thay vì trở về cấp Free không giới hạn.
Rollback là tắt entrypoints và giữ binary reader tương thích, **không** downgrade app cũ, reset allocation,
chỉnh inventory, chuyển ACTIVE→LEGACY hay xóa receipt. Không tự hoàn tiền hoặc viết lại quyền đã mua.

## 8. Kiểm chứng và việc FE/operator còn phải làm

Gate focused bước mời/identity đã chạy 178/178, zero failure/error/skip trên PostgreSQL test/Redis test.
Bao gồm race seat/accept/revoke/issuer authority, account cache stale dưới login cạnh tranh, no-email CODE,
EMAIL proof, immutable migration và phân quyền JWT/browser/MCP. Đây không phải kết quả full-Core.
Contract, journey và gate full-Core/package được chốt theo log thực chạy ở báo cáo nghiệm thu, không suy từ số test focused.

Các lệnh trên checkout không `.env`:

```powershell
python tools/ci/backend_gates.py api-contract
python tools/ci/backend_gates.py provider-free
python tools/ci/backend_gates.py core --isolated-services --postgres-port 15432 --test-credentials-from-env
python tools/ci/backend_gates.py mcp-ui
python tools/ci/backend_gates.py contract
```

Operator nạp chỉ SMARTCATTLE_TEST_DB_USERNAME/PASSWORD cho DB test; không dùng credential dev/prod hoặc in secret.
Không chạy `all`/Docker gate local (runner này giới hạn container provisioning ở GitHub-hosted).

FE/Web/Mobile còn cần kiểm: signup/account-empty, deep link email và QR/code trên thiết bị, phân biệt
hai màn hình activation/consent, chọn Free/paid/setup, lỗi 409/403/401, active/read-only/pending,
switch farm, cache/query key/cursor/offline queue theo farm+membership, hủy response trại cũ,
reauth và Sync rebind, danh sách lời mời/revoke/decline, REHIRE giữ lịch sử. Không tự switch farm rồi execute từ link.
Email inbox thật, payment sandbox/provider, OAuth browser/MCP client thực tế và production/cutover vẫn là gate riêng.
Không thay bằng claim “backend đã nghiệm thu mọi luồng end-to-end” hoặc “không thể còn lỗi”.
