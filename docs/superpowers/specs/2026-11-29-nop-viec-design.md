# Nộp việc · mọi việc cùng một khuôn (app hiện trường)

Ngày: 29/11/2026 · Trạng thái: đã làm, đã kiểm thử (chưa commit) · Bản mẫu: canvas "App hiện trường · Nộp việc"
· Phạm vi: core-service (API lịch sử), app hiện trường

## 1. Vấn đề

- Bước cuối (Ảnh bao) có nút "Nộp" luôn: không có chỗ xem lại trước khi nộp, nộp xong không báo gì.
- Mỗi loại việc một kiểu: đầu màn, tên tab ("Đã làm" / "Đã chụp" / "Không thấy"), nút ("Cho ăn từng bước",
  "Kiểm tra từng con"…), "Chi tiết" dồn một dòng chấm.
- Không xem được lịch sử các lần nộp / trả lại / đạt của một việc.
- Việc theo bước không có danh sách bò (Dọn chuồng, Máng nước, Tiêm, Kiểm kho) mở nhầm màn "làm từng con".

## 2. Khuôn chung

| Phần | Quy tắc |
|---|---|
| Màn việc | Tên 1 dòng; dòng trạng thái chỉ khi đã có chuyện (đang làm, đã nộp, trả lại, đạt, báo kẹt); THÔNG TIN mỗi thứ một dòng (Giờ, Vị trí, Lô, Số con, Thức ăn/Vắc-xin/Thuốc, Định mức/Liều); CÔNG VIỆC một dòng (Các con n/N hoặc Các bước n/N); LỊCH SỬ |
| Nút màn việc | Bắt đầu làm · Mở lúc HH:MM · Làm tiếp · (việc không có bước) Xong |
| Đầu màn làm việc | `RunHeader`: dòng nhỏ (việc · giờ · nơi · số con), tên bước/số thẻ, n/N, thanh đoạn (>12 bước: một thanh liền) |
| Dòng | `ValueRow`: nhãn trái, MỘT thứ bên phải (giá trị hoặc xấp ảnh `PhotoPile`), cột mũi tên; cao 56; hairline tràn mép |
| Bước cuối | Nút của bước cuối là **Nộp** (không có màn Xem lại); trước khi nộp ‹ để lật lại bước |
| Sau khi nộp | Quay về màn việc; dòng trạng thái: Đã nộp · chờ duyệt · giờ, hoặc Chờ mạng · tự gửi khi có mạng (hàng đợi offline) |
| Xem lại | Chạm Các bước n/N: mở lại đúng các màn bước, chỉ xem (lật Tiếp, cuối Đóng; ảnh lấy từ server), hoặc Nộp lần n trong Lịch sử |
| Bị trả lại | Lời nhắn chủ trại ở đầu bước 1 khi Làm tiếp |
| Tab danh sách bò | Còn / Xong / Bỏ qua cho mọi loại |
| Ảnh | Lưới 3 cột; dấu ✓ đã gửi, vòng xoay đang gửi, ! chưa gửi; gửi ngầm khi chụp |

## 3. API mới

`GET /work-tasks/{id}/history` → `[{event, attempt, actorName, note, submitted, at}]`, mới nhất trước. Chủ trại: mọi
việc của trại; nhân viên: việc được giao hoặc cùng làm (việc người khác: 404). `attempt` đánh số lần nộp; quyết định
mang số lần nộp nó xét. HAND_IN giữ nguyên những gì đã nộp lần đó (mở ra xem trong Lịch sử).

## 4. Cách tách THÔNG TIN

Server ghép mô tả việc theo kế hoạch theo thứ tự cố định (CarePlanDayService): chuồng · lô (tên lô có " · " riêng)
· "N con" · vật tư · lượng. App (`utils/taskFacts.ts`) tìm "N con" làm mốc để tách; mô tả khác giữ nguyên thành Ghi chú.
Nếu đổi cách ghép ở server phải sửa test `taskFacts.test.ts`.

## 5. Kiểm thử

- Backend: `TaskAcceptanceIntegrationTest#aWorkerReadsTheirTasksHandInsAndDecisionsNewestFirstAndNobodyElsesHistory`
  (đỏ 404 → xanh), cả lớp chạy lại.
- App: `taskFacts.test.ts`, `stepSummary.test.ts`; typecheck, lint, test, expo export ios.
- UAT trên dev (Playwright, 390×844): Cho ăn sáng bị trả lại (Lịch sử thật: Nộp lần 1 17:33, Trả lại 17:36), Tiêm LMLM
  (Vắc-xin/Liều), Kiểm tra đàn (màn việc + từng con), Dọn chuồng trọn luồng: Bắt đầu làm → chụp → Tiếp → Xem lại → Nộp →
  Đã nộp → màn việc "Đạt" + Lịch sử.
- Lỗi bắt được khi UAT và đã sửa: ảnh gửi xong làm màn tự nhảy bước (giờ giữ bước đang mở đến khi bấm Tiếp); xem lại ngay sau khi nộp mở ở bước cuối (giờ luôn từ bước 1).

## 6. Quyết định: bỏ bước Xem lại (29/11, người dùng duyệt)

Màn Xem lại trước Nộp bị bỏ: mỗi bước người làm vừa tự thấy, nộp sai vẫn sửa được (chủ duyệt/trả lại), việc 1 bước
thành 2 màn. Xem lại = lật lại các bước (trước khi nộp bằng ‹, sau khi nộp bằng Các bước hoặc Lịch sử). Màn Đã nộp riêng
cũng bỏ: về thẳng màn việc. UAT lại: Cho ăn chiều trọn luồng 1/3 → 3/3 Nộp → màn việc Đạt + Lịch sử; lật lại 1/3 → 3/3 Đóng.
