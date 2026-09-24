# Phase 2A.4a — Tổng hợp tài chính theo kỳ

Contract máy đọc: `openapi-financial-summary-v1.yaml`.

`GET /api/v1/reports/summary?from=2026-09-01&to=2026-10-01`

Bearer token và X-Farm-Id bắt buộc. Chỉ FARM_OWNER đang hoạt động trong trang trại hoạt động được truy cập. FIELD_WORKER và SUPER_ADMIN không có owner membership không có quyền đọc báo cáo chi tiết của trang trại. Đây không phải báo cáo tổng hợp nền tảng.

`from` và `to` là ngày ISO bắt buộc, khoảng **[from,to)**, dài tối đa 366 ngày. Ngày `to` không được tính. Nếu UI chọn ngày kết thúc bao gồm, client chuyển sang ngày kế tiếp trước khi gửi.

## Nguồn dữ liệu và công thức

```text
revenue = SUM(sale_transactions.total_amount trong kỳ theo sold_at)
expenses = SUM(expense_records.amount có status ACTIVE trong kỳ theo incurred_date)
periodDifference = revenue - expenses
```

- Doanh thu chỉ từ giao dịch đã xác nhận; không lấy từ kế hoạch, preview hoặc giá hiện tại. Không khẳng định tiền đã thu vì chưa có nghiệp vụ thu tiền.
- Chi phí chỉ lấy từ expense_records, không cộng thêm giá nhập/thức ăn/thuốc ở bảng nguồn; bỏ qua VOID. Chi phí của bò đang nuôi, SOLD và EXITED vẫn được tính nếu phát sinh trong kỳ.
- So sánh sold_at bằng mốc đầu ngày theo thời gian nghiệp vụ, không dùng created_at UTC. Hai tổng được đọc trong cùng transaction REPEATABLE_READ, không JOIN chi phí với dòng bán.
- Không có dữ liệu trả số 0. Chênh lệch có thể âm. Không làm tròn lại tổng chi phí nguồn; doanh thu dùng giá trị đã chốt khi xác nhận bán.

## Response

HTTP 200, bọc ApiResponse với code/message/data:

| Field trong data | Ý nghĩa |
|---|---|
| farmId, from, to | Trang trại và khoảng thời gian truy vấn |
| currency | VND |
| transactionCount | Số giao dịch bán trong kỳ |
| cattleSoldCount | Tổng số cá thể đã bán trong các giao dịch đó |
| totalSoldWeightKg | Tổng khối lượng bán thực tế |
| revenue | Doanh thu từ giao dịch bán |
| expenses | Tổng chi phí ACTIVE trong kỳ |
| periodDifference | Chênh lệch doanh thu – chi phí trong kỳ |
| expenseBreakdown.cattle | Chi phí ghi trực tiếp cho cá thể |
| expenseBreakdown.productionBatch | Chi phí ghi trực tiếp cho đợt nuôi |
| expenseBreakdown.barn | Chi phí ghi theo chuồng |
| expenseBreakdown.farmGeneral | Chi phí chung không có tham chiếu cá thể/chuồng/đợt |
| interpretation | PERIOD_DIFFERENCE_NOT_PROFIT |
| allocationPolicy | NO_AUTOMATIC_ALLOCATION |

Bốn nhóm expenseBreakdown loại trừ nhau và cộng lại bằng expenses. Đây là **phạm vi ghi nhận**, không phải kết quả phân bổ xuống từng cá thể. Không gọi tổng chi phí chuồng và trang trại là “chi phí của bò đã bán”.

UI dùng nhãn **“Chênh lệch doanh thu – chi phí trong kỳ”**, không dùng “Lợi nhuận đàn đã bán”. Dữ liệu nhập muộn hoặc chi phí được điều chỉnh có thể làm báo cáo kỳ cũ thay đổi; API này không đóng sổ và không lưu snapshot báo cáo lịch sử.

## Lỗi và giới hạn

400 INVALID_INPUT: thiếu/ngày không hợp lệ, khoảng rỗng/đảo ngược hoặc >366 ngày. 401: chưa xác thực theo Auth. 403 FORBIDDEN: không có quyền hoặc farm/membership không hoạt động. Không có báo cáo xuyên trang trại hay tự động bỏ lọc farm.

Lát cắt này chỉ hỗ trợ **toàn trang trại**; không có filter cattleId/barnId/productionBatchId. Không gửi các filter chưa được định nghĩa và không thể hiện chúng như bộ lọc đã áp dụng trên UI. Báo cáo riêng cá thể/đợt nuôi, chi tiết giao dịch/chi phí, ADG/FCR và PDF/XLSX thuộc các phần tiếp theo của 2A.4; chưa hoàn tất toàn bộ phase.

Implementation: `domain/reporting/FinancialSummary*`. Kiểm thử: `FinancialSummaryIntegrationTest` trong schema `phase2a4a_report_verify`, Redis DB15. Không có migration mới hoặc thay đổi dữ liệu nghiệp vụ trong GET.
