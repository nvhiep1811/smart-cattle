# Bàn giao lô (đổi người phụ trách)

Ngày: 29/11/2026 · Trạng thái: đã làm, đã kiểm thử (chưa commit) · Phạm vi: core-service, web chủ trại, app hiện trường

## 1. Vấn đề

Đổi người phụ trách lô hiện chạy ba bước rời nhau: lưu người (giao dịch 1), chuyển từng việc (mỗi việc một giao dịch),
giao trước 7 ngày. Hỏng giữa chừng thì người đã đổi mà việc nằm một nửa ở người cũ; màn hình báo "Chưa lưu được" dù đã
lưu một phần. Mã chống gửi trùng của từng việc dựng từ (việc, người nhận), nên đổi qua lại hai lần thì trùng mã và bị
từ chối. Luật "1 người chỉ phụ trách 1 lô" chưa được kiểm ở đâu.

## 2. Nguyên tắc

- Một lần bấm Lưu là **một lần bàn giao**: hoặc trọn vẹn, hoặc không đổi gì.
- Mã chống gửi trùng gắn với **lần bàn giao** (client gửi Idempotency-Key); bấm lại cùng mã thì nhận lại đúng kết quả.
- Trùng giờ không làm hỏng lệnh: việc đó để chủ giao tay và được nói rõ.
- Luật nghiệp vụ chặn ở server và ở cơ sở dữ liệu, giao diện chỉ hiển thị.

## 3. Mô hình dữ liệu (V235)

- `lot_handovers`: một lần bàn giao (lô, người cũ, người mới, từ ngày, cách xử lý việc quá giờ, số việc mỗi loại,
  ai, lúc nào).
- `lot_handover_items`: số phận từng việc: `MOVED`, `SHARED`, `KEPT_STARTED`, `KEPT_OVERDUE`, `KEPT_ASSIGNED`,
  `LEFT_BUSY`, `TAKEN_BACK`; người cũ, người mới, phiên bản việc sau khi chuyển.
- Trigger trên `lot_keepers`: một người không phụ trách hai lô đang nuôi trong cùng khoảng ngày (chốt chặn cuối).

## 4. Các trường hợp và cách xử lý (đã chốt)

| # | Trường hợp | Xử lý |
|---|---|---|
| 1 | Chọn người đang giữ lô khác | 409 `KEEPER_TAKEN`, nêu tên lô; web khoá người đó |
| 2 | Người đã nghỉ / không phải nhân viên hiện trường | 400 |
| 3 | Bỏ trống | Không cho: lô đang nuôi phải có người (đã chốt) |
| 4 | Chọn đúng người hiện tại | Không đổi gì (web tắt nút Lưu) |
| 5 | Ngày hiệu lực đã qua | 400 |
| 6 | Ngày hiệu lực tương lai | Việc từ ngày đó chuyển, trước đó giữ người cũ |
| 8–10 | Đổi/thêm người phụ, phụ lên chính | Việc theo người chính mới; người còn lại thành người cùng làm (`SHARED`) |
| 12, 18 | Việc chưa bắt đầu, chưa tới giờ | `MOVED` |
| 13, 14, 15 | Đang làm / đã nộp / bị trả lại | `KEPT_STARTED`, giữ người cũ (đã chốt cho #15) |
| 17 | Việc hôm nay quá giờ chưa làm | Mặc định `KEPT_OVERDUE` (đã chốt). Chủ chọn "Giao cho …" thì chuyển cho người mới làm tiếp; phương pháp chạy từ ngày nhập lô nên việc đã quá **hạn xong** vẫn tính trễ cho người phụ trách lúc trễ (−1, một lần), người mới không bị tính; việc mới quá giờ bắt đầu thì chưa ai trễ |
| 19, 20 | Việc lẻ (ngoài lịch lô) không bị đụng tới; việc trong lịch chủ đã giao tay cho người khác | `KEPT_ASSIGNED`, không tự chuyển |
| 23 | Người mới trùng giờ | Thử người phụ; không ai rảnh: `LEFT_BUSY`, giữ người cũ để chủ giao tay |
| 26 | Bấm Lưu hai lần cùng mã | Trả lại kết quả cũ |
| 27 | Hai nơi cùng đổi | Client gửi `basedOn` (người phụ trách nó đang thấy); khác thực tế thì 409 `KEEPERS_CHANGED` |
| 28 | Người cũ bắt đầu đúng lúc | Khoá trại tuần tự hoá; việc đã bắt đầu là `KEPT_STARTED` |
| 29 | Đổi qua lại nhiều lần | Mỗi lần một bàn giao, luôn thành công |
| 31 | Người cũ làm offline việc đã chuyển | Khi người cũ bấm Bắt đầu (REST hoặc đồng bộ) và người mới chưa bắt đầu: việc về lại người cũ (`TAKEN_BACK`); người mới đã bắt đầu thì 409 `TASK_REASSIGNED` (đã chốt) |
| 34 | Lô đã kết thúc | 409, không đổi người |
| 38 | Người nhận bò đang giữ lô khác | Lô mới không tự gán người đó; lô để trống chờ chủ chọn (đã chốt) |
| 39 | Người phụ trách nghỉ việc | Cho nghỉ kèm người nhận việc: lô bàn giao cho người đó (theo luật #1); không có người nhận thì 409 `KEEPER_HAS_LOT` |
| 45 | Lỗi giữa chừng | Cả lần bàn giao quay lại như cũ |
| 46 | Giao trước 7 ngày lỗi sau khi bàn giao | Bàn giao vẫn thành công; lần chủ mở Việc hôm nay sẽ giao tiếp |

Để sau: #24/#40 xin nghỉ và người làm thay (giai đoạn 2, dùng chung lệnh bàn giao), thông báo tóm tắt một dòng
("Bạn phụ trách lô X") thay cho thông báo từng việc.

## 5. API

- `POST /production-batches/{id}/keepers/preview` (chủ trại): như PUT nhưng không ghi; trả `Handover` dự kiến.
- `PUT /production-batches/{id}/keepers` (chủ trại, `Idempotency-Key` nên có): body
  `{membershipIds, fromDate, overdue?: KEEP|MOVE, basedOn?: [membershipId]}`; trả
  `Handover {id, moved, kept, shared, left, items[{taskId,title,scheduledAt,fromMembershipId,toMembershipId,outcome}], keepers[]}`.
- `GET /lot-keepers` (chủ trại): người phụ trách hiện tại của mọi lô đang nuôi (để web khoá người đang giữ lô khác).
- Mã lỗi mới: `KEEPER_TAKEN`, `KEEPERS_CHANGED`, `TASK_REASSIGNED`, `KEEPER_HAS_LOT` (409).

## 6. Giao diện

- Web, hộp Người phụ trách: người đang giữ lô khác bị khoá kèm tên lô; dưới danh sách là tóm tắt xem trước
  (chuyển · giữ · cần giao tay) và lựa chọn "Việc quá giờ: Giữ người cũ | Chuyển" khi có; Lưu dùng một mã chống gửi
  trùng cho tới khi thành công; lỗi hiển thị theo mã.
- App hiện trường: `TASK_REASSIGNED` hiện "Việc đã chuyển cho …" và bỏ việc khỏi danh sách.

## 7. Kiểm thử

Tích hợp (DB test): từng dòng ở mục 4. UAT trên dev: dữ liệu seed ở `reports/db-backups/seed_handover_2026-11-29.py`,
kịch bản ở `docs/superpowers/plans/2026-11-29-ban-giao-lo.md`.
