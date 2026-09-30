# UC41 — Metadata nhật ký nền tảng

`GET /api/v1/admin/audit-logs` chỉ dành cho `SUPER_ADMIN`. Phản hồi gồm `id`, `source`, `targetId`, `actorId`, `action`, `createdAt`; có lọc theo `source`, `targetId`, `actorId` và phân trang. Không trả về nội dung hội thoại AI, dữ liệu chăn nuôi, định danh giao dịch nhà cung cấp hoặc payload webhook.

Ngoài các nguồn hiện có (`FARM_STATUS`, `SERVICE_PLAN`, `SUPPORT_TICKET`, `USER_STATUS`), API trả metadata của đơn gói (`SUBSCRIPTION_ORDER`), webhook đã nhận (`PAYMENT_EVENT`), thanh toán đã áp dụng (`PAYMENT_APPLIED`), lịch đổi gói và mốc áp dụng (`SUBSCRIPTION_CHANGE`, `SUBSCRIPTION_CHANGE_APPLIED`), yêu cầu hủy và mốc xử lý (`SUBSCRIPTION_CANCELLATION`, `SUBSCRIPTION_CANCELLATION_RESOLVED`), cùng sự kiện đề xuất tác vụ AI (`AGENT_ACTION`).

`actorId` chỉ là người dùng đã trực tiếp khởi tạo hành động. Webhook, mốc tự động và mốc hết hạn đề xuất AI (`EXPIRE`, `EXEC_EXPIRE`) có `actorId: null`; lọc theo người dùng sẽ không trả các mốc này. `PAYMENT_EVENT` chỉ có nghĩa webhook đã được ghi nhận, **không** có nghĩa thanh toán thành công; `PAYMENT_APPLIED` chỉ xuất hiện khi settlement đã áp dụng.

Quy ước `targetId`: `SUBSCRIPTION_ORDER` là ID đơn; `PAYMENT_EVENT` là ID sự kiện webhook; `PAYMENT_APPLIED` là ID đơn liên quan đến settlement; hai nguồn `SUBSCRIPTION_CHANGE*` là ID lịch đổi gói; hai nguồn `SUBSCRIPTION_CANCELLATION*` là ID yêu cầu hủy; `AGENT_ACTION` là ID đề xuất, không phải ID bản ghi nghiệp vụ bị tác động.

Đây là phép chiếu metadata từ các bảng sự kiện và trạng thái hiện hữu, không phải nhật ký bất biến chống sửa đổi và không bao gồm mọi lần đăng nhập, mọi lần đọc dữ liệu hoặc mọi lần retry. Contract đầy đủ: [OpenAPI Platform Administration](openapi-platform-admin-v1.yaml).

## Đối chiếu nguồn sự kiện (29/09/2026)

| Nhóm nghiệp vụ | Nguồn metadata trên API |
|---|---|
| UC25: đổi trạng thái tài khoản | USER_STATUS |
| UC40: đổi trạng thái trang trại | FARM_STATUS |
| UC38: quản trị gói dịch vụ | SERVICE_PLAN |
| UC32–33: tạo, phân loại, xử lý và phản hồi ticket | SUPPORT_TICKET |
| UC35–37: tạo đơn, nhận webhook, áp dụng thanh toán, đổi và hủy gói | SUBSCRIPTION_ORDER, PAYMENT_EVENT, PAYMENT_APPLIED, SUBSCRIPTION_CHANGE*, SUBSCRIPTION_CANCELLATION* |
| UC11: đề xuất, xác nhận, từ chối và thực thi tác vụ AI | AGENT_ACTION |

Đã đối chiếu các bảng và nơi ghi sự kiện tương ứng với 12 nguồn trong
`PlatformAuditRepository`. Đăng ký trang trại hiện chưa có sự kiện audit riêng;
vì vậy không được xem 12 nguồn này là mọi sự kiện nền tảng có thể có. Nhật ký chi tiết bò/chăn nuôi (`cattle_audit_logs`,
`operations_audit_logs`) vẫn chỉ thuộc phạm vi trang trại; UC41 không cấp cho
SUPER_ADMIN quyền đọc dữ liệu nghiệp vụ đó. Không có yêu cầu ghi mọi lần xem dữ
liệu, đăng nhập hoặc gửi thông báo. Nếu cần audit bất biến hoặc phạm vi sự kiện
toàn hệ thống, phải thiết kế riêng cơ chế lưu giữ và quyền truy cập.
