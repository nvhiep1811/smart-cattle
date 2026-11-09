# Một Owner, nhiều trang trại

## Contract cho FE/mobile

Sau cutover, `POST /api/v1/farms` tạo trại đầu tiên hoặc bổ sung cho account tự đăng ký
đã chứng minh email (hoặc Owner trong inventory cũ). Đăng ký account riêng qua `/auth/registrations`,
không tạo trại trước khi người dùng chọn. Xem [bàn giao hiện hành](account-farm-onboarding-handoff.md)
cho Free allocation, pending billing, Worker-origin và toàn bộ gate rollout.

```http
Authorization: Bearer <app-access-token>
Idempotency-Key: <UUID mới cho đúng một ý định tạo trại>
Content-Type: application/json

{"name":"Trại mới","address":"Địa chỉ","countryCode":"VN","provinceCode":"01","activationMode":"AUTO"}
```

Trả HTTP 201, gồm `data.farmId`, `membershipId`, `farmStatus`, `accessState` (snapshot tạo/replay),
bọc `ApiResponse`. Đọc trạng thái live qua subscription entitlements; không trả token mới.
`X-Farm-Id` không bắt buộc sau cutover; nếu gửi, phải còn quyền sở hữu trại được chọn.
Trước cutover adapter legacy vẫn cần trại nguồn ACTIVE. Đọc lại `GET /farms`, rồi chọn trại rõ ràng.
Các API hồ sơ/listing, auth memberships, đổi trại và kiểm quyền hiện có giữ nguyên.
Không thêm Owner thứ hai trong cùng trại hoặc chuyển chủ trại.

- Body chỉ nhận năm field trên; activationMode AUTO/FREE/PAID, mặc định AUTO. Tên không rỗng, tối đa 150; địa chỉ tối đa 500.
  Từ chối field lạ, giá trị không phải chuỗi/null và ký tự điều khiển.
- Quốc gia mặc định VN; tỉnh tùy chọn, chỉ đi cùng VN và phải có trong `/provinces`.
  Không tự áp địa chỉ của trại đang chọn. Body mặc định tối đa 16 KiB.
- Cùng tài khoản + key + body đã chuẩn hóa trả lại cùng hai ID, dù chọn trại nguồn
  khác, không tạo lại hoặc tiêu thụ thêm suất trại. Replay vẫn cần quyền hiện tại
  trên trại kết quả và trại nguồn nếu gửi selector. Không cache replay như cách vượt kiểm quyền.
- Cùng key khác body: 409 `CONFLICT`. Sau 90 ngày: 409
  `IDEMPOTENCY_REPLAY_EXPIRED`; key vẫn bị giữ, không tự thực thi lại. Transaction
  lỗi trước commit không để lại farm/membership/subscription/receipt.
- 409 `FARM_OWNERSHIP_LIMIT_EXCEEDED`: mặc định tối đa 5 trại sở hữu, tính cả
  PENDING_ACTIVATION/SUSPENDED/CLOSED và membership Owner DISABLED. Giảm giới hạn không thu hồi
  dữ liệu/quyền cũ. Replay hợp lệ vẫn hoạt động khi đã đủ hoặc vượt giới hạn.
- 409 FREE_ALLOCATION_UNAVAILABLE: đã dùng suất Free, không tạo trại. PAID không tiêu suất chưa dùng.
- 401: phiên không hợp lệ/đã thu hồi. 403: không đủ quyền, OWNER_ACCOUNT_REQUIRED,
  SUPER_ADMIN hoặc selector không hợp lệ. 429: throttle mặc định 5 request/phút,
  gồm replay, theo actor và IP. 503: feature tắt, Redis lỗi hoặc DEFAULT chưa an toàn.

## Những phần tuyệt đối không dùng chung giữa trại

Trại Free mới có Owner và enrollment DEFAULT; trại trả phí pending chỉ có Owner, chưa enrollment/quyền nghiệp vụ.
Không sao chép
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

Các biến không secret đã nối qua Compose dev/prod; mặc định không bật:

```dotenv
FARM_CREATION_ENABLED=false
FARM_CREATION_MAX_OWNED_FARMS=5
ACCOUNT_ONBOARDING_ENABLED=false
FARM_EXISTING_WORKER_INVITATIONS_ENABLED=false
```

Giới hạn phải là số nguyên dương. V111 chỉ bỏ giới hạn một Owner/một trại;
luồng account/Free mới cần V127–V134, cutover inventory được duyệt và các gate trong bàn giao hiện hành.
Kiểm tra enrollment DEFAULT, email và Redis trước khi bật đồng bộ FE. Chưa chỉnh `.env` local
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
