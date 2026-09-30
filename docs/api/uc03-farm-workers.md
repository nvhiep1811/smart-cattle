# UC03 — Quản lý nhân viên trang trại

Base path `/api/v1`. Mọi request cần Bearer token và `X-Farm-Id` trùng
`{farmId}` trên URL. Chỉ `FARM_OWNER` đang hoạt động của chính trang trại đó
được thao tác; `SUPER_ADMIN` không có quyền xem/chỉnh dữ liệu nhân viên qua API này.

| Thao tác | Route | Kết quả |
| --- | --- | --- |
| Danh sách | `GET /farms/{farmId}/workers?page=0&size=20` | `data.items`, `data.page`; tối đa 50/trang |
| Chi tiết | `GET /farms/{farmId}/workers/{membershipId}` | Worker và `version` hiện tại |
| Tạo mới | `POST /farms/{farmId}/workers` | HTTP 201; tạo user + membership `FIELD_WORKER` trong một transaction |
| Bật/tắt | `PATCH /farms/{farmId}/workers/{membershipId}/status` | Cập nhật membership, `version` tăng; `409` nếu version cũ/trạng thái không đổi |

Tạo mới: `{"username":"worker01","email":"worker@example.com","displayName":"Nguyễn Văn A","password":"InitialPass123!"}`.
Chủ trại nhập mật khẩu tạm **riêng cho từng nhân viên** và chuyển qua kênh an toàn;
API không trả mật khẩu hoặc token của nhân viên. Đăng nhập lần đầu trả
`data.user.mustChangePassword=true` (cũng có trong `GET /auth/me`). Trước khi đổi
mật khẩu, backend chỉ cho phép `GET /auth/me`, `POST /auth/change-password`,
`POST /auth/logout` và `POST /auth/logout-all`; API nghiệp vụ trả HTTP 403 với
`code=PASSWORD_CHANGE_REQUIRED`. Refresh token không bỏ qua được hạn chế này;
đăng ký Passkey cũng bị chặn. Mật khẩu mới phải khác mật khẩu tạm. Đổi mật khẩu
thành công thu hồi phiên hiện tại, nhân viên đăng nhập lại để vào nghiệp vụ.
Nếu quên mật khẩu tạm, luồng đặt lại qua email cũng xóa trạng thái bắt buộc đổi
nhưng không chấp nhận dùng lại mật khẩu tạm. Tài khoản đã tồn tại trước migration
không bị ép đổi. Email/username đã tồn tại trả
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
