# Phase 2A.4e — Export PDF/XLSX

`GET /api/v1/reports/{reportType}/export`

| Input | Contract |
|---|---|
| reportType | summary, expenses, sales, growth (lowercase) |
| X-Farm-Id | UUID header bắt buộc |
| from, to | Ngày ISO, kỳ [from,to) > 0 và <= 366 ngày |
| format | pdf hoặc xlsx, bắt buộc |
| cattleId | UUID tùy chọn, chỉ dành cho growth |

Không nhận page/size; xuất toàn bộ kết quả tối đa 1.000 dòng theo bộ lọc. Query không được lặp tên hoặc có tham số ngoài contract. Vượt 1.000 dòng trả 400 INVALID_INPUT, không cắt dữ liệu. Summary gồm metadata tổng hợp; các báo cáo chi tiết giữ nguyên thứ tự và trường dữ liệu của API JSON tương ứng.

Giới hạn bổ sung: tối đa 32.767 ký tự mỗi giá trị, 1.000.000 ký tự nội dung và 400 trang PDF. Độ dài số được kiểm tra trước khi chuyển sang chuỗi thập phân. Vượt giới hạn trả 400 INVALID_INPUT và yêu cầu thu hẹp dữ liệu, không trả file bị cắt. Số ngoài miền biểu diễn an toàn của Excel hoặc không giữ nguyên giá trị khi chuyển đổi được ghi dưới dạng text chính xác.

## Authorization và consistency

FARM_OWNER có membership ACTIVE, user enabled, farm ACTIVE. SUPER_ADMIN không mặc nhiên có quyền trên farm; FIELD_WORKER không được xuất các báo cáo này. Snapshot reader gọi lại FinancialSummaryService, FinancialDetailService hoặc GrowthReportService trong một transaction read-only REPEATABLE_READ, mỗi page tối đa 50 dòng. Tổng và tất cả các trang cùng snapshot. Renderer chạy sau khi đóng transaction; không giữ kết nối DB trong quá trình tạo file. Quyền được kiểm tra tại lúc tạo snapshot, không có cơ chế thu hồi các byte đã tải xuống.

## Response

- 200: binary; Content-Type application/pdf hoặc application/vnd.openxmlformats-officedocument.spreadsheetml.sheet; Content-Disposition attachment với tên ASCII do server tạo; Cache-Control no-store.
- Lỗi dùng ApiResponse JSON hiện hành, không có Content-Disposition. 400: input hoặc kích thước vượt giới hạn; 401: authentication; 403: farm/role; 404: cattleId không khả dụng trong farm; 429: rate limit hoặc export concurrency limit; 500: lỗi dựng file.
- Export là ngoại lệ binary của quy ước bọc ApiResponse. Không bọc binary thành base64 trong JSON và không lưu file lên R2.
- Rate limit dùng cơ chế hiện có: 10 request/phút/IP; tối đa 2 export đồng thời mỗi Core instance. Vượt giới hạn từ chối ngay. Giới hạn là per-instance, không phải quota toàn cluster.

## Cách đọc file

- XLSX: sheet Metadata chứa farmId, from/to, bộ lọc, tổng số dòng và totals từ API; sheet Data có header và đầy đủ các dòng, freeze header, auto filter. Null là ô trống. Các ô text không bao giờ dùng công thức/hyperlink. Số hơn 15 chữ số được ghi text để bảo toàn giá trị; các số còn lại là numeric. Ngày/UUID giữ dạng text ISO để tránh Excel tự đổi múi giờ/định dạng.
- PDF: tiêu đề SmartCattle, kỳ báo cáo, metadata và danh sách record có nhãn từng trường, ngắt dòng/trang tự động, đánh số trang. Noto Sans nhúng trong file hỗ trợ tiếng Việt. Null để trống sau nhãn trường; nội dung Unicode chuẩn hóa NFC. Ký tự điều khiển hiển thị như khoảng trắng; ký tự ngoài bộ glyph của font bị từ chối 400 thay vì mất chữ âm thầm (có thể chọn XLSX).
- Tên trường giữ tiếng Anh như contract API. Văn bản nghiệp vụ tiếng Việt được giữ nguyên. Chênh lệch kỳ của summary không phải lợi nhuận của đàn đã bán; metadata interpretation/allocationPolicy và expenseBreakdown được giữ lại. ADG vẫn là từng cá thể/từng lần cân, không phải trung bình đàn. FCR không được suy ra từ report growth.

Các báo cáo tài chính theo cá thể/đợt nuôi có endpoint JSON riêng, chưa có export riêng trong slice này. Endpoint chung chỉ nhận bốn reportType đã liệt kê.
