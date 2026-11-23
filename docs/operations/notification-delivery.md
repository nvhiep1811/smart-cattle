# Vận hành kênh thông báo và nâng gói

Các cấu hình mới nằm trong `.env.example` và được chuyển rõ vào Core ở cả Compose dev/prod. Không sao chép thông tin bí mật vào log, ticket, tài liệu hoặc app mobile. Mặc định cả đăng ký Push, gửi Push, email thông báo cá nhân và nâng gói tức thời đều tắt.

| Cờ | Điều kiện trước khi bật |
| --- | --- |
| `NOTIFICATION_PUSH_REGISTRATION_ENABLED` | Đúng UUID Expo project và namespace môi trường, key Base64 từ 32 byte ngẫu nhiên, tách riêng các key khác. Bật registry không bật gửi. |
| `NOTIFICATION_PUSH_DELIVERY_ENABLED` | Cùng project/key, Expo enhanced security và bearer token server-side; xác minh gói mobile và thực hiện canary được duyệt. Scheduler có công tắc riêng `NOTIFICATION_PUSH_SCHEDULING_ENABLED`. |
| `NOTIFICATION_EMAIL_ENABLED` | Có public web origin dẫn tới màn thông báo, email provider/outbox đã sẵn sàng. Tác vụ enqueue có công tắc `NOTIFICATION_EMAIL_SCHEDULING_ENABLED`; gửi thật còn cần cờ delivery của outbox hiện có. |
| `SUBSCRIPTION_UPGRADES_ENABLED` | Hoàn thành kiểm thử checkout/settlement, xác nhận contract FE và cấu hình provider riêng. Không tự bật PayOS hoặc khôi phục quyền cho đơn cũ. |

Các giới hạn batch, retry, lease và timeout dùng mặc định mẫu trừ khi có số đo cho thấy cần đổi. Không giảm cửa sổ receipt mặc định 15 phút chỉ để demo. Nếu nguồn provider gửi giờ không có offset, chỉ cấu hình `app.subscription.upgrades.payment-time.local-zones` cho kênh đã xác nhận quy ước; không suy múi giờ từ máy chủ.

## Khi cần dừng

1. Tắt cờ kênh/tính năng và khởi động lại Core với cùng phiên bản có schema mới. Tắt riêng scheduler khi cần dừng polling. Các yêu cầu đã vượt kiểm quyền cuối và đang gửi ra ngoài có thể hoàn tất; không tuyên bố thu hồi được chúng.
2. Giữ nguyên sự kiện, outbox, mã dedup, chứng cứ và sổ tín dụng. Không xóa hàng đợi, tái tạo bằng tay hoặc thay khóa mã hóa trên hàng đang hoạt động. Khi tắt email cá nhân, không cần tắt chung email giao dịch nếu nó vẫn phải hoạt động.
3. Với nâng gói, giữ nguyên đơn và trạng thái đối soát. Không khởi tạo khoản hoàn thủ công mới trong thời gian dừng; nếu giao dịch ngoài hệ thống đã xảy ra, giữ chứng cứ và đối chiếu trước khi ghi nhận khi mở lại. Sử dụng một hồ sơ vận hành cho mỗi lần hoàn, kiểm đúng số tiền và mã tham chiếu; backend chỉ chống ghi nhận trùng, không điều khiển thao tác chuyển tiền ngoài hệ thống.
4. Rollback binary cũ và rollback schema là việc khác: cần kiểm chứng riêng với các template, trạng thái, audit và bút toán mới trước khi dùng. Lịch sử đã xác nhận không được viết lại để phù hợp với binary cũ.

Quan sát số lượng yêu cầu đã handoff, lỗi/retry và receipt không xác định; không dùng ID người/trại/thiết bị hoặc bí mật làm nhãn metric. Xem [handoff thông báo](../api/notification-delivery-handoff.md) và [hướng dẫn nâng gói](../api/subscription-upgrades-handoff.md) cho từng contract và tiêu chí nghiệm thu.

## Lưu giữ và dọn dữ liệu kỹ thuật

Chính sách được duyệt ngày 11-11-2026, chỉ áp dụng dữ liệu phụ trợ gửi thông báo:

| Dữ liệu | Điều kiện dọn | Dữ liệu vẫn giữ |
| --- | --- | --- |
| `notification_events.event_params` | Sự kiện đã hết hạn, mọi kênh đã kết thúc và đã qua ít nhất 30 ngày kể từ thời điểm muộn nhất giữa hết hạn và cập nhật kết thúc kênh. Outbox/Push đang chờ hoặc có lease không bị bỏ qua. | Event ID, người/trại nhận, resource/revision, khóa dedup và toàn bộ inbox gốc. Đánh dấu `payload_redacted_at`, không xóa hàng. |
| Mã receipt Push | Đã có kết quả cuối hoặc hết cửa sổ 24 giờ; luôn đợi lease đang hiệu lực kết thúc. | Hash SHA-256 duy nhất, send sequence, trạng thái/kết quả và dấu thời gian. Receipt chưa rõ quá hạn thành `UNKNOWN`; không tạo lần gửi mới và không tự ghi thành công. |
| Ciphertext token cài đặt không còn hợp lệ | Tài khoản bị tắt, token version đã đổi hoặc login origin bị thu hồi. Kiểm tra lại sau khóa USER → installation, không dùng snapshot cũ để thu hồi một binding vừa được đăng ký lại. Thu hồi trực tiếp/DeviceNotRegistered vốn đã xóa vật liệu ngay. | Identity, secret hash phục hồi, generation và audit; không xóa thiết bị/nhật ký. |

Job chạy riêng mỗi 5 phút, tối đa 100 hàng mỗi nhóm/tick, không gọi provider. Có thể giảm batch hoặc tạm ngừng qua `NOTIFICATION_RETENTION_BATCH_SIZE` (1–100), `NOTIFICATION_RETENTION_POLL_DELAY` và `NOTIFICATION_RETENTION_SCHEDULING_ENABLED`; các biến đều được truyền ở Compose dev/prod. Job độc lập với cờ bật gửi nên vẫn có thể dọn dữ liệu kết thúc khi kênh gửi tắt. Lease/hàng đang bận được bỏ qua và thử ở tick sau. Hàng chờ chưa kết thúc được giữ để đối soát, không ép xóa chỉ vì cũ.

Redaction là một chiều; không thể phục hồi nội dung từ hash. Không sửa payload đã dọn để gửi lại, không xóa tombstone/index dedup. Migration V151 giữ riêng trigger bất biến của binding email; chỉ mở đúng nhánh redaction của event, đồng thời khóa identity/hash của receipt. Việc restore backup có thể đưa lại dữ liệu cũ; chạy lại job theo chính sách sau restore và kiểm chứng riêng retention của backup/provider. Dọn DB không cam kết xóa bản đã tới thiết bị, hộp thư hay provider.

Mốc 24 giờ và khuyến nghị tra receipt sau 15 phút được đối chiếu [tài liệu Expo](https://docs.expo.dev/push-notifications/sending-notifications/#check-push-receipts-for-errors). Việc giữ hash không cần thêm extension/dependency: dùng hàm [SHA-256 sẵn có của PostgreSQL 16](https://www.postgresql.org/docs/16/functions-binarystring.html). Hash là khóa chống trùng, không phải bằng chứng đã nhận/đọc và không được xuất ra API/log.

### Logout một thiết bị và phiên cũ

Auth giữ tombstone `(user, tokenVersion, authenticationGeneration)` của refresh family bị logout/phát hiện reuse (V152). Refresh rotation thông thường không tạo tombstone. Notifications kiểm lại tombstone trước handoff và khi sửa registry; không đợi job xóa ciphertext mới chặn gửi. Phiên mới của cùng tài khoản không bị thu hồi theo phiên cũ. Đây không phải thay đổi cơ chế thu hồi access token toàn hệ thống: endpoint ứng dụng khác vẫn theo policy JWT hiện hành; logout-all/đổi/reset mật khẩu vẫn dùng token version.

Origin generation 0 trước cutover không phân biệt được từng thiết bị; thu hồi một origin 0 sẽ chặn các binding cùng origin 0. Cần đăng nhập mới để có generation riêng, không giả tạo bằng chứng cho phiên cũ. Tombstone không bị xóa theo vòng dọn refresh token.

V153 theo dõi lượt kiểm origin bằng `origin_checked_at`, tách biệt `updated_at` của binding. Mỗi tick kiểm một batch cũ nhất, ưu tiên tài khoản bị tắt/đổi token version; thiết bị còn hợp lệ không chiếm mãi batch đầu. Với nhiều hơn một batch thiết bị, việc xóa ciphertext cần nhiều tick, nhưng hàng đã logout bị chặn gửi ngay qua kiểm quyền. Không giảm TTL hoặc bỏ kiểm origin chỉ để rút ngắn thời gian dọn.
