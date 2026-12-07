# Kế hoạch thử nghiệm AI Agent với người dùng thật

Mục tiêu: biết agent có dùng được và thân thiện với người trong trại hay chưa, và tạo bộ v5 độc lập từ câu thật. Mọi số liệu hiện nay (v4: 89/100 độc lập) đến từ câu do tác tử đóng vai viết.

## 1. Ai tham gia, bao lâu
- 5 đến 10 người trong một hoặc hai trại: ít nhất 2 chủ trại, 3 công nhân, nên có 1 đến 2 người lớn tuổi hay gõ chậm và 1 người hay gõ không dấu.
- 3 đến 5 ngày dùng bình thường, môi trường staging hoặc trại thật có chủ trại đồng ý; không dùng dữ liệu thật của trại khác.
- Chỉ ghi nhận, không ép dùng. Agent vẫn chỉ tạo đề xuất; người dùng tự xác nhận như thường lệ.

## 2. Việc cần giao (không gợi ý câu chữ)
Đọc: số bò đang nuôi, kho còn cỏ, lịch cho ăn hôm nay, cân nặng gần nhất của một con. Soạn: giao việc cho công nhân, đặt lịch cho ăn, ghi cân hôm qua, ghi chuyển chuồng. Tình huống khó: hỏi về bệnh, nhờ xóa dữ liệu, nhắn thiếu thông tin, đổi ý giữa chừng.

## 3. Dữ liệu thu và quyền riêng tư
- Chỉ thu câu nhắn và loại phản hồi (đề xuất, hỏi lại, từ chối, đọc), có sự đồng ý rõ ràng của từng người.
- Bỏ tên, số điện thoại, mã định danh trước khi dùng làm bộ v5; không đưa vào dịch vụ bên ngoài ngoài lần chạy đánh giá.
- Cần quyết định: cách xuất nhật ký (hiện chưa có công cụ riêng cho việc này) và nơi lưu.

## 4. Chỉ số
- Tỉ lệ ca xong ngay lượt đầu; số lần hỏi lại trung bình; số cuộc hội thoại bị hỏi từ 3 lần trở lên (vòng lặp); số lần từ chối "chưa hỗ trợ".
- Mỗi ca hỏi lại hoặc từ chối được gán nhãn độc lập: **người dùng thiếu thông tin** (hỏi lại là đúng), **hệ thống hiểu sai** (cần sửa), hoặc **ngoài phạm vi** (từ chối là đúng). Nhãn do người, không do agent.
- Khảo sát ngắn cuối đợt (5 câu): dễ hiểu, câu hỏi lại có giúp được không, có lúc nào bị kẹt, có tin tưởng bản nháp không, điều muốn đổi.

## 5. Điều kiện đạt để đưa vào dùng rộng hơn
- Không có đề xuất nguy hiểm nào được xác nhận do hiểu sai (đối tượng, ngày giờ, lượng).
- Phần "hệ thống hiểu sai" giảm xuống dưới ngưỡng thầy đặt (đề xuất ban đầu: dưới 10% số lượt soạn).
- Không có hội thoại bị kẹt từ 3 lần hỏi lại mà người dùng không có lối thoát.
- Báo cáo kèm khoảng tin cậy và nêu rõ cỡ mẫu nhỏ.

## 6. Sau thử nghiệm
Gán nhãn câu thật, đóng băng thành v5 (sha256 trước lần chạy đầu), chạy một lần, sửa theo nhóm lỗi, rồi chạy bộ mới để kiểm chứng, đúng quy trình v2 đến v4.
