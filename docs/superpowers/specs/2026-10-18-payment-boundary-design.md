# Payment boundary — đề xuất triển khai tiếp theo

Ngày: 18/10/2026. Trạng thái: **đã duyệt phạm vi refactor payOS-only** qua phản hồi
“OK. Continue” sau khi giải thích mục tiêu mở rộng cổng trong tương lai.

## Mục tiêu và phạm vi

Tách điều phối thanh toán/gói dịch vụ khỏi DTO và mã trạng thái đặc thù payOS,
giữ hành vi đang tích hợp với FE và dữ liệu đã lưu. Đây là bước chuẩn bị cho một
cổng thứ hai, **không phải** nghiệm thu hệ thống nhiều cổng thanh toán.

Phạm vi được duyệt sau phần đa trại; không phải lựa chọn provider mới đã được
người dùng duyệt. Chi tiết tên lớp và tổ chức code dưới đây là lựa chọn của agent.
Không thêm dependency, không đọc `.env`/operator secret, không gửi giao dịch thật,
không commit/push/merge/deploy. Không viết FE hoặc AI/MCP tool thanh toán.

## Kết quả khảo sát và điều chỉnh báo cáo gốc

- `PayOsClient`, `PayOsQueryClient`, `HttpPayOsClient` và verifier đã là các boundary
  transport; không tạo lại HTTP client/SDK. Coupling còn ở DTO `PaymentDispatchDtos`
  và các service/repository subscription dùng trực tiếp record payOS.
- Dispatch đã lưu intent trước provider I/O, giữ CREATING/RECONCILIATION_REQUIRED
  khi chưa rõ kết quả; settlement tách khỏi dispatch và chỉ áp quyền đúng một lần.
  Tái cấu trúc không được hợp nhất hoặc bỏ các bước bảo vệ này.
- BIGINT hiện là mã do SmartCattle cấp bằng sequence cho merchant order. Đây là
  ràng buộc thiết kế hiện hành, không tự chứng minh vi phạm LSP hay lỗi nghiệp vụ.
  Đổi kiểu cột riêng lẻ chưa đủ: cả events, trigger, index, JSON, binding và replay
  phải được xem lại khi có contract provider thứ hai cụ thể.
- Không áp HMAC-SHA512 chung cho mọi cổng: payOS dùng HMAC-SHA256; VNPay có
  HMAC-SHA512; webhook Stripe cần raw body và signature header nguyên bản.
- Không cần controller webhook chung để đạt dependency inversion. Giữ ingress
  riêng của provider tránh ép mọi chữ ký, phương thức HTTP và ACK về một chuẩn giả.
- Chưa có yêu cầu USD/refund hoặc provider thứ hai đã chốt; không nới currency,
  bỏ NOT NULL, tạo stub VNPay/MoMo hay quảng bá phương thức chưa hoạt động.

## Thiết kế đề xuất

### 1. Contract nội bộ do domain sở hữu

Đặt record request/link/observation/payment evidence trong
`domain.subscription.dto`; đặt port provider trong `domain.subscription.gateway`.
Core orchestration/service/repository không import kiểu của `integration.payment`.
`PayOsWebhookService` hiện hữu là facade ingress đặc thù payOS, nên vẫn được gọi
verifier/mapper của provider; không đổi package hay dựng thêm ingress song song chỉ
để đạt một luật import máy móc. Facade chỉ xác thực/chuyển đổi và gọi settlement;
không sở hữu transaction nghiệp vụ, routing provider hoặc cấp entitlement.

Giữ tên và kiểu JSON hiện có để đọc được `provider_request`, `provider_link`,
`provider_observation` từ trước refactor. Long `orderCode` vẫn là merchant order
do hệ thống cấp, không giả định là external transaction ID của mọi provider.
Các record của lượt này vẫn phục vụ checkout VND/link hiện tại, không được gọi là
contract phổ quát cho USD, partial payments, refund hoặc subscription recurring.

Port gồm create và lookup; adapter payOS chuyển đổi giữa record domain và transport
hiện có. Các thao tác bắt buộc phải hiện thực; chưa thêm method refund mặc định
throw UnsupportedOperationException hoặc trường capability không có consumer.

Tách `provider` (loại tích hợp PAYOS) và `channel` (merchant/config identity,
ví dụ payos-default) về khái niệm. Registry chỉ tra **channel đã được operator
cấu hình**, không suy provider bằng prefix của channel, không nhận endpoint/key từ
body. Chỉ PAYOS là implementation thật trong lượt này. Registry từ chối channel
trùng lúc khởi tạo; không có bean khi tắt thì checkout/reconcile vẫn trả 503.

**Chốt phạm vi đề xuất sau builder-check:** chỉ đăng ký một merchant/channel từ
`PAYOS_CHANNEL` hiện có; registry là điểm mở rộng, không phải cấu hình đa merchant.
Không thêm key ring hoặc tự giữ credential cũ. `/webhooks/payos` tiếp tục dùng
channel/verifier hiện hành, không đoán channel từ orderCode chưa xác thực. Operator
không được coi việc đổi PAYOS_CHANNEL là thao tác đổi nhãn an toàn: nếu còn intent
chưa hoàn tất hoặc webhook đang retry, phải giữ cấu hình cũ. Rollover đa merchant
không thuộc lượt này và cần thiết kế ingress/credential binding riêng. Nếu đã đổi,
intent cũ không được route sang merchant mới; phải fail closed và operator đối soát.

### 2. Bảo toàn điều phối và bằng chứng

Giữ các coordinator/service đang có, đổi dependency sang port và DTO domain:

1. Checkout xác thực Owner/trại và khóa farm, kiểm policy rồi ghi intent, channel,
   dispatch token và merchant order identity trong transaction ngắn.
2. Commit intent xong mới gọi create qua adapter, ngoài mọi caller transaction.
3. Kết quả chưa rõ chỉ đánh dấu cần đối soát, không gọi lại create hoặc chuyển
   cổng tự động. Replay dùng intent cũ; timeout không phải bằng chứng thất bại.
4. Đối soát chọn adapter theo channel **đã lưu trên intent**, không theo default
   mới trong cấu hình. Intent thuộc channel không còn được đăng ký phải fail closed,
   giữ bằng chứng và báo unavailable, không chuyển channel để thử lại.
5. Verifier/provider lookup xác thực, kiểm tra và chuẩn hóa evidence trước khi
   đưa vào settlement. Với payOS, success được tính từ signed data code `00`,
   không từ outer `success` không được ký. Không làm lỏng kiểm tiền/tiền tệ/link/ref.
6. Settlement kiểm binding channel + merchant order, amount/currency/link/reference,
   chống trùng và áp entitlement/email receipt theo transaction hiện có.
   Mã provider nguyên bản vẫn lưu làm audit; không để `00` thành quy tắc thành công
   chung của domain. Event không hợp lệ tuyệt đối không ghi VERIFIED.

**Tương thích recovery:** giữ semantics hiện có của payOS lookup: chỉ `PAID`,
amountPaid bằng amount, remaining=0 và reference hợp lệ mới tạo recovered evidence.
Giữ `00/true` và hash tổng hợp như hiện tại, nhưng tạo ở adapter payOS, không coi
`00` là mã provider gốc của một response lookup không có trường đó. Webhook và
recovery cùng channel/reference vẫn dùng cơ chế replay/conflict hiện có, không áp
entitlement lần hai. “Lưu mã nguyên bản” ở trên áp dụng với dữ liệu thực có từ
webhook, không bổ sung provenance column hay viết lại lịch sử trong lượt refactor.

Normalized evidence chỉ truyền nội bộ; không có REST/AI/MCP endpoint nhận một
`verified=true` do client cung cấp. Webhook payOS tiếp tục dùng verifier hiện có,
body limit, rate-limit, signature validation và HTTP ACK cũ.

### 3. API, dữ liệu và deployment

- Giữ nguyên checkout/reconcile request/response và `/webhooks/payos`.
- Chưa thêm `paymentMethod`, `/payment-methods` hoặc `/webhooks/payments/{channel}`.
  Chỉ thêm khi có implementation provider mới, allowlist và contract được duyệt.
- **Không có migration trong lượt boundary refactor.** Giữ VND, numeric orderCode,
  link identity, FK/check/trigger và dữ liệu lịch sử. Không sửa V23/V25/V26.
- Giữ toàn bộ biến PAYOS hiện hành, mặc định disabled, endpoint origin allowlist,
  timeout và callback validation. Không đòi người dùng thay `.env` để dùng payOS cũ.
- Rollback: quay về binary trước refactor do schema/public contract không đổi;
  các record JSON phải tương thích hai chiều. Không xóa intent/events/settlements.
- Không đổi nhánh đang chứa 29 file đa trại chưa commit. Sau khi người dùng cho
  phép lọc commit phần đa trại, đề xuất nhánh riêng `refactor/payment-boundary`.
  Không tự tạo commit để phục vụ việc tách nhánh.

## Phương án khác đã cân nhắc

1. Giữ nguyên: hợp lý nếu không định thêm provider; chưa có lỗi cần vá chỉ vì
   payOS là provider duy nhất. Không giúp giảm coupling cho bước mở rộng sau.
2. Refactor boundary, giữ payOS-only (**đề xuất**): kiểm chứng được bằng contract
   thật đang có, không ép giả định của provider chưa chọn vào schema.
3. Viết cả VNPay/MoMo/USD/refund ngay: cần quyết định merchant, contract nhận tiền,
   đơn vị tiền, recovery/refund và sandbox riêng; không xem là hệ quả tự động của
   một báo cáo đề xuất. Chỉ làm khi người dùng chốt scope mới.

## File dự kiến và kiểm chứng bắt buộc

Builder chọn tên record/interface cụ thể, không đổi nghiệp vụ hoặc tạo framework
plugin tổng quát. Các seam cần thay: `PaymentDispatchDtos`, `PaymentCheckoutService`,
`PaymentDispatchCoordinator`, `PaymentReconciliationCoordinator`, `PaymentDispatchService`,
`PaymentDispatchRepository`, `PaymentSettlementService`, `PaymentSettlementRepository`,
`PayOsConfiguration` và `PayOsWebhookService`. Transport/verifier chỉ sửa mapping
nếu cần; giữ regression signature/HTTP cũ. `SubscriptionEntitlementService`, worker
settlement và email publisher không sở hữu lựa chọn gateway.

TDD/verification:

- Characterization trước refactor cho public checkout/reconcile/webhook và dữ liệu
  JSON payOS cũ; round-trip JSON trước/sau, thiếu/null field giữ đúng semantics.
- Unit adapter mapping và registry: duplicate/unknown/disabled channel, mismatch
  identity/amount/currency, không rơi về provider khác.
- Reconciliation của intent cũ khi channel default thay đổi không gửi sai merchant;
  channel chưa đăng ký phải từ chối, không gọi create và không mất evidence.
- PG thật: cùng order checkout song song chỉ create một lần, provider timeout,
  HTTP xong persist lỗi, revoked Owner trong chờ khóa, replay không tạo lại.
- Duplicate webhook/reconciliation reference, conflict reference khác nội dung,
  event chưa khớp, paid/underpaid/expired/cancelled; entitlement/email không áp hai lần.
- Kiểm imported packages bảo đảm core subscription không phụ thuộc record payOS;
  không đánh tráo thành chứng minh toàn hệ thống đã độc lập mọi provider.
- Build/package và chạy các suite payment/order/entitlement/email/tenant liên quan
  trong schema test riêng; không reset schema có sẵn hoặc gọi provider thật.
- Lượt multi-farm đã đạt 293 tests là bằng chứng riêng, không dùng làm bằng chứng
  payment refactor trước khi refactor thực sự chạy test.

## Nguồn chính thức đã đối chiếu

- payOS API/signature: https://payos.vn/docs/api/
- VNPay integration: https://sandbox.vnpayment.vn/apis/docs/thanh-toan-pay/pay.html
- Stripe raw-body signature verification:
  https://docs.stripe.com/events/manage-webhook-endpoints#signature-errors

## Quyết định đã chốt và bước kế tiếp

Người dùng duyệt **boundary refactor payOS-only, không migration/đổi API**, chưa
tích hợp provider thứ hai. Kế hoạch triển khai sẽ xác định cụ thể port/DTO/mapping,
test cũ cần chuyển đổi và cách kiểm chứng dữ liệu lịch sử, trước khi sửa product code.
