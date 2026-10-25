# Payment gateway boundary

## Phạm vi

Backend hiện vẫn chỉ tích hợp **payOS**, thanh toán gói dịch vụ bằng VND. Thay đổi này
tách hợp đồng nội bộ của miền subscription khỏi DTO của payOS; chưa thêm cổng thanh
toán, loại tiền, hoàn tiền hay lựa chọn provider từ frontend.

FE không cần đổi endpoint hoặc payload. Các API checkout/reconcile, webhook
`/api/v1/webhooks/payos`, response, dữ liệu JSON đã lưu và cấu hình `PAYOS_*` giữ nguyên.
Không có migration hoặc thư viện mới trong phần payment này.

## Luồng xử lý

1. Checkout kiểm tra quyền hiện tại, khóa nghiệp vụ và lưu intent trước khi gọi provider.
2. `PaymentGatewayRegistry` chọn adapter theo merchant channel đã cấu hình.
3. Adapter payOS dùng lại client HTTP/signature verifier hiện có; I/O nằm ngoài transaction
   của caller. Kết quả được ghi lại bằng dispatch token để chống ghi đè kết quả khác.
4. Reconcile đọc **channel đã lưu trong đơn**, không dùng merchant mặc định mới.
5. Webhook đã kiểm chữ ký hoặc kết quả đối soát đầy đủ được adapter chuẩn hóa thành
   evidence nội bộ. Settlement tiếp tục kiểm amount/currency/link/reference và chống replay.
6. Entitlement và email receipt được áp dụng theo cơ chế giao dịch/idempotency hiện có.

`VerifiedPaymentEvent` không phải dữ liệu mà FE/MCP có thể tự gửi lên để xác nhận
thanh toán. Không có endpoint nhận evidence đã chuẩn hóa từ client.

## Ràng buộc vận hành

- Chỉ đăng ký một merchant payOS từ `PAYOS_CHANNEL` trong cấu hình hiện tại. Channel
  là định danh chính xác, không phải tiền tố tên provider; trùng channel làm khởi tạo lỗi.
- Khi payOS tắt, checkout/reconcile vẫn trả `503 SERVICE_UNAVAILABLE`; không tạo intent.
- Không tự động gửi lại create hoặc chuyển cổng khi timeout/kết quả chưa xác định.
  Dùng reconcile/webhook và dữ liệu audit để xử lý đơn đang chờ.
- Không đổi `PAYOS_CHANNEL` hoặc thay bộ credential sang merchant khác khi còn đơn
  chưa đối soát. Registry chưa có cấu hình keyring/merchant rollover. Nếu channel cũ
  không được đăng ký, reconcile trả 503 thay vì hỏi nhầm merchant mới; intent vẫn được giữ.
- Khi gặp channel cũ không còn khả dụng: giữ nguyên bằng chứng, xác định merchant gốc
  và đối soát với operator. Chỉ khôi phục cấu hình merchant đúng trong quy trình thay đổi
  được kiểm soát; không sửa tay channel của đơn hoặc tạo đơn thay thế để né đối soát.
- Thu hồi quyền người dùng vẫn được kiểm tra trước checkout/reconcile/replay; kết quả
  HTTP đã gửi đi có thể được hoàn tất nội bộ để không làm mất bằng chứng thanh toán.

## Khi bổ sung cổng khác

Không chỉ đổi URL/key. Cần thêm adapter `PaymentGateway` và luồng ingress có xác thực
của provider đó, cùng kiểm thử sandbox cho:

- Binding merchant/channel/order và cơ chế định danh giao dịch.
- Amount, đơn vị tiền, giới hạn số nguyên và các trạng thái một phần/không xác định.
- Chữ ký/xác thực, replay/conflict, callback và thời gian chờ.
- Lưu intent trước I/O, token fence, đối soát chỉ đọc, webhook/recovery đến ở hai thứ tự.
- Ranh giới farm/user, thu hồi quyền, cấp entitlement và receipt đúng một lần.

Port hiện phục vụ payment link với order code số nguyên và VND. Nếu provider dùng
định danh/tiền tệ khác, phải thiết kế lại mapping/schema phù hợp và kiểm chứng rollback;
không ép dữ liệu vào hợp đồng hiện tại hoặc tự thêm failover giữa các merchant.

## Kiểm chứng và rollback

Các test chính: `PaymentProviderCompatibilityTest`, `PaymentGatewayRegistryTest`,
`PayOsPaymentGatewayTest`, `PaymentBoundaryArchitectureTest`,
`PaymentChannelRoutingIntegrationTest`, cùng các suite dispatch, settlement, webhook,
order, cancellation, entitlement, email receipt và thống kê nền tảng.

Kiểm chứng dùng snapshot không chứa `.env`, PostgreSQL role/schema riêng trong DB test,
Redis test và payload giả; HTTP transport dùng server loopback, không thanh toán thật.
Kết quả chạy được ghi trong implementation plan; không suy diễn từ test nội bộ sang
nghiệm thu provider thật hoặc FE/mobile.

JSON golden tests kiểm tra dữ liệu cũ đọc được bằng record mới và dữ liệu mới đọc được
bằng record cũ. Có thể rollback binary/config về phiên bản trước mà không xóa đơn,
event hoặc settlement. Với triển khai chứa các tính năng khác, migration của các tính
năng đó vẫn cần được đánh giá riêng; payment refactor không thêm migration.
