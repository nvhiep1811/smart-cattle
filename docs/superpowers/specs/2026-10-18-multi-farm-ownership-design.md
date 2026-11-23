# Multi-farm ownership — thiết kế triển khai

Ngày: 18/10/2026. Base: `b317a05`; nhánh `feature/multi-farm-ownership`.

## Phạm vi và quyết định

Người dùng duyệt tiếp tục phần đa trại sau review kiến trúc; duyệt riêng mặc định
tối đa 5 trại/Owner, operator có thể đổi. Tính mọi membership FARM_OWNER, kể cả
trại SUSPENDED/CLOSED hoặc membership DISABLED; không thu hồi dữ liệu/quyền đọc
chỉ vì giảm giới hạn. Thanh toán đa cổng, USD, refund, UI demo và chuyển chủ trại
không thuộc lượt này. Không tự commit/push/deploy hoặc đọc `.env`/key cá nhân.

## Hành vi

- Thêm `POST /api/v1/farms`, bearer JWT ứng dụng, `X-Farm-Id` bắt buộc là một
  trại ACTIVE mà tài khoản đang là Owner ACTIVE. Header là nguồn kiểm quyền,
  không phải ID của trại sẽ được tạo. Worker, SUPER_ADMIN và tài khoản chưa xác
  minh email không được tạo. Không thêm AI/MCP tool tạo trại.
- Body chỉ có `name` (1–150 ký tự sau kiểm tra not-blank), `address` (tối đa 500),
  `countryCode`, `provinceCode`. Quốc gia mặc định VN; tỉnh tùy chọn theo contract
  hiện tại và chỉ đi cùng VN. Dùng CountryCodePolicy/ProvinceService hiện có.
  Từ chối field lạ, ký tự điều khiển, loại dữ liệu sai và body vượt 16 KiB mặc định
  bằng bộ lọc request hiện có; không tạo hệ thống parse/validation song song.
- `Idempotency-Key` là UUID chuẩn, scope tài khoản + thao tác tạo trại, độc lập
  với trại đang chọn. Hash body sau chuẩn hóa; cùng key khác nội dung trả 409.
  Kết quả 201 có `farmId`, `membershipId`; GET `/farms/{id}` và GET `/farms` hiện có
  cung cấp hồ sơ. Không sao chép dữ liệu, nhân viên, gói đã trả phí, BYOK, grant
  OAuth, thiết bị hay cursor từ trại nguồn.
- Một transaction tạo Farm, membership Owner, gói DEFAULT và receipt/journal.
  Bất kỳ bước nào thất bại phải rollback toàn bộ. Gói DEFAULT mới dùng enrollment
  hiện có và policy DEFAULT hiện hành (động); không biến DEFAULT thành snapshot
  cố định, không đổi snapshot gói trả phí, không cấp lại quota cho trại cũ.
- Lock theo thứ tự trại nguồn -> tài khoản; đọc lại enabled/emailVerified,
  tokenVersion, platformRole và membership sống sau mọi chờ khóa. Khóa tài khoản
  tuần tự hóa giới hạn/idempotency kể cả hai request chọn hai trại nguồn khác nhau.
  Không gọi provider/email trong transaction. Replay kiểm quyền hiện tại bằng
  fresh SQL read tại thời điểm quyết định, không khóa thêm trại hiện hữu sau actor,
  không dùng JPA snapshot cũ; không tạo lại hoặc tính thêm giới hạn. Trại kết quả
  không còn truy cập hợp lệ thì từ chối. Quyền có thể thay đổi sau read như các
  truy vấn đọc khác; replay không thực thi một mutation nghiệp vụ.
- Receipt bất biến chỉ chứa IDs, thời gian UTC và hash, không lưu body/địa chỉ,
  bearer hoặc secret. Sau 90 ngày trả IDEMPOTENCY_REPLAY_EXPIRED, giữ tombstone.
  Receipt đồng thời là audit tạo trại. FK không cho receipt tham chiếu membership
  không thuộc đúng user/farm. Không xóa receipt để tái sử dụng key.
- Rate-limit bằng cơ chế Redis hiện có, cả IP và actor; mặc định 5 request/phút.
  Đây là giới hạn HTTP, khác giới hạn sở hữu 5 trại. Thiếu Redis phải fail closed.
- Feature mặc định OFF: `FARM_CREATION_ENABLED=false`;
  `FARM_CREATION_MAX_OWNED_FARMS=5`, số nguyên dương. API trả 503 khi tắt; không
  làm hỏng GET/list/onboarding. Compose dev/prod chuyển tiếp hai biến không secret.

## Dữ liệu, cách ly và rollback

Migration mới tiếp theo V111 (kiểm tra lại trước khi viết): bỏ riêng
`uq_owner_primary_farm`, giữ `uq_farm_owner` (mỗi trại tối đa một Owner). Không sửa
V2 hoặc đổi dữ liệu cũ. Bổ sung journal/receipt và index phù hợp cho count Owner.

Auth đã trả memberships; listing và tenant guard đã theo farm. Không viết lại
những module này. Sync phải đăng ký device binding riêng theo membership dù cùng
installation; FE/mobile tách cache, cursor, hàng đợi và request đang bay theo farm.
MCP vẫn consent/grant/allowlist riêng từng trại; thêm trại không nới quyền grant cũ.
AI/BYOK/usage/subscription vẫn per-farm. Các seam được kiểm chứng bằng test cùng
một Owner sở hữu nhiều trại, không chỉ hai tài khoản khác nhau.

Rollback ứng dụng bằng tắt creation trước; không khôi phục unique index theo user
khi dữ liệu đã có nhiều trại. Giữ migration, dữ liệu, receipt và hỗ trợ đọc theo
membership. Kiểm chứng schema test riêng; không migrate DB dev/production.

## Nghiệm thu

RED -> GREEN cho API mới và body-limit; test constraint mỗi trại một Owner, cap,
song song cùng/khác key, cùng actor khác trại nguồn, quyền bị thu hồi khi chờ,
rollback khi enroll/journal lỗi, replay hết hạn/khác nội dung, body và property
validation, feature OFF. Kiểm chứng cách ly đọc/ghi, Sync binding, subscription,
AI/BYOK và MCP của cùng Owner; cập nhật OpenAPI, handoff và runbook. Không gọi
provider/thanh toán/email thật. Full-suite và focused-suite phải báo riêng.

## Lựa chọn triển khai của agent

Các tên DTO/service/repository, receipt chỉ trả hai ID, trại nguồn qua header,
feature OFF và 5 request/phút là lựa chọn triển khai để giữ quyền/contract hẹp;
không phải các quota thương mại mới được suy ra từ báo cáo kiến trúc.
