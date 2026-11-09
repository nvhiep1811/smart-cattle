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
| Bật/tắt (Tạm khoá) | `PATCH /farms/{farmId}/workers/{membershipId}/status` | Cập nhật membership, `version` tăng; `409` nếu version cũ/trạng thái không đổi hoặc nhân viên đã nghỉ |
| Hồ sơ | `PATCH /farms/{farmId}/workers/{membershipId}/profile` | Thay toàn bộ hồ sơ + chuồng phụ trách |
| Thống kê | `GET /farms/{farmId}/workers/{membershipId}/summary` | Việc/ca bệnh/mũi tiêm 7 ngày, việc còn mở, điện thoại |
| Mã kích hoạt | `POST /farms/{farmId}/workers/{membershipId}/activation-code` | Mã 8 ký tự + link QR mới (24 giờ); link/mã cũ hết hiệu lực |
| Đăng xuất điện thoại | `POST /farms/{farmId}/workers/{membershipId}/sign-out` | Thu hồi thiết bị sync + mọi phiên |
| Cho nghỉ việc | `POST /farms/{farmId}/workers/{membershipId}/offboard` | Ghi ngày/lý do, khoá membership, bỏ chuồng, thu hồi mã/thiết bị/phiên, bàn giao việc lẻ |
| Nhận lại | `POST /farms/{farmId}/workers/{membershipId}/rehire` | Mở lại membership, xoá thông tin nghỉ việc |
| Xem mã | `POST /auth/worker-activations/preview` | Công khai; trả tên trại, tên, tên đăng nhập |
| Kích hoạt bằng mã | `POST /auth/worker-activations/accept` | Công khai; `{code, password}`, dùng một lần |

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

## Hồ sơ nhân viên hiện trường (V91)

Một loại nhân viên duy nhất (`FIELD_WORKER`), không chức danh. Hồ sơ: mã nhân viên
`NV-001…` (tăng dần theo trại), số điện thoại, giới tính, ngày sinh, hình thức
`PERMANENT`/`SEASONAL`/`PROBATION`, ngày vào làm, ngày kết thúc, người thân, chuồng
phụ trách. **Email không bắt buộc**: khi không gửi `username`, tên đăng nhập là số điện
thoại (đã bỏ khoảng trắng/dấu chấm). Nhân viên không email không dùng được "quên mật
khẩu" — chủ trại tạo mã kích hoạt mới.

Tạo mới với `"activation":"CODE"` (mặc định khi không có email) trả `activationCode`
**một lần**: `code` dạng `XXXX-XXXX` (bảng chữ không có 0/O, 1/I) và `link`
`{APP_PUBLIC_WEB_ORIGIN}/worker-invitation#code=…` để in thành QR. Máy chủ chỉ lưu
SHA-256 của mã; mã và link email dùng chung bảng `farm_worker_invitations` (cột `channel`)
nên luật giữ chỗ trong gói không đổi. Mã nhập không phân biệt hoa thường/dấu gạch.

`state` được tính từ dữ liệu: `LEFT` (đã nghỉ), `SUSPENDED` (tạm khoá), `INVITED` /
`INVITE_EXPIRED` (chưa đặt mật khẩu, còn/hết mã hoặc link), `ACTIVE`.

Cho nghỉ việc giữ nguyên lịch sử; việc lẻ (`STANDALONE`) còn mở được giao cho
`handoverMembershipId` qua luồng sửa việc hiện có; việc sinh từ lịch cho ăn/chăm sóc/tiêm
theo lịch (xem `openScheduledTasks`). Phiên đăng nhập chỉ bị huỷ khi tài khoản không còn
làm ở trại khác.

Không cho sửa email/mật khẩu của nhân viên từ màn hình chủ trại: người dùng tự
đổi thông tin tài khoản của mình. Việc mời tài khoản đã tồn tại chưa thuộc UC03
hiện tại. Xem [OpenAPI](openapi-farm-workers-v1.yaml) cho schema/lỗi chi tiết.

## Giờ làm của trại (1.2, V127)

`GET /farms/{farmId}/work-schedule` cho mọi thành viên đang hoạt động; `PUT` chỉ chủ trại
(rate limit 10 lần/phút, theo IP và theo người). Một ca trong ngày theo giờ địa phương của
trại (`startsAt` < `endsAt`, không qua nửa đêm) và tối đa 4 khoảng nghỉ nằm hẳn bên trong ca,
không chạm hay chồng nhau; chỉ nhận giờ tròn phút. `PUT` thay toàn bộ: khoảng nghỉ không gửi
lên sẽ bị xoá; kết quả trả khoảng nghỉ theo thứ tự giờ, kèm `updatedBy`/`updatedAt`.

Trại chưa đặt giờ làm thì `data` là `null` — không có giờ mặc định ngầm; app hiện trường khi
đó không hiện trạng thái giờ làm/giờ nghỉ. Ca riêng từng nhân viên, ca qua đêm và lịch theo
thứ trong tuần chưa thuộc phiên bản này.
