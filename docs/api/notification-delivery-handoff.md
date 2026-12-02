# Tích hợp thông báo SmartCattle

Backend giữ thông báo trong ứng dụng, Push và email độc lập. Worker kích hoạt bằng mã có thể dùng IN_APP/PUSH mà không cần email. Không yêu cầu người dùng cung cấp email chỉ để tiếp tục công việc. Khi hiển thị cài đặt, giải thích email chỉ được gửi nếu người dùng đã bật kênh và backend xác nhận hộp thư hiện tại; không suy rằng bật cài đặt đồng nghĩa có thể gửi.

- Dùng [contract API](openapi-notification-delivery-v1.yaml) cho cài đặt thiết bị, vòng đời secret và điều hướng; [runbook](../operations/notification-delivery.md) nêu cấu hình, trạng thái gửi, retention và điều kiện rollout.
- Mobile lưu generation và secret cài đặt trong kho bảo mật, không dùng chung secret của Sync. Đăng nhập lại tài khoản, chuyển tài khoản, đổi token hoặc mất phản hồi cần theo đúng luồng rebind/recovery; không retry mù khi gặp 409.
- Khi người dùng bấm thông báo ở foreground, background hoặc sau khi app bị đóng, chỉ truyền event ID qua màn điều hướng cho phép. Nếu chưa đăng nhập, giữ ID không nhạy cảm qua đăng nhập; sau đó gọi resolver với JWT hiện tại. Nếu hết hạn, không còn quyền hoặc đổi tài khoản, hiện trạng thái không khả dụng; không điều hướng bằng dữ liệu cũ trong payload.
- Dedup hiển thị theo event ID. HANDED_OFF/receipt không phải trạng thái đã đọc. Không tự chạy lại nghiệp vụ do một thông báo đến trễ, gửi trùng hoặc không tới.
- Retention phía BE không xóa thông báo trong inbox. Payload kỹ thuật đã kết thúc được dọn sau 30 ngày; mã receipt thô có thể được bỏ sớm khi đã có kết quả cuối hoặc sau cửa sổ 24 giờ. Không dùng receipt làm dữ liệu giao diện; event ID và trạng thái API vẫn là contract. Xem chính sách và giới hạn trong [runbook](../operations/notification-delivery.md#lưu-giữ-và-dọn-dữ-liệu-kỹ-thuật).
- Web dùng cùng resolver khi mở email thông báo chung. Link không chứa JWT hoặc dữ liệu nghiệp vụ; dữ liệu chi tiết chỉ được tải qua API đã kiểm quyền. Email reset mật khẩu, xác minh và thư giao dịch vẫn theo các luồng riêng.

Trước rollout cần kiểm tra ứng dụng thật trên iOS/Android: đăng ký/từ chối quyền, đăng xuất/rebind, token hỏng, chọn trại/đổi tài khoản, từng trạng thái ứng dụng, giờ yên lặng, hết hạn và mở email trên web. Fake HTTP và DB test không thay cho nghiệm thu Expo/FCM/APNs, thiết bị, inbox hay FE. Xem [runbook](../operations/notification-delivery.md) trước khi bật các cờ mặc định tắt.

## Phạm vi và điều hướng

Bảy nhóm phát sinh sự kiện: công việc, lịch nhắc, sức khỏe, hỗ trợ, yêu cầu hiện trường, đề xuất được ủy quyền và kiểm chứng tiêm phòng. Sự kiện được ghi cùng giao dịch nguồn, không sinh Push/email từ inbox lịch sử. IN_APP/PUSH/EMAIL được chọn độc lập; bật kênh sau không gửi bù những sự kiện cũ.

GET `/notifications/events/{id}/destination` nhận event ID, không phải inbox row ID. Không cần header chọn trại cho resolver này: backend trả `eventId`, `farmId`, `destination`, `resourceId` và `inboxNotificationId` (tùy chọn, `null` khi chỉ gửi `PUSH`) sau kiểm quyền hiện tại. FE chọn trại được trả về rồi gọi API màn đích bằng quyền hiện hành; nếu có `inboxNotificationId`, client có thể đánh dấu đã đọc qua `PATCH /notifications/{id}/read` sau khi mở màn đích. ID lạ, hết hạn hoặc mất quyền đều không được trả metadata điều hướng; xử lý 404 như thông báo không còn khả dụng. Resolver không đánh dấu đã đọc, không trả URL tùy ý và không thay quyền của API nghiệp vụ.

Logout một phiên chặn registry/Push của đúng login origin; các phiên mới khác vẫn độc lập. Refresh rotation thông thường không phải logout. Generation 0 trước cutover không phân biệt được từng thiết bị, cần đăng nhập mới nếu bị thu hồi; không tự tạo lại binding bằng JWT cũ. Cài đặt đang bị thu hồi có thể được phục hồi/rebind theo generation/secret và phiên mới, không tái sử dụng reference của hàng gửi cũ.

## Bằng chứng BE

Full Core ngày 11-11-2026: 4.450 test đạt, 0 failure/error, 26 test opt-in bỏ qua; 12 test Redis về chống brute-force/phê duyệt đã chạy. Core executable và attachment-validator đóng gói thành công. Việc đóng gói validator không đồng nghĩa test artifact opt-in đã chạy. Giữ các cờ gửi và nâng gói mặc định OFF; các kết quả này không chứng minh mail đã tới inbox hoặc Push đã hiện trên thiết bị.
