# Trạng thái việc thống nhất (P0)

Ngày: 29/11/2026 · Trạng thái: đã làm, đã kiểm thử (chưa commit) · Phạm vi: core-service, packages/task-core, web chủ trại, app hiện trường

## 1. Vấn đề (số liệu 13–28/11, 315 việc)

- 56 file ở web/app tự suy trạng thái từ `status` + `review_state`; mỗi nơi hiểu một kiểu (lỗi "Đang: Cho ăn chiều").
- Ba nghĩa "trễ": server trừ điểm khi quá hạn xong; web chấm đỏ khi quá giờ bắt đầu; app "Trễ" khi quá giờ bắt đầu.
  5/51 việc đã bắt đầu bị client báo trễ mà không bị trừ.
- Nộp muộn (sau hạn) trước lượt quét 5 phút thì không bao giờ bị tính, dù đã trễ.
- App không tự tải lại khi mở lại từ nền; thay đổi duyệt chưa ghi vào sổ đồng bộ.

## 2. Nguyên tắc

- DB giữ sự thật gốc (không thêm cột). **Server tính** giai đoạn và độ trễ lúc đọc, trả kèm giờ server.
- Web/app chỉ hiển thị. Riêng app khi mất mạng được tự chuyển giai đoạn **theo đồng hồ** (Sắp tới → Chưa bắt đầu →
  Quá hạn) từ mốc giờ server gửi, hiệu chỉnh lệch đồng hồ; không bao giờ tự đoán giai đoạn do người tạo ra.
- Logic dùng chung web/app nằm ở `packages/task-core` (như `support-core`).

## 3. Định nghĩa

| phase | Điều kiện (thứ tự ưu tiên) |
|---|---|
| CANCELLED | status CANCELLED |
| DONE | status COMPLETED |
| SUBMITTED | review SUBMITTED |
| RETURNED | review RETURNED |
| BLOCKED | đã báo kẹt, việc còn mở |
| IN_PROGRESS | status IN_PROGRESS |
| DUE | PLANNED, đã tới giờ bắt đầu |
| UPCOMING | PLANNED, chưa tới giờ |

| lateness.kind | Điều kiện | Điểm |
|---|---|---|
| OVERDUE | đã bị trừ điểm trễ; hoặc còn mở (chưa xong/chưa nộp) mà quá hạn xong (hạn làm lại nếu bị trả lại) | −1 / −2, một lần |
| START_LATE | không OVERDUE; bắt đầu sau giờ hẹn, hoặc chưa bắt đầu khi đã qua giờ hẹn | không |
| NONE | còn lại | không |

`charged` = đã có dòng trừ trễ; `excused` = chủ đã miễn. Chữ "Trễ" và chấm đỏ chỉ dùng cho OVERDUE chưa miễn.
Nộp sau hạn: trừ ngay lúc nộp (không chờ lượt quét), cho người được giao — như lượt quét.

## 4. API

`GET /work-tasks/phases?ids=…` (tối đa 200): `{serverTime, items:[{taskId, phase, startsAt, dueAt,
lateness:{kind, minutes, charged, excused}}]}`. Chủ trại: mọi việc của trại; nhân viên: việc được giao hoặc cùng làm.

## 5. Rủi ro và cách phòng

| Rủi ro | Phòng |
|---|---|
| Tính sai ở một chỗ → sai khắp nơi | Test bảng cho từng dòng mục 3; chạy song song cách cũ/mới ở UAT, ghi log khác biệt |
| App offline "đóng băng" | Gửi mốc giờ; `rollForward` trong task-core |
| Lệch đồng hồ điện thoại | `serverTime` → độ lệch; tính theo giờ server |
| Web/app cập nhật lệch ngày | Chỉ thêm API mới, không đổi trường cũ; phát hành cùng ngày |
| Đổi nghĩa "trễ" | Không tính lại điểm cũ |
| Danh sách chậm hơn | Một truy vấn theo danh sách id, có chỉ mục |

## 6. Kiểm thử

Unit test bảng giai đoạn/trễ (Java + task-core); integration: phạm vi nhân viên/chủ, nộp muộn bị trừ ngay, sổ đồng bộ;
UAT: web (Việc hôm nay, Đội còn trống), API, kịch bản offline của app (rollForward).
