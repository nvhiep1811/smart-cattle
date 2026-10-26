# 2C.2b.1 — Chuẩn bị đơn đăng ký gói

POST `/api/v1/farms/{farmId}/subscription/orders` với `Idempotency-Key` và body gồm `planId`, `expectedPlanVersion`, `operation` (PURCHASE/RENEW/CHANGE). GET cùng đường dẫn thêm `/{orderId}` để tra cứu. Cả hai yêu cầu quyền chủ trang trại đang hoạt động; `X-Farm-Id` nếu gửi phải khớp path.

Frontend lấy `id` và `version` từ GET `/api/v1/service-plans`, gửi lần lượt thành `planId` và `expectedPlanVersion`. Nếu catalog đã thay đổi, tải lại danh sách và yêu cầu người dùng xác nhận giá/kỳ hạn mới trước khi tạo yêu cầu mới. Không tự retry với version mới mà bỏ qua xác nhận.

Phản hồi 200 có `ApiResponse.data`: id, farmId, planVersion, operation, offer, basisSubscriptionId, basisExpiresAt, status, createdAt, expiresAt. `offer` giữ nguyên giá VND, kỳ hạn tháng, tên/mã và quyền lợi tại lúc chuẩn bị đơn. Client không gửi giá hay quyền lợi để server áp dụng.

- Khóa idempotency phân biệt theo farm và người tạo. Cùng khóa và cùng ba trường request trả đơn cũ; khác dữ liệu trả 409. Đơn hết hạn vẫn được trả với ID cũ, không tự tạo lại.
- Một đơn PREPARED chưa hết hạn cho mỗi farm. Muốn tạo yêu cầu khác phải đợi đơn local hết hạn; chưa có endpoint hủy ở slice này.
- TTL mặc định 15 phút; cấu hình `app.subscription.orders.preparation-minutes` trong khoảng 1–60. Mốc UTC được lưu trong đơn. GET/replay biểu diễn EXPIRED theo thời gian hiện tại; tạo đơn mới chuyển các đơn local cũ đã hết hạn sang EXPIRED trong cùng transaction.
- PURCHASE dùng khi không có gói trả phí còn hiệu lực, kể cả khi kỳ trả phí cũ đã hết hạn nhưng hàng lịch sử vẫn mang trạng thái `ACTIVE`. Nếu còn lịch đổi gói đã thanh toán chưa kích hoạt, phải đợi lịch này được xử lý trước khi mua gói mới. RENEW yêu cầu cùng gói trả phí còn hạn với expiry hữu hạn; CHANGE yêu cầu gói khác. Lưu basis để settlement sau này kiểm tra lại, không đảm bảo basis vẫn hợp lệ lúc khách thanh toán.
- Quy tắc người dùng đã duyệt: mua từ miễn phí có hiệu lực sau thanh toán xác minh; gia hạn nối cuối kỳ; đổi gói trả phí áp dụng cuối kỳ, không quy đổi tiền dư. Lát cắt này chưa tính/áp dụng kỳ subscription mới.

Ở checkpoint 2C.2b.1 chỉ có PREPARED và EXPIRED local. Từ 2C.2b.2b, schema/read contract bổ sung CREATING, PENDING và RECONCILIATION_REQUIRED cho điều phối nội bộ; **chưa có endpoint công khai tạo QR, webhook hoặc kích hoạt gói trả phí**. Các trạng thái này không có nghĩa là đã thanh toán. Không dùng quy tắc hết hạn local để bỏ qua kết quả thanh toán chưa rõ. Xem `phase2c2b2b-payment-dispatch.md`.

Migration V22 thêm `subscription_orders`, unique idempotency và partial unique một PREPARED mỗi farm. Thứ tự khóa: farm → selected offer. Các luồng settlement tương lai cần tuân thủ thứ tự này và kiểm tra lại basis; không thay đổi subscription ngay từ request chuẩn bị đơn.

Contract: `openapi-subscription-orders-v1.yaml`. Kiểm thử: `SubscriptionOrderIntegrationTest`, `SubscriptionOrderTimingTest`. Kết quả xác minh được ghi tại checkpoint kế hoạch.
