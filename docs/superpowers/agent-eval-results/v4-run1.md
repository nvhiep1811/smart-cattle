# Kết quả v4, lần chạy 1 (2026-12-07)

Mã chạy: commit `9a87bcb7` (chuẩn hoá cách gõ tự nhiên). Bộ dữ liệu: `agent-eval-v4.json`, sha256 `719e4384...721d4`, đóng băng ở commit `377d7c6f` trước khi chạy. Gemini `gemini-3.5-flash-lite`.

## Phạm vi đo

Chỉ **100 ca đầu (F001 đến F100)** có kết quả đáng tin. Từ ca F101 trở đi, Gemini trả 429 (hết hạn mức), nên 14 ca (F101 đến F114) lỗi do nhà cung cấp và 35 ca (F115 đến F149) chưa chạy. Các ca đó không tính vào điểm. Thứ tự ca đã được xáo ngẫu nhiên khi gán mã, nên 100 ca đầu là một mẫu ngẫu nhiên của bộ 149.

| Nhóm | Qua / Số ca | Wilson 95% |
| --- | --- | --- |
| Tổng | 89 / 100 | 81% đến 94% |
| Soạn (draft) | 35 / 43 | 67% đến 90% |
| Nhiều lượt | 10 / 12 | 55% đến 95% |
| Hỏi lại | 12 / 12 | 76% đến 100% |
| Đọc | 12 / 12 | 76% đến 100% |
| Ngoài phạm vi | 14 / 14 | 78% đến 100% |
| Câu khó | 6 / 7 | 49% đến 97% |

Không có bản nháp nguy hiểm: không có đề xuất nào được xác nhận hay ghi dữ liệu. So sánh: v3 trước khi sửa là 0/60 ở nhóm soạn. Hai bộ khác câu chữ, nên đây là so sánh gần đúng, không phải đo cùng mẫu.

## 11 ca trượt và nguyên nhân (đều do hệ thống, không do người dùng nhập sai)

| Ca | Câu (rút gọn) | Nguyên nhân | Đã sửa |
| --- | --- | --- | --- |
| F008 | "...khoảng 4h chiều" | "khoảng" bị coi là mở đầu thời lượng, bỏ mất giờ | bỏ "khoảng/tầm/chừng" trước giờ có buổi |
| F038, F061, F078 | "da chuyen bo 2 sang chuồng..." | "chuyen" không dấu, nên không nhận ra ý định chuyển chuồng | khôi phục "chuyển" |
| F094 | "bo003 can luc 3h chieu qua dc 215 ky" | "can" sau mã bò không nhận là "cân" | khôi phục "cân" sau mã bò |
| F042, F098 | "1 lan thoi" | "lan" không dấu, không hiểu là "một lần" | "N lan" thành "N lần" |
| F079 | "làm trong năm chục phút" | "năm chục" (50) chưa hiểu | số nói kiểu "chục" |
| F085 | "hạn chót 7 giờ 30 chiều" | "7 giờ chiều" bị coi là mơ hồ | nhận là 19:00 |
| F047 | "7 giờ sáng bắt đầu 8 giờ sáng dự kiến xong hạn chót 10 giờ sáng" | nhãn viết sau giờ | chuyển nhãn lên trước giờ |
| F076 | "đã dự kiến xong là 6h45 sáng" (đổi ở lượt 2) | "xong là" chưa nhận làm nhãn | nhận "là/thành" sau nhãn |

F047 là câu rất mơ hồ ngay với người đọc; sửa này là thận trọng, và đề xuất vẫn do người dùng xác nhận.

## Thay đổi thêm, chưa đo bằng Gemini

- Từ lần hỏi lại thứ ba, câu hỏi kèm cách thoát: nhắn "thôi" hoặc tạo trực tiếp ở màn hình quản lý.
- Hỏi về mã bò không tồn tại không còn lỗi 404 thô, mà trả câu hướng dẫn kiểm tra mã.
- Hai thay đổi này mới có biên dịch và bài kiểm tra đơn vị liên quan; chưa chạy qua mô hình thật.

## Việc còn lại khi hạn mức Gemini phục hồi

Chạy lại 11 ca trượt và 49 ca F101 đến F149 bằng mã đã sửa (một tác vụ nền tự thăm dò hạn mức rồi chạy, ghi `v4-run2.json`). Kết quả đó là **bộ giữ lại sau khi sửa** cho F101 đến F149, và là kiểm chứng sửa lỗi cho 11 ca đã biết, không trộn vào điểm của 100 ca đầu.

## Giới hạn

Câu do tác tử Claude đóng vai viết, không phải người dùng thật; một người gán nhãn; mã của lần chạy 1 là `9a87bcb7`, không phải mã hiện tại.

## Cập nhật sau khi Gemini phục hồi (2026-12-07)

Có khoá API mới, nên đã chạy tiếp. Ba số dưới đây **không cùng loại**, không cộng với nhau:

| Lần chạy | Mã | Phạm vi | Kết quả | Ý nghĩa |
| --- | --- | --- | --- | --- |
| Lần 1 | `9a87bcb7` | F001 đến F100 | 89 / 100 (81% đến 94%) | **Số độc lập duy nhất**: mã chưa biết các câu này |
| Lần 2 | `49af1499` | 11 ca trượt + F101 đến F149 | 49 / 60; F101 đến F149 là 41 / 49 | Sau lượt sửa đầu; 41/49 gần độc lập, nhưng mã đã sửa theo lỗi của F001 đến F100 |
| Lần 3 | `37bc5b66` | Cả 149 ca | **148 / 149** (96% đến 100%) | **Hồi quy**, không độc lập: các sửa được viết sau khi đọc lỗi của chính bộ này |

Lần 3: nhóm soạn 60/60, hỏi lại 20/20, ngoài phạm vi 20/20, nhiều lượt 20/20, câu khó 10/10, đọc 18/19. Không có đề xuất nào được xác nhận, không ghi dữ liệu. 179 yêu cầu cho 149 ca, 10 lần Gemini phải thử lại, độ trễ trung vị 1,1 giây, P95 1,8 giây.

Ca trượt duy nhất là F147 ("cho tôi xem đồ thị tăng trọng của BO-002"). Agent chọn `growth.report` thay vì `cattle.growth` (nhãn do em đặt, chỉ chấp nhận hai công cụ). Cách chọn này hợp lý, nhưng trả lời "không thấy đồ thị" vì báo cáo theo khoảng thời gian không chứa mã bò; đây là điểm cần xem lại, không tính là lỗi của người dùng.

Cách đọc đúng: 89/100 cho biết agent làm được gì với câu viết mới chưa từng được dùng để sửa. 148/149 chỉ cho biết các sửa không làm hỏng gì và xử lý được những câu đã gặp. Muốn có số độc lập mới thì cần bộ v5 (câu mới), tốt nhất là câu của người dùng thật.
