# Một Owner, nhiều trang trại

## Contract cho FE/mobile

`POST /api/v1/farms` tạo thêm trại cho tài khoản Owner đã xác minh email. Đăng ký
tài khoản/trại đầu tiên vẫn dùng onboarding, không thay bằng API này.

```http
Authorization: Bearer <app-access-token>
X-Farm-Id: <trại hiện có, ACTIVE, người dùng là Owner ACTIVE>
Idempotency-Key: <UUID mới cho đúng một ý định tạo trại>
Content-Type: application/json

{"name":"Trại thứ hai","address":"Địa chỉ","countryCode":"VN","provinceCode":"01"}
```

Trả HTTP 201, gồm `data.farmId` và `data.membershipId`, bọc `ApiResponse` như các
API khác. Không trả token mới. Đọc lại `GET /farms`, rồi chọn trại mới rõ ràng.
Các API hồ sơ/listing, auth memberships, đổi trại và kiểm quyền hiện có giữ nguyên.
Không thêm Owner thứ hai trong cùng trại hoặc chuyển chủ trại.

- Body chỉ nhận bốn field trên. Tên không rỗng, tối đa 150; địa chỉ tối đa 500.
  Từ chối field lạ, giá trị không phải chuỗi/null và ký tự điều khiển.
- Quốc gia mặc định VN; tỉnh tùy chọn, chỉ đi cùng VN và phải có trong `/provinces`.
  Không tự áp địa chỉ của trại đang chọn. Body mặc định tối đa 16 KiB.
- Cùng tài khoản + key + body đã chuẩn hóa trả lại cùng hai ID, dù chọn trại nguồn
  khác, không tạo lại hoặc tiêu thụ thêm suất trại. Replay vẫn cần quyền hiện tại
  trên trại nguồn và trại kết quả. Không cache replay như cách vượt kiểm quyền.
- Cùng key khác body: 409 `CONFLICT`. Sau 90 ngày: 409
  `IDEMPOTENCY_REPLAY_EXPIRED`; key vẫn bị giữ, không tự thực thi lại. Transaction
  lỗi trước commit không để lại farm/membership/subscription/receipt.
- 409 `FARM_OWNERSHIP_LIMIT_EXCEEDED`: mặc định tối đa 5 trại sở hữu, tính cả
  SUSPENDED/CLOSED và membership Owner DISABLED. Giảm giới hạn không thu hồi
  dữ liệu/quyền cũ. Replay hợp lệ vẫn hoạt động khi đã đủ hoặc vượt giới hạn.
- 401: phiên không hợp lệ/đã thu hồi. 403: không đủ quyền, chưa xác minh email,
  SUPER_ADMIN, hoặc trại không ACTIVE. 429: throttle mặc định 5 request/phút,
  gồm replay, theo actor và IP. 503: feature tắt, Redis lỗi hoặc DEFAULT chưa an toàn.

## Những phần tuyệt đối không dùng chung giữa trại

Trại mới chỉ có Owner hiện tại và enrollment DEFAULT hiện hành. Không sao chép
nhân viên, đàn bò, nội dung, gói trả phí, usage AI, khóa BYOK, mode/fallback consent,
MCP grant/allowlist, Sync device hoặc cursor. DEFAULT tiếp tục dùng policy catalog
động hiện có; không đổi snapshot quyền gói đã trả phí hoặc reset quota trại cũ.

FE/mobile tách cache, cursor, hàng đợi offline và request đang bay theo `farmId`.
Khi đổi trại: hủy/ignore response của trại trước, đóng subscription realtime cũ,
đăng ký Sync binding riêng cho membership mới. Cùng `installationId` vẫn nhận
device ID khác nhau. Không gửi lại lệnh offline của trại A sang B. Refresh danh
sách memberships khi cần; access token hiện tại định danh user, không tự cấp
quyền tenant mới nếu membership không còn hợp lệ.

MCP cần consent/grant riêng và operator allowlist riêng cho trại mới. Sở hữu cả
A/B không mở rộng token A sang B. Không có tool AI/MCP tự tạo trang trại.

## Rollout và rollback

Hai biến không secret đã nối qua Compose dev/prod:

```dotenv
FARM_CREATION_ENABLED=false
FARM_CREATION_MAX_OWNED_FARMS=5
```

Giới hạn phải là số nguyên dương. Chỉ bật sau khi deploy migration V111 và kiểm
tra enrollment DEFAULT cùng Redis. Feature mặc định OFF; chưa chỉnh `.env` local
hay kích hoạt deployment trong lượt triển khai này. Chưa cấp quota thương mại mới;
giới hạn sở hữu và throttle HTTP không thay policy gói dịch vụ.

V111 bỏ riêng uniqueness “một Owner một trại”, giữ “một trại tối đa một Owner”,
thêm index đếm và receipt bất biến chỉ có IDs/hash/thời gian UTC. Receipt là audit
tạo trại/tombstone, không có địa chỉ, body, bearer hoặc khóa provider. Không xóa
receipt để tái dùng key; không cần worker retention cho payload vì không lưu payload.

Rollback ứng dụng: tắt feature trước, giữ migration/dữ liệu và khả năng đọc nhiều
membership. **Không khôi phục `uq_owner_primary_farm` khi đã có user sở hữu nhiều
trại**, không xóa trại để ép khớp schema cũ. Backup/restore vẫn theo runbook hiện có.

## Phạm vi kiểm chứng

Các test mới kiểm tra tạo/replay/cap, rollback, feature OFF, request/property
validation, cạnh tranh qua PostgreSQL thật và cách ly cùng-Owner ở farm/Sync,
AI usage/BYOK và MCP grant. Kết quả thực chạy được chốt trong kế hoạch triển khai.
Không dùng email/LLM/thanh toán thật; không coi test BE là nghiệm thu giao diện
hoặc mobile offline. FE/mobile cần kiểm thử đổi trại, retry và cache thực tế.
