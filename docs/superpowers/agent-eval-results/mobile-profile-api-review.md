# Rà soát tab Tôi — Mobile Field

Phạm vi: tài khoản nhân viên hiện trường. Các đường dẫn dưới đây lược bỏ tiền tố `/api/v1`. Đối chiếu OpenAPI, controller/service và caller trên mobile; không mở quyền hoặc API nghiệp vụ mới.

| Nhu cầu | Backend / hiện trạng | Quyết định |
| --- | --- | --- |
| Xem hồ sơ, đổi tên và ngôn ngữ | `GET /auth/me`, `PATCH /auth/me`. API cho phép sửa riêng `displayName` hoặc `locale` của tài khoản đang xác thực. Mobile đã có chọn ngôn ngữ. | Thêm đổi tên hiển thị. Chỉ PATCH trường đã chỉnh, chỉ cập nhật tên từ phản hồi đúng tài khoản; không thay username, email, quyền hay membership. |
| Xem điểm tháng | `GET /worker-points?month=YYYY-MM`. Nhân viên chỉ nhận điểm của chính membership; một tháng không phát sinh vẫn có bản ghi với tổng 0 đối với nhân viên đang hoạt động. | Giữ API và sửa thẻ tóm tắt + màn chi tiết: không hiện 0 khi chưa có kết quả; có thử lại; giữ tổng đã xác nhận khi chỉ lỗi làm mới. |
| Đổi mật khẩu / đăng xuất | `POST /auth/change-password` và `POST /auth/logout` đã có luồng. `POST /auth/logout-all` là thao tác riêng, ảnh hưởng tất cả phiên. | Giữ luồng đang có. Không đưa đăng xuất mọi thiết bị vào footer hoặc tự dùng nó thay cho đăng xuất máy này. Cần yêu cầu riêng với cảnh báo rõ phạm vi. |
| Tùy chọn thông báo | `GET/PUT /notifications/preferences` theo membership. Mobile đã gọi khi đồng bộ cài đặt push; lúc đồng bộ lại, `withPush` có thể tự thêm PUSH. Backend dùng danh sách loại/kênh khi quyết định tạo inbox và gửi. | Chưa mở công tắc. Cần thống nhất thông báo nghiệp vụ nào không được tắt, xử lý việc tự bật lại PUSH, rồi kiểm tra các thay đổi từ thiết bị khác. API PUT thay cả cấu hình nên không dùng bản mặc định để lưu một trường. |
| Thiết bị & passkey | `/notification-installations/{id}` là vòng đời cài đặt kỹ thuật; các endpoint `/auth/passkey/*` phục vụ quản lý và đăng nhập passkey. | Không dùng endpoint cài đặt push làm danh sách phiên. Chưa thêm quản lý passkey trên mobile khi chưa nghiệm thu luồng đăng ký/xác thực native. |
| Chỉnh hồ sơ nhân viên trong trại, ca/công nhật | Quản lý hồ sơ người lao động theo membership là luồng chủ trại riêng. Tóm tắt ca/công nhật đã gỡ vì là mock; không đồng nhất lịch việc với chấm công. | Không đưa API quản trị hoặc tạo endpoint chấm công chỉ để điền thẻ này. Các chức năng triển khai ở lượt này không cần endpoint mới. |

Đổi tên yêu cầu kết nối mạng, không xếp vào hàng chờ. Tên đã xác nhận dùng chung cache theo ID tài khoản; dữ liệu điểm tiếp tục dùng phạm vi trại/membership do backend kiểm tra.

## Nghiệm thu

- Pixel 7 / Expo Go mặc định, tài khoản fixture loopback: ngoại tuyến và lỗi API không hiện điểm 0; thẻ hồ sơ và màn chi tiết đều báo chưa tải được; bấm tải lại thành công và hiện 0 từ bản ghi hợp lệ.
- Đổi tên: nút lưu khóa khi tên không đổi; tên được chấp nhận xuất hiện trên thẻ hồ sơ và thanh đầu. Tên bị từ chối giữ nguyên bản nháp, có thông báo lỗi và không ghi đè tên đã lưu trên UI.
- Bằng chứng tại `tmp/agent-android-clipboard`: `UX-profile-api-progress.png`, `UX-profile-points-error.png`, `UX-profile-points-detail-error.png`, `UX-profile-points-detail-zero.png`, `UX-profile-name-saved.png`, `UX-profile-name-error.png`.
- **341/341 mobile tests**, typecheck, ESLint các phần thay đổi và Lingui sync/missing đạt. Không chạy tích hợp backend/staging trong lượt này; không đổi mã backend và không deploy.
