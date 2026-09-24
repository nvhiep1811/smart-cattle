# 2C.2b.2a — payOS create-link transport

## Phạm vi

Adapter nội bộ `integration/payment/HttpPayOsClient` thực hiện một lệnh tạo link thanh toán. Đây là phần đầu của 2C.2b.2, **chưa nối vào controller, chưa đăng ký Spring bean, chưa có cấu hình tự đọc khóa môi trường**. Tạo local order ở 2C.2b.1 vẫn không gọi payOS.

Không thêm dependency hoặc đổi phiên bản Spring Boot. Adapter dùng Java HttpClient và Jackson đang có, theo cách tổ chức integration hiện tại. Chưa triển khai GET đối soát, webhook, hủy link, xác nhận đã thanh toán hoặc áp dụng subscription.

## Contract nội bộ

- `PayOsClient.CreateLink`: orderCode dương đã được lưu bền vững bởi dispatcher tương lai, amount VND nguyên dương, description ASCII tối đa 9 ký tự, cancelUrl/returnUrl HTTPS do server quyết định, expiresAt UTC còn hiệu lực trong giới hạn Unix Int32.
- `PayOsClient.PaymentLink`: orderCode, amount, paymentLinkId, checkoutUrl, qrCode. Adapter chỉ trả kết quả create có trạng thái PENDING, đúng mã đơn/số tiền/VND và chữ ký hợp lệ. Kết quả này **không phải bằng chứng đã trả tiền**.
- Giới hạn orderCode/amount trong miền số nguyên an toàn của JavaScript là ràng buộc tương thích do SmartCattle chọn; không tuyên bố đây là toàn bộ giới hạn thương mại của payOS.
- Description dùng giới hạn thận trọng 9 ký tự để phù hợp các loại tài khoản ngân hàng được nêu trong API. Chưa gửi thông tin khách hàng, hóa đơn hoặc dữ liệu trang trại sang provider.

## An toàn vận hành

- Endpoint chỉ nhận origin production `https://api-merchant.payos.vn` hoặc `http://127.0.0.1:<port>` cho transport test. Không nhận host tùy ý, userinfo, query hoặc path proxy. Loopback là khả năng của adapter nội bộ, không phải cấu hình được cung cấp qua API người dùng.
- Ký request theo năm trường của API create. Kiểm tra chữ ký phản hồi trước khi kiểm tra binding. Decoder hiện chỉ nhận dữ liệu scalar của phản hồi create; không tái sử dụng nó cho GET/webhook có cấu trúc khác.
- Không theo redirect, không có vòng tự retry ở tầng ứng dụng. Có tối đa hai lời gọi đồng thời, timeout từ 50 ms đến 30 s bao gồm nhận toàn bộ body, giới hạn body 64 KiB.
- Chặn việc gọi khi thread đang có transaction Spring. Dispatcher phải commit ý định gửi trước khi gọi HTTP.
- `DISABLED`, `INVALID_INPUT`, `UNAVAILABLE` là từ chối local. `UNKNOWN_OUTCOME` sau HTTP/timeout/phản hồi không hợp lệ yêu cầu đối soát; không đồng nghĩa với chưa tạo link. Không tự gửi lại create chỉ vì gặp exception.
- Exception không giữ raw body, header hoặc cause có thể chứa khóa. `PayOsSettings.toString()` che thông tin cấu hình nhạy cảm. Đối tượng client sở hữu HTTP client; `close()` hủy request đang chờ và gọi shutdown. Khi nối Spring phải khai báo lifecycle destroy tương ứng.
- Checkout URL hiện chỉ chấp nhận HTTPS `pay.payos.vn/web/{paymentLinkId}` không query/fragment. Đây là allowlist thận trọng theo mẫu API chính thức, cần kiểm tra lại khi chạy thử trên merchant thật hoặc khi provider thay đổi URL.

## Công việc còn lại trước khi cho người dùng tạo QR

1. Migration mới lưu provider order code duy nhất, channel binding và ý định dispatch; không sửa V22 đã áp dụng.
2. Thay guard một đơn chưa giải quyết để bao gồm các trạng thái remote. Không giải phóng đơn đã dispatch chỉ vì expiresAt local đã qua.
3. Owner-scoped dispatcher: khóa farm → order, commit intent, gọi adapter ngoài transaction, lưu kết quả có kiểm tra trạng thái/idempotency.
4. GET đối soát theo provider order identity cho timeout, crash sau gửi và restart; không suy ra việc tạo lại an toàn chỉ từ lỗi mạng hoặc một lần chưa tìm thấy.
5. Đăng ký bean/config mặc định tắt, URL callback do server cấu hình và contract frontend. Chưa bật thanh toán thật khi merchant chưa sẵn sàng hoặc chưa được người dùng cho phép.
6. 2C.2b.3 xác minh settlement, snapshot entitlement và áp dụng subscription nguyên tử. Return/cancel URL từ trình duyệt không được thay đổi trạng thái thanh toán.

## Nguồn đã đối chiếu ngày 2026-09-14

- [payOS API — tạo và tra cứu link thanh toán](https://payos.vn/docs/api/): endpoint, header xác thực, năm trường ký request, expiredAt và hình dạng phản hồi.
- [payOS — kiểm tra signature](https://payos.vn/docs/tich-hop-webhook/kiem-tra-du-lieu-voi-signature/): HMAC-SHA256 và thứ tự khóa alphabet. Phần transport này không triển khai webhook.

Kiểm thử dùng server loopback và khóa giả, không gọi payOS production, không dùng PostgreSQL/Redis. Các giá trị HMAC chuẩn trong fixture được tính độc lập với implementation Java. Kết quả chạy được ghi trong checkpoint kế hoạch.
