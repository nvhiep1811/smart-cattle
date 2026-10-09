# Phase 2A.2 — UC14: xác nhận xuất bán thực tế

Implementation: `domain/sales`; migration additive `V15__sale_transactions.sql`.
Contract máy đọc: `openapi-sale-transactions-v1.yaml`. Đây là phần tiếp nối UC15, không thay thế kế hoạch bằng giao dịch.

Cập nhật sau mốc 2A.2: API kết thúc nuôi đã được bổ sung ở Phase 2A.3; xem `phase2a3-cattle-exits.md`. Những ghi chú “chưa có API EXITED” bên dưới mô tả phạm vi tại mốc 2A.2, không phải trạng thái hiện tại của toàn hệ thống.

## Quyền và endpoint

Base `/api/v1`. Mọi endpoint yêu cầu Bearer token, `X-Farm-Id` và membership FARM_OWNER hiện đang hoạt động trong trang trại đang hoạt động. Không cấp quyền qua `users.role` cũ. Các POST bắt buộc `Idempotency-Key` (1–128 ký tự).

| Method | Path | Kết quả |
|---|---|---|
| POST | /sale-transactions/preview | 201: snapshot tính tiền, có hạn 15 phút |
| POST | /sale-transactions/confirm | 201: giao dịch được xác nhận; replay cũng 201 |
| GET | /sale-transactions?page=0&size=20 | 200: phân trang, size 1–50; items của mỗi giao dịch là null, chưa tải chi tiết |
| GET | /sale-transactions/{id} | 200: giao dịch kèm toàn bộ dòng |

Response bọc `ApiResponse` với code, message, data. Danh sách có `data.items` và `data.page` (page, size, totalElements, totalPages).

## Preview và xác nhận

Ví dụ request preview (UUID minh họa phải thay bằng dữ liệu của trang trại):

```json
{
  "soldAt": "2026-09-01T10:00:00",
  "buyerInfo": "Người mua A",
  "documentCode": "XB-001",
  "note": null,
  "items": [{
    "cattleId": "11111111-1111-4111-8111-111111111111",
    "actualWeightKg": 300.125,
    "pricePerKg": 85000.50,
    "salePlanItemId": null,
    "note": null
  }]
}
```

1–200 cá thể không trùng nhau. Khối lượng và đơn giá bắt buộc >0; tối đa lần lượt 9 chữ số nguyên/3 thập phân và 15 chữ số nguyên/2 thập phân. Tiền VND từng dòng = kg × đơn giá, làm tròn HALF_UP 2 chữ số rồi mới cộng tổng. Ví dụ trên: 25.510.775,06 VND. Quy ước thập phân không phải quy tắc thanh toán tiền mặt.

Preview trả id, expiresAt, soldAt, thông tin người mua/chứng từ/ghi chú, cattleCount, totalWeightKg, totalAmount và items. Mỗi dòng có cattleId, cattleCode, actualWeightKg, pricePerKg, amount, salePlanItemId, planVersion, note. Liên kết kế hoạch là tùy chọn nhưng phải đúng cá thể/trang trại và còn mở; phiên bản được chụp tại preview.

Xác nhận chỉ nhận:

```json
{"previewId":"22222222-2222-4222-8222-222222222222"}
```

Không nhận tổng tiền hoặc dòng thay thế từ client; các field ngoài contract bị từ chối. Sửa dữ liệu phải tạo preview mới, hiển thị lại và để người dùng xác nhận. Preview chỉ lưu dữ liệu kỹ thuật, chưa tạo doanh thu hay chuyển bò thành SOLD. Preview gắn với **người tạo và trang trại**, không được owner khác xác nhận thay.

Giao dịch trả id, farmId, soldAt, buyerInfo, documentCode, note, cattleCount, totalWeightKg, totalAmount, confirmedBy, createdAt và items. Các giá trị giá/khối lượng/mã bò là snapshot; chưa có API chỉnh sửa, xóa hoặc hoàn tiền giao dịch.

## Ngày bán và toàn vẹn nghiệp vụ

- soldAt là LocalDateTime theo múi giờ nghiệp vụ cấu hình (mặc định Asia/Ho_Chi_Minh), không có hậu tố UTC, tối đa microsecond. Audit/expiresAt dùng Instant UTC.
- Cho nhập muộn nhưng không tương lai, không trước ngày nhập bò hoặc thời điểm bắt đầu khoảng thành viên đợt nuôi hiện tại. Không tự dựng lịch sử trước mốc chuyển đổi dữ liệu cũ.
- Từ chối nếu sau soldAt đã có lần cân, điều chuyển, sức khỏe, chăm sóc cá thể, tiêm phòng hoặc bắt đầu/kết thúc sử dụng thuốc. Lịch dự kiến trong tương lai không phải hoạt động đã thực hiện nên không chặn bán.
- Chi phí phát sinh muộn không chứng minh bò còn nuôi; ghi nhận cấp đàn không tự quy thành sự kiện cá thể; thời gian AI xử lý ảnh không phải thời gian quan sát. Các dữ liệu này không nằm trong kiểm tra mốc hoạt động cá thể.
- Xác nhận kiểm tra lại quyền, hiệu lực preview, trạng thái ACTIVE/không xóa, lịch sử và phiên bản kế hoạch liên kết. Một transaction tạo header/dòng bán, kết thúc khoảng đợt nuôi tại soldAt, chuyển SOLD, cập nhật kế hoạch, audit và receipt. Bất kỳ lỗi nào rollback toàn bộ.
- Mỗi cá thể chỉ có một dòng bán hoặc một bản ghi kết thúc nuôi không qua bán; unique và trigger chống trùng/đồng thời ở CSDL. V15 chỉ chuẩn bị bảng cattle_exit_records, **chưa có API kết thúc nuôi** trong lát cắt này.
- Các kế hoạch đang mở chứa bò đã bán được cập nhật SOLD/PARTIALLY_SOLD/COMPLETED. Liên kết tường minh mới biểu thị giao dịch được gắn với dòng kế hoạch nào. Kế hoạch hủy giữ nguyên; không cộng doanh thu nhiều lần theo số kế hoạch.

## Retry, lỗi và UI

- Cùng key/body/user/farm/method/path trả snapshot gốc; key cũ với body khác trả 409. Replay preview không gia hạn expiresAt.
- Khi payload preview đã được dọn do hết hạn hoặc đã xác nhận, key gốc trả 409 `IDEMPOTENCY_REPLAY_EXPIRED`, không tạo preview thay thế; điều này cũng áp dụng cho receipt legacy đã có `response=NULL` nhưng chưa có marker. Nếu muốn tạo preview mới, đây phải là thao tác mới có key mới và được người dùng kiểm tra/xác nhận lại, không phải retry tự động. Quyền hiện tại luôn được kiểm tra trước khi tra receipt.
- Cùng preview đã xác nhận với key mới trả giao dịch cũ, kể cả sau thời hạn preview. Quyền hiện tại vẫn được kiểm tra. Một preview khác chứa bò đã bán trả 409.
- 400 INVALID_INPUT: field/header/giá/khối lượng/ngày không hợp lệ. 401: xác thực theo contract Auth. 403 FORBIDDEN: không còn quyền. 404 RESOURCE_NOT_FOUND: tài nguyên ngoài phạm vi hoặc preview của người khác. 409 CONFLICT: preview hết hạn, trạng thái/lịch sử/phiên bản thay đổi, key xung đột hoặc vi phạm toàn vẹn.
- UI không tự xác nhận lại bằng preview mới sau 409: tải lại dữ liệu, cho người dùng xem thay đổi rồi xác nhận. Khi mất response, retry cùng key/body để tránh tạo thao tác mới.

## Kiểm thử và giới hạn

`SaleTransactionIntegrationTest` dùng schema `phase2a2_sales_verify`, không phải public; Redis kiểm thử DB15. Bao phủ số tiền, late-entry, tenant/creator/role, version, expiry, replay, cạnh tranh và rollback cuối transaction.
Chưa triển khai thu tiền, kế toán, hoàn/hủy giao dịch, báo cáo lợi nhuận, API EXITED hoặc tự dọn preview hết hạn. Snapshot hết hạn vẫn lưu nhưng không thể xác nhận mới.
