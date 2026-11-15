# Hai luồng hỗ trợ

Quyết định: giữ cả ticket và hội thoại hỗ trợ; không gộp bảng, chuyển dữ liệu hoặc ngừng tạo một luồng.

| Nội dung | Ticket hỗ trợ | Hội thoại hỗ trợ |
| --- | --- | --- |
| Mục đích | Theo dõi một vấn đề cần xử lý và xác nhận kết quả | Trao đổi trực tiếp với bộ phận hỗ trợ, không có quy trình xử lý ticket |
| API người dùng | `/api/v1/support-tickets` | `/api/v1/support-conversations` |
| Dữ liệu chính | Tiêu đề, nội dung, loại TECHNICAL/ACCOUNT/BILLING/OTHER, mức ưu tiên | Nội dung mở đầu và các tin nhắn có thứ tự |
| Quy trình đã có | OPEN → IN_PROGRESS → RESOLVED → CLOSED; mở lại/xác nhận, lịch sử, phân công admin, đánh giá theo contract | Tạo hội thoại, danh sách/chi tiết, gửi và phân trang tin nhắn; không có trường trạng thái giải quyết, SLA hay đánh giá ticket |
| Tệp đính kèm | Dùng luồng attachment riêng, gắn vào ticket/tin nhắn sau kiểm tra | Cùng hạ tầng attachment, nhưng mục đích và binding tài nguyên riêng |

## Tích hợp đúng phạm vi

- FE nên phân biệt “Gửi yêu cầu hỗ trợ” và “Trao đổi với hỗ trợ”. Đây là định hướng nhãn UI; tài liệu này không xác nhận FE đã thực hiện.
- Không tạo đồng thời ticket và conversation chỉ từ một lần bấm gửi. Backend hiện không tự chuyển đổi hoặc đồng bộ hai luồng. Nếu người dùng muốn mở ticket từ một trao đổi, họ tạo ticket riêng; không tự gán trạng thái ticket cho conversation.
- Cả hai vẫn yêu cầu phiên đăng nhập, membership hiện tại và đúng trại. Người dùng đọc luồng của chính mình; Owner không mặc nhiên được đọc trao đổi riêng của nhân viên chỉ vì sở hữu trại. Bộ phận quản trị dùng API admin và kiểm quyền riêng.
- Hỗ trợ vẫn dùng được khi gói dịch vụ ở READ_ONLY theo policy đã duyệt; điều đó không mở lại chat nội bộ hoặc nghiệp vụ chăn nuôi. Giới hạn gửi, kiểm quyền và kiểm tra tệp vẫn áp dụng.
- Email không phải điều kiện tạo/đọc/trả lời hỗ trợ. Receipt ticket chỉ gửi tới mailbox có bằng chứng xác minh hiện tại; Worker kích hoạt bằng mã nhưng không có email vẫn dùng hỗ trợ trong ứng dụng. Email gửi bộ phận hỗ trợ là kênh thông báo riêng, không thay bản ghi ticket.
- Giữ `Idempotency-Key` cho lần gửi lại cùng lệnh và xử lý lỗi theo contract. Không suy diễn một timeout thành đã gửi thất bại rồi tự tạo luồng khác.

Đối chiếu nguồn: `domain/support/dto/SupportTicketDtos.java`, `SupportConversationDtos.java`, các controller/service tương ứng, `SupportTicketEmailPublisher` và `FarmCommandGuard.executeSupport`. Đường dẫn đều nằm dưới `services/core-service/src/main/java/com/smartcattle/core_service/`.

Không bổ sung cam kết thời gian phản hồi, tự động chuyển ticket, đồng bộ email hai chiều hoặc push delivery guarantee: các khả năng đó không được xác nhận bởi thay đổi này.
