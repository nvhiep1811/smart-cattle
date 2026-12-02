# Phase 1D.3 — FCR và xác nhận dữ liệu thức ăn

Trạng thái: API đã được nối vào mã nguồn và OpenAPI tổng thông qua `openapi-finance-v1.json` / `openapi-fcr-v1.json`. Finding về hủy lịch hồi tố đã được sửa và reviewer kiểm tra lại; clean verify ngày 11/09/2026 đạt 177 test, không có lỗi/thất bại, 1 test demo bỏ qua có chủ đích. Chưa triển khai vào môi trường sử dụng thực tế.

Bản HTML preview không còn được duy trì; hợp đồng API chuẩn được lưu trong các tệp OpenAPI theo miền và OpenAPI tổng hợp.

## API

Các route có tiền tố `/api/v1`, Bearer token và `X-Farm-Id`. Kết quả được bọc trong `ApiResponse<T>`.

| Phương thức | Route | Quyền | Nội dung |
| --- | --- | --- | --- |
| POST | `/production-batches/{batchId}/feed-completeness-confirmations` | Chủ trang trại | Ghi nhận xác nhận thức ăn cho một kỳ, trả 201. Bắt buộc `Idempotency-Key`. |
| GET | `/production-batches/{batchId}/fcr?from=...&to=...` | Thành viên trang trại | Đánh giá FCR, trả 200 cả khi dữ liệu chưa đủ và `fcr=null`. |

`from` và `to` là ngày giờ nghiệp vụ dạng ISO local date-time; kỳ `[from,to)` phải kết thúc không muộn hơn hiện tại, dài tối đa 366 ngày và có `from<to`. Batch ở trang trại khác trả 404; việc có token không thay thế quyền truy cập trang trại.

## Xác nhận thức ăn

Body gồm `from`, `to` và `confirmed: true`. Response data gồm `id`, `productionBatchId`, `from`, `to`, `sourceRevision`, `confirmedBy`, `confirmedAt`, `current`, `invalidatedAt`.

- Đây là xác nhận của chủ trại, không phải bằng chứng phần mềm đo được lượng thức ăn thực tế.
- Tạo/hủy bản ghi cho ăn theo đợt nuôi tăng revision của đợt và vô hiệu hóa các xác nhận có kỳ chứa `fedAt`, trong cùng giao dịch.
- Thay đổi ngoài kỳ không vô hiệu hóa xác nhận của kỳ đó. Vì vậy không dùng việc revision toàn đợt tăng làm điều kiện duy nhất để kết luận xác nhận hết hiệu lực.
- Replay cùng khóa trả lại cùng ID nhưng đọc lại trạng thái `current`, không hồi sinh bản xác nhận cũ. Muốn xác nhận lại phải dùng yêu cầu mới với khóa mới.
- Mọi endpoint sửa bản ghi cho ăn bổ sung trong tương lai phải vô hiệu hóa cả kỳ chứa giá trị thời gian/đợt cũ và mới. Hiện tại bản ghi cho ăn chỉ có tạo và hủy.

## Dữ liệu dùng tính FCR

Chỉ cộng `quantityKg` của bản ghi cho ăn ACTIVE gắn trực tiếp với đợt nuôi và có `fedAt` trong kỳ. Bản ghi theo chuồng không được suy ra thành bản ghi theo đợt. Chi phí không tham gia phép tính FCR.

Kỳ FCR chuẩn là giữa hai đợt cân cả lô. Mẫu cân tính cho **ngày nghiệp vụ** của nó (cân trong buổi sáng ngày mốc là khối lượng tại mốc); không dùng mẫu ngày khác và không nội suy. Cập nhật 23/11/2026:

- Khối lượng vào: lần cân đầu tiên trong ngày bắt đầu tính (đầu kỳ, hoặc ngày cá thể vào lô trong kỳ), nếu không có thì khối lượng tiếp nhận có ngày nhập trùng ngày đó.
- Khối lượng ra: ở lại đến cuối kỳ → lần cân đầu tiên trong ngày `to`; bán trong kỳ → khối lượng bán thực tế; chết/loại trong kỳ → lần cân cuối trước thời điểm đó (không có → tính không tăng, `weighedAtExit=false`); chuyển lô trong kỳ → lần cân trong ngày chuyển.
- Thức ăn của cá thể vào/ra trong kỳ vẫn nằm trong tổng của lô. `MEMBERSHIP_CHANGED` chỉ còn cho cá thể rời rồi quay lại lô trong kỳ, bản ghi đã xoá, hoặc trạng thái không ACTIVE mà không có bán/xuất.
- `boundaries[]` thêm `joined`, `exit` (NONE|SOLD|EXITED|MOVED), `weighedAtExit`. Báo cáo vỗ béo thêm `fcrBasis` (số con vào, bán, chết/loại, chuyển lô, chết chưa cân, danh sách `missingWeights` FROM/TO). Response trả `boundaries` với mã cá thể, hai mốc và hai khối lượng để người dùng thấy dữ liệu thực sự được sử dụng.

FCR = tổng thức ăn (kg) / tổng tăng khối lượng (kg), dùng BigDecimal, 6 chữ số thập phân, HALF_UP. Các trường kết quả gồm `fcr`, `totalFeedKg`, `totalGainKg`, `reasons`, `boundaries`. Tổng khối lượng không đủ dữ liệu trả null thay vì tổng một phần dễ gây hiểu nhầm.

Các lý do chưa đủ điều kiện: `NO_FEED_DATA`, `FEED_NOT_CONFIRMED`, `UNKNOWN_MEMBERSHIP_HISTORY`, `MEMBERSHIP_CHANGED`, `NO_CATTLE`, `MISSING_BOUNDARY_WEIGHT`, `NON_POSITIVE_GAIN`, `INCOMPATIBLE_FEED_UNIT`, `INCOMPLETE_SCHEDULE_OCCURRENCES`, `FEED_TASKS_OPEN`.

Cập nhật 30/11/2026 (FCR & Feed Records):
- Bổ sung kiểm tra việc cho ăn đang mở (`FEED_TASKS_OPEN`) dựa trên `work_tasks` / `work_task_specs` / `lot_feed_troughs` trong kỳ `[from, to)`, và trả danh sách chi tiết `fcrBasis.openFeedTasks` để chủ trại xử lý trực tiếp từng bữa.
- Xác nhận đủ thức ăn áp dụng theo kiểu bao trùm kỳ (`period_from <= from AND period_to >= to`), nên một lần xác nhận phủ cả đợt nuôi dùng được cho mọi kỳ con về sau (trừ khi phát sinh chỉnh sửa bản ghi trong kỳ).
- Bổ sung 2 endpoint owner-only cho lô: `GET /production-batches/{batchId}/feed-logs` (danh sách từng lần cho ăn kèm người cho ăn `fedByName`, người duyệt `approvedByName`, `workTaskId`, ảnh, trạng thái máng, `inFcrWindow` và `totals` với `medianUnitPrice`) và `GET /production-batches/{batchId}/weigh-rounds` (các ngày cân cả lô ≥ 80% đàn).
- Bổ sung bảo vệ lệch giá cực đoan (`> 3×` hoặc `< ⅓` so với đơn giá cũ, trả 409 `PRICE_JUMP_UNCONFIRMED` trừ khi gửi `confirmPriceJump: true`; biến động giá thị trường thông thường trong biên độ 3× lưu mượt không hỏi lại) và endpoint sửa giá hàng loạt có kiểm toán `POST /feed-types/{id}/reprice-logs`.

Cập nhật 01/12/2026 (sửa sau review):
- Trạng thái việc cho ăn còn mở: `LATE` khi hạn (`due_at`, không có thì `scheduled_at`) đã qua so với giờ nghiệp vụ hiện tại; chưa tới hạn là `OPEN`; `SUBMITTED`/`RETURNED` giữ nguyên.
- Việc đã duyệt mà số bao báo đổ = 0 (hoặc không có ô số) là đã xong (không tạo bản ghi theo thiết kế). `MISSING_LOG` chỉ khi báo đổ > 0 mà không có bản ghi ACTIVE.
- Việc có `work_task_specs.production_batch_id` bị gỡ (giao lại mục kế hoạch sau khi đã duyệt) vẫn thuộc lô qua bản ghi cho ăn (`daily_feed_logs.work_task_id`) hoặc `lot_feed_troughs`.
- `GET …/feed-logs`: `to` là cận trên thật (mặc định bây giờ); kỳ FCR truyền riêng `fcrFrom`/`fcrTo` để đánh dấu `inFcrWindow`; mặc định chỉ bản ghi ACTIVE, `includeVoided=true` để xem cả bản đã huỷ. `autoApproved` đọc từ sự kiện `AUTO_ACCEPT`.
- `reprice-logs`: lý do tối thiểu 5 ký tự; mặc định cập nhật luôn giá tham chiếu của loại thức ăn (`updateReferencePrice`, mặc định true) trong cùng giao dịch, có audit.

Các lần cho ăn theo lịch của đợt trong kỳ phải có bản ghi ACTIVE tương ứng trong kỳ. Hủy lịch chỉ loại các lần chưa đến hạn tại thời điểm hủy; các lần đã đến hạn, kể cả đúng mốc hủy, vẫn được kiểm tra. V10 lưu `cancellation_effective_at` theo giờ nghiệp vụ do máy chủ xác định. Với lịch hủy cũ không có mốc này, hệ thống không tự miễn kiểm tra các lần còn thiếu và không suy diễn thời điểm hủy từ `updated_at`. Lịch, thành viên và khối lượng được kiểm tra lại mỗi lần GET; xác nhận thức ăn không thay thế các điều kiện này.

## Lịch sử và tính nhất quán

V8 chỉ khởi tạo lịch sử cá thể cũ từ CUTOVER. Với đợt đã tồn tại trước CUTOVER, kỳ bắt đầu trước mốc đó được đánh giá là chưa biết đầy đủ lịch sử. Đợt mới có lịch sử từ những giao dịch nhập sau khi chức năng được triển khai. NULL batch trong lịch sử biểu diễn thời gian chưa phân đợt, không phải thiếu bản ghi.

API GET khóa hàng trang trại trong giao dịch giống các lệnh ghi hiện tại để các truy vấn đọc một bộ dữ liệu nhất quán. Không gọi dịch vụ ngoài trong giao dịch. Cơ chế này ưu tiên đúng dữ liệu; kỳ tối đa 366 ngày không tự giới hạn số cá thể/bản ghi, nên hiệu năng trên trang trại lớn còn cần đo kiểm.

Khi triển khai xuất bán/kết thúc nuôi ở phase tiếp theo, bắt buộc gọi hook đóng lịch sử thành viên. Không sửa migration đã áp dụng (V8/V9); mọi sửa đổi schema tiếp theo phải dùng migration mới.
