# UC03 — Quản lý nhân viên trang trại

Base path `/api/v1`. Mọi request cần Bearer token và `X-Farm-Id` trùng
`{farmId}` trên URL. Chỉ `FARM_OWNER` đang hoạt động của chính trang trại đó
được thao tác; `SUPER_ADMIN` không có quyền xem/chỉnh dữ liệu nhân viên qua API này.

| Thao tác | Route | Kết quả |
| --- | --- | --- |
| Danh sách | `GET /farms/{farmId}/workers?page=0&size=20` | `data.items`, `data.page`; tối đa 50/trang |
| Chi tiết | `GET /farms/{farmId}/workers/{membershipId}` | Worker và `version` hiện tại |
| Tạo mới | `POST /farms/{farmId}/workers` | HTTP 201; tạo user chưa kích hoạt + membership `FIELD_WORKER`, đồng thời xếp thư mời |
| Gửi lại thư mời | `POST /farms/{farmId}/workers/{membershipId}/invitation` | Xoay token mời và gửi liên kết mới; token cũ không còn hiệu lực |
| Nhận lời mời | `POST /auth/worker-invitations/accept` | Công khai; nhân viên tự đặt mật khẩu, sau đó đăng nhập riêng |
| Bật/tắt | `PATCH /farms/{farmId}/workers/{membershipId}/status` | Cập nhật membership, `version` tăng; `409` nếu version cũ/trạng thái không đổi |

Tạo mới: `{"username":"worker01","email":"worker@example.com","displayName":"Nguyễn Văn A"}`.
Chủ trại **không** cấp mật khẩu tạm. Tài khoản mới bị vô hiệu hóa và chưa xác minh
email cho đến khi nhân viên dùng liên kết mời một lần (24 giờ) để tự đặt mật khẩu.
Response không chứa token hay mật khẩu; `invitationPending=true` cho biết chưa nhận
lời mời. `POST /auth/worker-invitations/accept` nhận `{"token":"...","password":"..."}`
và không tự đăng nhập; nhân viên đăng nhập sau khi chấp nhận thành công.
Email/username đã tồn tại trả
`409`; hệ thống **không** tự gắn tài khoản có sẵn vào trang trại.
Username không chứa khoảng trắng hoặc `@` để không nhập nhằng với email khi đăng nhập.

Bật/tắt: `{"active":false,"expectedVersion":0}`. Chỉ membership của trang
trại thay đổi; tài khoản toàn cục và membership ở trang trại khác không đổi.
Khi tắt, JWT hiện có vẫn có thể xác thực tài khoản nhưng không còn quyền nghiệp
vụ tại trang trại; sync binding bị từ chối. Backend tăng `sync_scope_version`
trong cùng giao dịch và ghi sự kiện audit `FARM_MEMBERSHIP`. FE/mobile phải
ẩn quyền và xóa dữ liệu offline không còn được phép truy cập; kiểm thử hành vi
UI/mobile này chưa được thực hiện.

Không cho sửa email/mật khẩu của nhân viên từ màn hình chủ trại: người dùng tự
đổi thông tin tài khoản của mình. Việc mời tài khoản đã tồn tại chưa thuộc UC03
hiện tại. Xem [OpenAPI](openapi-farm-workers-v1.yaml) cho schema/lỗi chi tiết.
