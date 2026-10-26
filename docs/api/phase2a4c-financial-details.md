# Phase 2A.4c — Báo cáo chi tiết chi phí và xuất bán

## Phạm vi và quyền

Hai API chỉ đọc, dành cho Chủ trang trại có membership hiện hành hợp lệ. Bearer token và `X-Farm-Id` bắt buộc; quyền được kiểm tra ở backend, không dựa vào menu hoặc role cũ trong token. Quản trị nền tảng không mặc nhiên được xem tài chính chi tiết của trang trại.

| Phương thức | Route (tiền tố `/api/v1`) | Dữ liệu |
| --- | --- | --- |
| GET | `/reports/expenses` | Các khoản `expense_records` ACTIVE trong kỳ |
| GET | `/reports/sales` | Các giao dịch xuất bán đã được xác nhận trong kỳ |

Tham số chung: `from`, `to` bắt buộc, ISO `YYYY-MM-DD`; kỳ `[from,to)` có `from < to`, tối đa 366 ngày. Ngày kết thúc không được tính vào kỳ. Báo cáo chi phí dùng `incurred_date`; xuất bán dùng `sold_at` từ 00:00 ngày đầu đến trước 00:00 ngày cuối theo thời gian nghiệp vụ của hệ thống. Không dùng ngày tạo bản ghi.

`page` mặc định 0, phải >=0; `size` mặc định 20, từ 1 đến 50. Sắp xếp cố định theo ngày nghiệp vụ giảm dần, rồi UUID giảm dần để phân định các bản ghi cùng thời điểm. Đợt này chỉ hỗ trợ bộ lọc trang trại và kỳ; không cung cấp bộ lọc cá thể/đợt nuôi hoặc tham số sắp xếp tùy ý.

## Response

Response bọc trong `ApiResponse`: `code`, `message`, `data`.

Cả hai `data` có `farmId`, `from`, `to`, `currency: "VND"`, `totalAmount`, `rows`. Trong đó:

- `totalAmount`: tổng tiền **toàn bộ kết quả theo bộ lọc**, không phải tổng của trang đang xem.
- `rows.items`: danh sách phân trang; trang vượt quá dữ liệu trả mảng rỗng nhưng vẫn giữ tổng tiền và số lượng toàn kỳ.
- `rows.page`: `page`, `size`, `totalElements`, `totalPages` theo `PageResponse` hiện có.
- Kỳ không có dữ liệu trả tổng 0, `items: []`, `totalElements: 0`, `totalPages: 0`.

### Dòng chi phí

`id`, `incurredDate`, `category`, `amount`, `description`, `cattleId`, `barnId`, `productionBatchId`, `sourceType`, `sourceId`.

Các ID đối tượng có thể null; tất cả null biểu diễn chi phí chung trang trại. Nguồn tự động gồm INTAKE, FEED, TREATMENT; chi phí ghi nhận thủ công có `sourceType` và `sourceId` null. Các trường null có thể được serializer lược bỏ. Dùng `id` để mở `/expense-records/{id}` và xem đầy đủ thông tin theo quyền.

Chỉ cộng sổ chi phí ACTIVE, không cộng thêm tiền từ bản ghi nhập đàn/cho ăn/điều trị vì đã được ghi nhận vào sổ. Không tự phân bổ chi phí chung và không loại chi phí của bò SOLD/EXITED khỏi báo cáo.

### Dòng xuất bán

`id`, `soldAt`, `buyerInfo`, `documentCode`, `cattleCount`, `totalWeightKg`, `totalAmount`. Thông tin người mua/mã chứng từ có thể null hoặc vắng mặt. Dùng `id` mở `/sale-transactions/{id}` để xem từng cá thể; không trả toàn bộ dòng cá thể trong danh sách báo cáo.

Ngoài các trường chung, `data` trả `cattleSoldCount` và `totalSoldWeightKg` cho toàn kỳ. `rows.page.totalElements` đếm **giao dịch**, không phải số cá thể. Tiền, số cá thể và khối lượng lấy từ header giao dịch đã xác nhận; không join các dòng cá thể để cộng lại, không tính kế hoạch hay preview thành doanh thu.

## Đối soát và tính nhất quán

Với cùng trang trại, kỳ và trạng thái dữ liệu:

- `/reports/expenses.data.totalAmount` = `/reports/summary.data.expenses`.
- `/reports/sales.data.totalAmount` = `/reports/summary.data.revenue`.
- Tổng số cá thể và khối lượng bán cũng khớp báo cáo tổng hợp.

Tổng và danh sách của mỗi response được đọc trong một giao dịch chỉ đọc `REPEATABLE_READ`. Các lần gọi API riêng biệt (kể cả chuyển trang hoặc mở báo cáo tổng hợp) không chia sẻ snapshot; nếu dữ liệu thay đổi giữa các lần gọi, cần tải lại để đối soát. Không khẳng định chênh lệch thu–chi của kỳ là lợi nhuận hoàn chỉnh của đàn bò đã bán.

Thiếu/sai ngày, kỳ quá dài hoặc phân trang ngoài giới hạn trả 400. Truy cập trang trại không được cấp quyền hoặc membership không còn là Chủ trang trại trả 403. Xác thực và lỗi khác theo hợp đồng chung.

## Giới hạn đợt này

Không sửa API ghi nhận chi phí/xuất bán, không thêm migration, không xuất PDF/Excel và không thay đổi ADG/FCR. Truy vấn tận dụng chỉ mục farm/ngày có sẵn; chưa đo tải trên trang trại lớn, OFFSET sâu và tổng toàn kỳ vẫn có chi phí tăng theo dữ liệu.
