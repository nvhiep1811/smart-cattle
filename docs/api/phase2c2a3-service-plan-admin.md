# Phase 2C.2a.3 — Quản trị danh mục và tạo gói chưa công khai

## API

- `GET /api/v1/admin/service-plans`: xem toàn bộ gói, gồm ACTIVE, DISABLED và gói cũ chưa cấu hình đủ. Mỗi phần tử gồm `plan` và `status`; `plan` có cấu trúc như catalog nhưng currency/kỳ hạn có thể null ở dữ liệu cũ. Gói mặc định đứng trước, sau đó theo code.
- `POST /api/v1/admin/service-plans`: tạo gói trả phí không phải mặc định, luôn ở trạng thái DISABLED. Trả 201 với `data: {plan, status}`. Việc tạo không tự xuất bản hoặc áp gói vào trang trại.

Cả hai yêu cầu quyền nền tảng SUPER_ADMIN. Chủ trang trại và nhân viên không có quyền quản trị catalog. JWT filter đọc vai trò hiện tại từ tài khoản; service cũng kiểm tra quyền bằng method security.

## Cấu hình đầu vào

`code`, `name`, `price`, `currency`, `billingPeriodMonths`, `features`, `limits` đều bắt buộc.
Code gồm 2–50 ký tự in hoa/chữ số/gạch dưới, bắt đầu bằng chữ cái; không sửa code khi trùng mà trả CONFLICT (409).
Tên không rỗng, tối đa 150 ký tự và được bỏ khoảng trắng hai đầu khi lưu. Giá nguyên đồng dương, tối đa 17 chữ số; currency VND. Kỳ hạn là số tháng lịch dương.

Features gồm tối đa 100 chuỗi không rỗng, mỗi chuỗi tối đa 200 ký tự. Limits có tối đa 100 khóa, tên khóa bắt đầu bằng chữ thường và gồm chữ/số/gạch dưới, tối đa 50 ký tự; giá trị là số nguyên không âm. Hai trường là metadata mô tả, không tự cấp/chặn quyền nghiệp vụ. Danh sách rỗng không có nghĩa được sử dụng không giới hạn.

Ngôn ngữ giao diện không đổi tiền thanh toán. Name/features hiện lưu theo nội dung quản trị viên nhập; bản dịch nội dung catalog cần thiết kế thêm khi triển khai quản trị nội dung song ngữ.

## Ghi nhận thay đổi

V20 tạo `service_plan_audit_logs`, lưu plan_id, actor_id, action CREATE_DRAFT, detail cấu hình đầu vào, created_at UTC. Gói và audit được ghi trong cùng transaction. Code trùng không sinh thêm gói/audit. Không có endpoint xóa audit.

## Phần còn lại của UC38

Vòng đời chỉnh sửa, công khai/ngừng cung cấp gói và kiểm soát cập nhật đồng thời đã được hoàn thiện trong `2C.2a.4`. Việc áp dụng thay đổi vào subscription hiện có vẫn chưa được tự động hóa; subscription tiếp tục giữ dữ liệu hiện tại khi catalog bị vô hiệu hóa. Chưa đổi gói mặc định và chưa seed giá thương mại. Trước khi mở checkout cần hoàn thiện quy trình tạo đơn, snapshot giá/kỳ hạn/quyền lợi, thanh toán và webhook xác minh.
