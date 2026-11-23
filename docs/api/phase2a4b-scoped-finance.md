# Phase 2A.4b — Báo cáo tài chính cá thể và đợt nuôi

Contract máy đọc: `openapi-scoped-financial-v1.yaml`.

## API và quyền

| Method | Path (base /api/v1) | Phạm vi |
|---|---|---|
| GET | /reports/cattle/{id}/financial?from=2026-09-01&to=2026-10-01 | Cá thể, kể cả SOLD/EXITED, trừ hồ sơ xóa mềm |
| GET | /reports/production-batches/{id}/financial?from=2026-09-01&to=2026-10-01 | Đợt nuôi, kể cả đã hoàn thành |

Bearer và X-Farm-Id bắt buộc; chỉ FARM_OWNER có membership/farm hoạt động. Tài nguyên ngoài farm/không tồn tại trả404; thiếu quyền trả403. Ngày bắt buộc ISO LocalDate, [from,to), dài tối đa366 ngày; thiếu/sai/đảo ngược/quá dài trả400. Lỗi xác thực theo contract Auth. GET không ghi dữ liệu, không cần Idempotency-Key.

## Quy tắc số liệu

```text
identifiedExpenses = directExpenses + attributedCattleExpenses
periodDifference = revenue - identifiedExpenses
```

**Cá thể:** revenue từ cattle_sale_items của cá thể theo ngày giờ bán; directExpenses từ expense_records ACTIVE gắn cattle_id theo ngày phát sinh. attributedCattleExpenses=0. Không cộng thêm giá nhập từ intake vì đã có trong expense_records. Chi phí sau SOLD/EXITED vẫn được tính nếu đúng kỳ và gắn trực tiếp cá thể.

**Đợt:** directExpenses là khoản ACTIVE gắn production_batch_id trực tiếp; attributedCattleExpenses là khoản gắn cá thể xác định được đợt qua lịch sử. Đây là xác định phạm vi từ lịch sử, không phải phân bổ chi phí chung. Không lấy cattle.production_batch_id hiện tại làm căn cứ cho dữ liệu cũ.

Chi phí chỉ có ngày nên chỉ xác định đợt khi **một khoảng lịch sử bao phủ trọn ngày**, từ 00:00 đến 00:00 ngày kế tiếp. Ngày có chuyển đợt giữa ngày, khoảng trống hoặc kết thúc nuôi giữa ngày được giữ ở nhóm chưa xác định. Cách này thận trọng; chưa dùng giờ ở chứng từ nguồn để suy diễn giờ phát sinh của expense_records. Một khoảng đầy đủ nhưng batch=null được ghi NO_BATCH.

Doanh thu đợt lấy tổng **dòng bán**, không tổng header giao dịch chứa nhiều đợt. Xác định đúng một khoảng lịch sử chứa soldAt, cho phép effective_to=soldAt vì luồng bán đóng khoảng đúng thời điểm này. Nếu nhiều khoảng cùng khớp tại ranh giới, giữ AMBIGUOUS_HISTORY thay vì nhân đôi tiền. Nếu không có hoặc batch=null, giữ doanh thu chưa xác định đợt.

Tổng chi phí và doanh thu đọc cùng snapshot REPEATABLE_READ, không JOIN nhân các dòng tiền. Chưa có kiểm thử điều khiển concurrent commit giữa hai truy vấn; isolation được cấu hình và review ở source.

## Response

ApiResponse gồm code/message/data. `data`:

| Field | Ý nghĩa |
|---|---|
| scope, scopeId, farmId | CATTLE hoặc PRODUCTION_BATCH và định danh |
| from, to, currency | Kỳ [from,to), VND |
| revenue | Doanh thu đã xác định cho scope; không phải tiền đã thu |
| directExpenses | Chi phí ghi trực tiếp cho scope |
| attributedCattleExpenses | Chi phí cá thể xác định được thuộc đợt; bằng0 ở báo cáo cá thể |
| identifiedExpenses | Tổng hai nhóm chi phí trên |
| periodDifference | Chênh lệch, có thể âm; không phải lãi/lỗ đầy đủ |
| interpretation | IDENTIFIED_PERIOD_DIFFERENCE_NOT_PROFIT |
| allocationPolicy | NO_AUTOMATIC_ALLOCATION |
| farmContext.barnExpenses | Chi phí chuồng toàn farm trong kỳ |
| farmContext.farmGeneralExpenses | Chi phí chung toàn farm trong kỳ |
| farmContext.unresolvedCattleExpenses | Các nhóm khoản cá thể chưa xác định được đợt trên toàn farm |
| farmContext.unresolvedSales | Các nhóm dòng bán chưa xác định được đợt trên toàn farm |

Mỗi nhóm unresolved có reason, recordCount, amount. Chi phí: NO_HISTORY, NO_BATCH, PARTIAL_OR_AMBIGUOUS_HISTORY. Doanh thu: NO_HISTORY, NO_BATCH, AMBIGUOUS_HISTORY. Không có nhóm thì array rỗng, không có số liệu thì tổng0.

**farmContext là ngữ cảnh toàn trang trại, không phải chi phí/doanh thu của scope đang xem.** Không cộng vào identifiedExpenses, không trừ khỏi periodDifference, không cộng lặp khi xem nhiều báo cáo. Chi phí trực tiếp của cá thể có thể đồng thời nằm trong unresolvedCattleExpenses vì xác định được cá thể nhưng chưa xác định được đợt; đó không phải hai khoản tiền khác nhau.

Những khoản chi phí đợt/chuồng/trang trại không tự chia cho từng cá thể. UI phải hiển thị rõ: **“Chênh lệch doanh thu – chi phí đã xác định trong kỳ”**, kèm cảnh báo chưa phân bổ chi phí chung/chưa xác định đầy đủ lịch sử. Không dùng màu hoặc nhãn khẳng định “có lãi” khi còn thiếu chi phí.

## Giới hạn và kiểm thử

Không có tự phân bổ, chỉnh sửa lịch sử, đóng sổ, lợi nhuận vòng đời, danh sách chi tiết unresolved hoặc export ở lát cắt này. Những dữ liệu chưa xác định vẫn được tính trong tổng toàn farm ở 2A.4a; không bị xóa hoặc mất khỏi sổ chi phí/doanh thu.

`ScopedFinancialIntegrationTest`, schema `phase2a4b_report_verify`, Redis DB15. Không có migration mới. Báo cáo toàn trại `/reports/summary` giữ nguyên contract.
