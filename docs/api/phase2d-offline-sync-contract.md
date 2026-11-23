# Phase 2D — Contract backend cho UC13

Ngày cập nhật: 2026-09-23. Registry thiết bị 2D.1, typed push 2D.2, cursor/ACK
2D.3c1, bootstrap snapshot 2D.3c2 và change feed 2D.3c3 đã triển khai và qua
regression backend; retention cleanup 2D.3c4 đã triển khai và có kết quả kiểm thử bên dưới. Contract nằm tại `openapi-sync-devices-v1.yaml`,
`openapi-sync-push-v1.yaml`, `openapi-sync-ack-v1.yaml` và
`openapi-sync-bootstrap-v1.yaml`, `openapi-sync-changes-v1.yaml`. Các checkpoint bên dưới ghi trạng thái tại thời điểm tương ứng.
Thiết kế chi tiết pull tại
`../superpowers/specs/2026-09-20-offline-pull-design.md`.
Kế hoạch và checkpoint nền tảng 2D.3a tại
`../superpowers/plans/2026-09-20-phase2d3a-change-log-foundation.md`.

### Checkpoint 2D.1

- V36 tạo `sync_devices`; register/revoke dùng farm lock và tenant policy hiện có.
- POST /sync/devices trả HTTP 200 cho cả tạo mới và đăng ký lại. Cùng installation,
  user và membership trả cùng ID, cập nhật appVersion. Khác platform hoặc thiết bị
  đã REVOKED trả 409; không tự phục hồi thiết bị đã thu hồi.
- POST /sync/devices/{id}/revoke trả 200, lặp lại giữ trạng thái và thời gian thu hồi;
  ID không tồn tại hoặc không thuộc user/membership hiện tại đều trả 403.
- Rate limit riêng mỗi route: 30 request/phút theo helper IP hiện có.
- Đăng ký thiết bị chưa đồng bộ dữ liệu: lastSyncAt vẫn null. Không yêu cầu
  Idempotency-Key riêng vì register có unique installation binding và revoke là
  chuyển trạng thái idempotent.
- Test HTTP mới đã quan sát RED khi route chưa tồn tại, sau đó 4 tests GREEN.
  Regression tenant foundation/preferences chạy cùng registry, Maven exit 0.
  V36 chỉ áp dụng ở PostgreSQL test 55432/smartcattle_test; Redis test 16379/DB15.
  Chưa test concurrent registration độc lập hoặc bootstrap database rỗng riêng;
  uniqueness do constraint và farm lock bảo vệ. Không tuyên bố hoàn tất UC13.

### Checkpoint 2D.3d2 — Bootstrap transaction verification (2026-09-23, regression backend đã hoàn tất)

- Test PostgreSQL tái hiện POST bootstrap dùng membership cũ sau khi request chờ
  farm lock và membership bị vô hiệu hóa. GET READ COMMITTED đã từ chối đúng.
- Bổ sung khóa chia sẻ trên device/membership/user sau farm lock. Giữ REPEATABLE READ
  cho snapshot; thay đổi quyền đồng thời làm hủy transaction với `409 CONFLICT`,
  không trả token mới hoặc commit snapshot thay thế. Request mới kiểm tra lại quyền;
  membership đã bị vô hiệu hóa nhận 403. Không tự động retry ở server.
- Bổ sung test rollback sau khi đã insert một batch item, bảo toàn snapshot cũ có
  dữ liệu và token cũ; thêm probe isolation thực của GET và test chờ khóa thật.
- Focused regression: 102 test pass, Maven exit 0; review giới hạn không có finding
  được xác nhận. Full Core: 108 suite / 775 test / 0 failure / 0 error / 2 skipped,
  Maven exit 0. Tổng số bao gồm `VisionFastApiSmokeTest` và `Phase1CDemoSeedTest`
  được bỏ qua. Chưa tuyên bố hoàn tất Phase 2/UC13: audit producer/permission race,
  benchmark và tích hợp mobile vẫn còn.
  Bằng chứng và giới hạn: `../superpowers/plans/2026-09-23-phase2d3d2-bootstrap-verification.md`.

### Checkpoint 2D.3d1 — Backend verification / recovery (2026-09-22, regression backend đã hoàn tất)

- Journal chứa entity_type/operation ngoài enum của phiên bản hiện tại trả
  `410 SYNC_BOOTSTRAP_REQUIRED`, không bỏ qua event, không cấp nextCursor hoặc ghi ACK.
  Chỉ bắt lỗi parse enum; không chuyển mọi lỗi SQL/JSON thành yêu cầu bootstrap.
- Test RED với entity_type lạ xác nhận HTTP **500** cho cả owner và worker vì
  Spring dịch IllegalArgumentException thành lỗi repository. Kết quả runtime này
  thay cho suy luận 400 chưa kiểm chứng trong ghi chú c3 trước đây. Sau sửa, cả hai
  vai trò nhận 410 như contract.
- Hai khoảng trống test retention của c4 đã được bổ sung: hai farm có log/cursor/
  snapshot hết hạn vẫn cô lập khi dọn; repository phân trang trên 102 farm thực,
  gồm farm SUSPENDED, giới hạn 100 và không lặp boundary.
- Focused: 44 tests pass, Maven exit 0. OpenAPI changes parse hợp lệ. Full regression:
  108 suite / 771 test / 0 failure / 0 error / 2 skipped, Maven exit 0; tổng số test
  bao gồm hai test bỏ qua (`VisionFastApiSmokeTest`, `Phase1CDemoSeedTest`).
  Chưa tuyên bố hoàn tất Phase 2: các gate concurrency, benchmark và mobile vẫn còn.
- Bảng kiểm kê producer/đổi quyền nằm trong
  `../superpowers/plans/2026-09-22-phase2d3d1-backend-verification.md`.
  Chưa khẳng định mọi đường ghi dynamic SQL/caller đã được audit đầy đủ.

### Checkpoint 2D.3c4 — Retention (2026-09-22, trạng thái tại checkpoint)

- Job nội bộ, không có API công khai. Bật/tắt bằng `SYNC_RETENTION_ENABLED`
  (mặc định true); chu kỳ `SYNC_RETENTION_SCAN_DELAY` mặc định PT5M.
  Test profile tắt scheduler, gọi service trực tiếp để kiểm chứng có kiểm soát.
- Mỗi lượt duyệt tối đa 100 farm theo keyset, kể cả farm bị đình chỉ/đóng;
  hết danh sách thì vòng kế tiếp quay lại đầu. Farm lỗi không chặn các farm sau.
- Mỗi farm có transaction READ COMMITTED riêng, timeout 30 giây; lấy cùng farm lock
  với reader/writer bằng SKIP LOCKED. Farm đang bận được bỏ qua để thử lại ở vòng sau.
- Mỗi farm/lượt dọn tối đa 1.000 cursor hết hạn, một snapshot hết hạn cùng items/page
  tokens qua FK cascade, và 1.000 change log quá 30 ngày. Dùng một thời điểm DB lấy
  sau khi giữ khóa; không dựa vào ACK của bất kỳ thiết bị nào.
- Chỉ xóa prefix sequence liên tục: dừng ở khoảng trống hoặc event chưa hết hạn,
  kể cả event phía sau có timestamp cũ hơn. Xóa log và cập nhật retention_floor
  commit/rollback cùng nhau; không thay last_sequence, lastSyncAt hoặc ACK.
- Floor không vượt watermark thấp nhất của snapshot còn hiệu lực. Snapshot hết hạn
  không giữ log lại, dù chưa tới lượt xóa vật lý snapshot đó.
- Cursor còn trong DB nhưng hết hạn/dưới floor trả `410 SYNC_BOOTSTRAP_REQUIRED`.
  Sau khi cursor bị dọn, token không tìm thấy trả `400 SYNC_CURSOR_INVALID` theo
  contract hiện có. Với **cursor sync đã lưu**, mobile phải bootstrap lại ở cả hai
  trường hợp; không diễn giải mọi HTTP 400 khác thành yêu cầu xóa cache.
  Queue chưa gửi giữ riêng, không bị xóa khi thay cache bằng snapshot mới.
- TTL là thời hạn hợp lệ, không phải cam kết xóa vật lý đúng thời điểm. Dọn theo
  batch hoặc farm bận có thể khiến dữ liệu hết hạn còn lưu thêm; kiểm tra TTL ở API
  vẫn có hiệu lực ngay. V42 chỉ thêm hai index theo farm/expiry, không sửa dữ liệu nghiệp vụ.
- Chưa chốt UC13/Phase 2: còn final gate producer/concurrency, benchmark snapshot
  và kiểm thử staging/cache replacement trên mobile.
- Kiểm chứng: focused 81 tests pass, Maven exit 0. Full Core Service có 108 suites /
  767 tests, 0 failure/error, 2 skip (`VisionFastApiSmokeTest`, `Phase1CDemoSeedTest`)
  theo các report Surefire mới của `target/phase2d3c4-full.log`. Riêng retention có
  24 test pass, gồm HTTP reader thực sự bị PostgreSQL chặn sau cleanup rồi nhận 410
  với cursor còn hạn nhưng dưới floor; nhiều snapshot sống bảo vệ watermark thấp nhất
  và snapshot thấp nhất vẫn hoàn tất bootstrap sau cleanup; rollback phục hồi cả
  log/floor/cursor/snapshot khi lỗi sau bước cập nhật floor.
- Session chạy full không còn truy xuất được sau khi nối lại task, nên không ghi nhận
  được exit code Maven của lượt đó. Hai tiến trình Maven/test đã kết thúc, đủ 108
  report cùng lượt không có failure/error; không có file nguồn Core Service/pom đổi
  sau thời điểm bắt đầu test. Không suy diễn kết quả này thành kiểm chứng deploy/mobile.
- Review độc lập không phát hiện lỗi Critical/Important trong source được đọc;
  hai khoảng trống kiểm thử Important đã bổ sung và pass. Hai mục Minor còn ghi nhận:
  fixture hai farm cùng có dữ liệu hết hạn và test repository phân trang trên hơn
  100 farm. Chưa benchmark tải lớn/cascade sát giới hạn hoặc scheduler đa instance.

### Checkpoint 2D.3c3 — Change feed (2026-09-22, trạng thái tại checkpoint)

- `GET /sync/changes` nhận X-Farm-Id, deviceId, cursor và limit (mặc định 100,
  tối đa 200). Cursor lấy từ trang cuối bootstrap hoặc response feed trước.
- Response `{items,nextCursor,hasMore}`; mỗi item có sequence, entityType,
  entityId, operation, changedAt (UTC), data. UPSERT trả payload đã lưu trong journal;
  DELETE trả data=null, không có dữ liệu giá nhập/chi phí hay metadata actor/device.
- Limit giới hạn số event **được quét**. Event không thuộc quyền đọc bị lọc khỏi
  items nhưng vẫn làm cursor tiến. Mobile phải tiếp tục khi hasMore=true, kể cả
  items rỗng; không được suy ra đã hết dữ liệu chỉ từ số item trả về.
- Mỗi request lấy watermark đã commit dưới farm lock và kiểm tra lại quyền,
  scope, expiry, protocol, floor. Payload không dựng lại từ bảng hiện tại;
  các truy vấn bảng nghiệp vụ chỉ phục vụ kiểm tra quyền đọc của nhân viên.
- Feed giữ thứ tự journal, không gộp nhiều event của một entity thành bản mới nhất.
  Commit sau watermark được nhận ở request tiếp theo. Retry giữ dữ liệu các event
  đã có khi scope không đổi; có thể thấy thêm commit mới nếu trang trước chưa đầy.
- nextCursor dùng được với ACK sau khi client lưu data và cursor nguyên tử.
  GET không thay lastSyncAt hoặc last_ack_sequence. Token trang snapshot không hợp lệ.
- Khoảng trống journal hoặc DELETE thuộc loại chưa được producer hiện tại hỗ trợ
  trả 410 yêu cầu bootstrap, không bỏ qua âm thầm. Hiện có CATTLE DELETE và
  BARN DELETE (2026-10-30, chuồng tạo nhầm chưa từng dùng; mọi thành viên đều thấy
  chuồng nên tombstone không cần luật hiển thị riêng). Client xóa cattle và cache
  khối lượng phụ thuộc để tránh dữ liệu con mồ côi; với BARN chỉ xóa bản ghi chuồng,
  vì server chỉ cho xóa chuồng không còn gì trỏ tới.
- Chưa triển khai job retention; chưa chốt kiểm thử mobile hoặc Phase 2.
- Kiểm chứng: 16 test feed mới pass; full Core regression 105 suites / 743 tests,
  0 failure/error, 2 skip (`VisionFastApiSmokeTest`, `Phase1CDemoSeedTest`), Maven exit 0.
  Lượt full đầu lỗi do PostgreSQL test từ chối kết nối; số liệu trên thuộc lượt chạy lại.
- Review độc lập đã đọc các file mới và các dependency liên quan nhưng được giới
  hạn thời gian, không đưa kết luận sạch tuyệt đối. Còn một trường hợp nhỏ chưa
  chuẩn hóa mã phục hồi: journal chứa entity_type ngoài enum hiện tại. Không có
  producer thông thường tạo giá trị này; chưa kiểm thử runtime tình huống dữ liệu
  bất thường đó. Chi tiết và các gate đồng thời/producer còn lại nằm trong plan c3.

### Checkpoint 2D.3c2 — Bootstrap snapshot (2026-09-22, trạng thái tại checkpoint)

- `POST /sync/bootstrap {deviceId}` tạo snapshot và trả `snapshotCursor`, `expiresAt`;
  chưa trả dữ liệu nghiệp vụ hoặc token ACK. `GET /sync/bootstrap` nhận deviceId,
  cursor, limit (mặc định 100, tối đa 200) để tải từng trang đã lưu.
- Snapshot lấy watermark và 13 projection từ cùng transaction REPEATABLE READ;
  trang sau chỉ đọc `sync_snapshot_items`, không dựng lại dữ liệu từ bảng nghiệp vụ.
  Bao gồm cả dữ liệu có trước khi journal được triển khai. Không lấy giá nhập,
  đơn giá, chi phí, giá tham chiếu hoặc các chỉ số dẫn xuất chưa được journal hóa.
- Quyền tải snapshot theo policy đọc online: nhân viên chỉ thấy lịch cho ăn,
  chăm sóc, tiêm phòng và công việc được giao; target tiêm phòng theo lịch được
  giao. Các projection còn lại giữ phạm vi đọc theo trang trại như API hiện tại.
- Mỗi trang kiểm tra lại binding, trạng thái, role, scope version, protocol,
  expiry và retention floor. Scope thay đổi sau POST bị chặn trước khi trả data.
- Response trang: `{items,totalItems,hasMore,nextPageCursor,changesCursor}`;
  item gồm `{entityType,entityId,data}`. Chỉ trang cuối có `changesCursor` dùng
  được với ACK. Token trang snapshot **không** được ACK, kể cả sau khi tải xong.
  Retry trang giữ nguyên items; các chuỗi token trả về có thể khác.
- Giới hạn mặc định 100.000 items / 64 MiB payload JSON / transaction 30 giây,
  TTL 1 giờ. Có thể hạ caps bằng `app.sync.bootstrap.max-items/max-bytes`.
  Vượt caps trả 413 `SYNC_SNAPSHOT_TOO_LARGE`, rollback toàn bộ, không cắt dữ liệu.
- Một snapshot tạm cho mỗi device: POST mới thay thế snapshot cũ một cách nguyên
  tử; nếu tạo thất bại, snapshot hoàn chỉnh cũ vẫn còn. Không xóa dữ liệu nguồn
  hoặc hàng đợi trên thiết bị. Token snapshot cũ sau khi thay thế trả lỗi 400.
- V41 tạo các bảng snapshot/items/page-token. Mọi token chỉ lưu hash. Rate limit:
  POST 5/phút/IP; GET 120/phút/IP. OpenAPI: `openapi-sync-bootstrap-v1.yaml`.
- Mobile phải tải vào staging, đổi cache nguyên tử sau trang cuối và lưu cursor
  trước khi ACK; giữ queue độc lập. Chưa có `GET /sync/changes`, job retention,
  benchmark ở caps tối đa hoặc kiểm chứng mobile end-to-end; chưa chốt UC13/Phase 2.
- Snapshot giữ nguyên độ chính xác số thập phân qua NUMERIC → projection → JSON
  lưu trữ → HTTP; cấu hình đọc decimal chỉ áp dụng trong snapshot, không đổi mapper toàn hệ thống.
- Kiểm chứng ngày 2026-09-22: 22 tests chọn lọc pass (18 bootstrap integration,
  2 rollback-on-budget, 2 decimal unit). Full Core regression: 104 suites / 727 tests,
  0 failure/error, 2 skip (`VisionFastApiSmokeTest`, `Phase1CDemoSeedTest`), Maven exit 0.
- Còn bổ sung ở gate cuối 2D.3: rollback sau khi đã ghi một batch khi thay thế
  snapshot có dữ liệu; race đổi quyền trong lúc materialize/chờ lock và probe
  isolation của GET. Test hiện tại chưa chứng minh các tình huống đồng thời này.

### Checkpoint 2D.3c1 — Cursor và ACK (2026-09-21, trạng thái tại checkpoint)

- Đã có `POST /sync/ack`; OpenAPI: `openapi-sync-ack-v1.yaml`.
- Body `{deviceId,cursor}`. Cursor opaque ngẫu nhiên 256 bit, không phải sequence
  hoặc JWT; PostgreSQL chỉ lưu SHA-256 hash, TTL 30 ngày không gia hạn khi ACK.
- Mỗi lần dùng đều kiểm tra user/farm/membership/device hiện tại dưới farm lock,
  kèm scope version, role và protocol. Token khác binding trả lỗi chung, không
  tiết lộ scope, sequence hoặc thời hạn của thiết bị khác.
- ACK hợp lệ trả `{acknowledgedSequence,lastSyncAt}`. Sequence chỉ là thông tin
  trả về, không được gửi thay cursor. ACK lặp/lùi thành công nhưng không giảm
  watermark; ACK không tạo dữ liệu nghiệp vụ hoặc xác nhận command push.
- `SYNC_CURSOR_INVALID` (400): token sai/không tồn tại/khác binding.
  `SYNC_SCOPE_CHANGED` (409): scope version hoặc role khác lúc cấp token.
  `SYNC_BOOTSTRAP_REQUIRED` (410): token hết hạn, protocol khác hoặc dưới
  retention floor; bằng floor vẫn hợp lệ. Thiết bị/quyền bị thu hồi trả 403;
  phiên xác thực không hợp lệ có thể bị lớp security từ chối bằng 401 trước đó.
- V40 thêm `sync_cursors` và `sync_devices.last_ack_sequence`. Register/push
  không cập nhật lastSyncAt. Issuance và ACK rollback cùng transaction gọi chúng.
- Kiểm chứng: 25 test cursor/ACK/transaction mới pass; toàn Core Service 101 suites,
  705 test, 0 failure/error, 2 skip (`VisionFastApiSmokeTest`, `Phase1CDemoSeedTest`).
  Có kiểm thử hai HTTP ACK đồng thời và rollback cả sequence/lastSyncAt.
- **Chưa thể tích hợp đồng bộ tải xuống end-to-end:** issuer chỉ là service nội
  bộ, không có endpoint cấp cursor tùy ý; bootstrap/changes chưa mở. Bootstrap
  phải cấp cursor ACK-able sau trang cuối, không cấp qua các trang chưa hoàn tất.
  Snapshot storage/pagination, change visibility, retention cleanup và mobile
  staging vẫn là các gate tiếp theo; checkpoint này không chốt UC13 hoặc Phase 2.

## 1. Căn cứ và phạm vi

Nguồn quyết định là `BCKL.pdf`: trang PDF 44 (yêu cầu mobile/offline), 52
(RBAC), 60 (UC13), 78 (khối lượng), 85 (ảnh chờ xử lý), 132 (hai bảng sync)
và 138 (chống trùng, phiên bản). Số trang ở đây tính từ đầu file PDF.

Bảng RBAC và UC13 cho phép FARM_OWNER và FIELD_WORKER đồng bộ trong phạm vi quyền;
SUPER_ADMIN không thực hiện tác nghiệp offline. Trang PDF 144 nhấn mạnh thao tác
offline của nhân viên nhưng không tuyên bố độc quyền. Contract bám bảng RBAC;
cần thống nhất cách diễn đạt đoạn giao diện khi cập nhật báo cáo.

Backend hiện có `CattleCommandGuard`, kiểm tra tenant và receipt trong transaction.
Domain sync hiện có registry thiết bị và typed push; chưa có change feed. Offline không đồng nghĩa
với mọi API đều có thể xếp hàng; quyền được kiểm tra lại khi máy chủ nhận request.

### Danh sách command của lát cắt push đầu tiên

| Loại command | API nghiệp vụ hiện có | Xử lý |
|---|---|---|
| GROWTH_RECORD_CREATE | POST /cattle/{id}/growth-records | Ghi nhận lần cân |
| FEED_LOG_CREATE | POST /daily-feed-logs | Nhật ký cho ăn |
| CARE_RECORD_CREATE | POST /care-records | Bản ghi chăm sóc |
| VACCINATION_RECORD_CREATE | POST /vaccination-records | Kết quả tiêm phòng |

Đây là allowlist triển khai ban đầu, không phải khẳng định báo cáo giới hạn UC13
chỉ còn bốn chức năng. Push tái sử dụng DTO/service nghiệp vụ, bao gồm validation,
quyền và kiểm tra trạng thái bò/lịch tại thời điểm nhận. Không nhân bản SQL nghiệp vụ.
Không cho client truyền HTTP route, tên class, sender hoặc farm trong payload để
điều khiển dispatcher. Dữ liệu tham chiếu phải tồn tại trên máy chủ.

AI ảnh offline chỉ lưu ảnh/yêu cầu tại thiết bị; sau khi có mạng dùng luồng upload
và preview/save hiện hữu. ACK tiếp nhận không phải kết quả chẩn đoán hay xác nhận
lưu lịch sử. Thanh toán, xuất bán, kết thúc nuôi, cấu hình, quản lý nhân viên,
AI Agent và chat không thuộc allowlist push đầu tiên.

## 2. Thiết bị và quyền

Mọi route yêu cầu JWT, `X-Farm-Id`, user enabled, farm ACTIVE và membership ACTIVE.
Thiết bị là metadata, không thay thế token hoặc quyền. Server suy ra user/membership.
Không cho đổi chủ sở hữu thiết bị hoặc dùng ID của thiết bị khác để đọc/ACK/push.

- `POST /sync/devices`: body `{installationId, platform, appVersion}`; installationId
  là UUID sinh tại app, platform là ANDROID/IOS. Server cấp deviceId; đăng ký lại
  cùng user/membership/installation trả cùng thiết bị. AppVersion dài 1–64 ký tự.
- `POST /sync/devices/{deviceId}/revoke`: idempotent, chỉ chủ sở hữu được thu hồi.
- Thiết bị gắn một membership. Đổi farm cần đăng ký binding khác, hàng đợi/cache
  luôn tách theo user/farm/device; logout khóa truy cập cache, không gửi dữ liệu cũ
  bằng phiên tài khoản mới.

Schema dự kiến `sync_devices`: id, user_id, farm_membership_id, installation_id,
platform, app_version, status (ACTIVE/REVOKED), last_sync_at, created_at, updated_at.
Unique (user_id, farm_membership_id, installation_id). Audit timestamps dùng Instant.

## 3. Push và idempotency

`POST /sync/push`, tối đa 50 operations, body tối đa 256 KiB:

```json
{
  "deviceId": "UUID",
  "operations": [
    {
      "operationId": "UUID",
      "type": "GROWTH_RECORD_CREATE",
      "entityId": "UUID cua cattle",
      "payload": {}
    }
  ]
}
```

`payload` phải đúng DTO request của loại command; ví dụ trên chỉ minh họa envelope,
payload rỗng không phải bản ghi khối lượng hợp lệ. OpenAPI push phải khai báo
`oneOf` theo discriminator `type` trước khi cung cấp cho frontend.

Server kiểm tra kích thước, cấu trúc, thiết bị và quyền trước khi xử lý; request sai
envelope bị từ chối toàn bộ. Sau đó xử lý tuần tự, một transaction cho mỗi operation.
Command sau không phụ thuộc resource mới do command trước tạo trong bản đầu.
Lỗi của một operation không rollback các operation khác đã commit.

Receipt được scope bởi farm, user, device, operationId. Hash gồm type, entityId và
payload chuẩn hóa. Cùng operationId/cùng nội dung trả kết quả cũ; khác nội dung trả
CONFLICT. Không dùng thời gian client để xác định thứ tự hoặc bỏ qua validation.
Domain write, domain receipt và sync receipt phải commit/rollback cùng nhau; farm
lock đi trước device/receipt/domain locks, tuân thủ thứ tự của guard hiện tại.
Adapter chuyển operationId thành Idempotency-Key ổn định và gọi service qua Spring
proxy; không self-invocation làm mất transaction boundary.

HTTP 200 dùng ApiResponse, data.results có operationId, status, resourceId, code,
message. Status mỗi operation: APPLIED, REPLAYED, CONFLICT, REJECTED, RETRYABLE.
APPLIED/REPLAYED chỉ trả sau commit; resourceId là ID máy chủ. Lỗi hạ tầng chưa chắc
commit trả RETRYABLE hoặc HTTP 503 để client gửi lại cùng operationId.
Không lưu thất bại transient thành receipt thành công. Không trả SQL/raw exception.

Mất response sau commit: retry cùng operationId; tuyệt đối không tạo ID mới.
Payload được người dùng sửa sau REJECTED/CONFLICT tạo operationId mới và giữ bản
gốc trong lịch sử local. Khi mất quyền, dừng queue; không phát lại receipt trước
khi xác thực quyền hiện tại.

## 4. Pull và ACK

Triển khai sau device/push; không công bố đồng bộ hai chiều hoàn tất chỉ vì push đạt.
Pull chỉ bao gồm dữ liệu cần cho bốn nghiệp vụ trên: hồ sơ bò tối thiểu, chuồng,
đợt nuôi liên quan, danh mục thức ăn, lịch cho ăn/chăm sóc/tiêm phòng và các bản ghi
được role hiện tại phép đọc. DTO phải tách khỏi entity và không trả chi phí/báo cáo
hoặc dữ liệu tài khoản chỉ vì thiết bị cùng farm.

- `GET /sync/changes?deviceId=...&cursor=...&limit=...`: limit mặc định 100, tối đa 200;
  trả changes, nextCursor, hasMore. Cursor opaque, bound farm/user/device/scope.
- Change có entityType, entityId, operation (UPSERT/DELETE), version, changedAt, data.
  DELETE là tombstone có ID/version, không mang payload cũ.
- `POST /sync/ack`: body deviceId, cursor; chỉ nhận cursor do server đã cấp cho
  thiết bị, tiến đơn điệu. ACK chỉ ghi vị trí đã lưu vào SQLite, không xác nhận
  command nghiệp vụ hoặc tự kích hoạt side effect.
- Cursor hết retention trả 410 với yêu cầu bootstrap; không âm thầm trả feed rỗng.

Bootstrap phải có snapshot/pagination nhất quán với change feed, bao gồm xóa dữ liệu
cache đã mất quyền. Chi tiết snapshot token và retention là quyết định của lát cắt
pull, chưa được coi là API khả dụng trong lát cắt device/push.

Không dùng đơn thuần timestamp hoặc BIGSERIAL làm bằng chứng thứ tự commit: transaction
có số nhỏ có thể commit sau số lớn và bị bỏ sót khi cursor tiến. Thiết kế pull phải
chứng minh writer serialization theo farm hoặc chọn cơ chế commit-safe tương đương.
Mọi nguồn ghi online, sync, scheduled job cần tham gia change feed trong transaction.

`sync_change_logs` theo báo cáo lưu farm_id, device_id nullable cho server changes,
changed_by nullable cho job, entity_type/id, operation, version, changed_at,
operation_id, request_hash, processing_status và conflict metadata phù hợp.
Không trộn sequence commit của feed với operationId của retry; ràng buộc unique cho
receipt và feed được cụ thể hóa ở migration từng lát cắt.

## 5. Phân kỳ và kiểm thử

### Snapshot nền tảng 2D.3a — 2026-09-20

V38 tạo `sync_farm_counters` và `sync_change_logs`. Internal `SyncChangeJournal`
và repository bắt buộc tham gia transaction hiện có (MANDATORY), kiểm tra metadata
actor/device cùng farm, giới hạn payload 256 KiB, cấp sequence transaction theo farm
và lưu tombstone không payload. Producer vẫn phải authorize và khóa farm trước domain
rows; journal không thay thế authorization. Chưa có producer gọi journal, chưa có
bootstrap/pull/ACK hoặc retention job.

Verification: 15 tests mục tiêu PASS (schema 7, journal 8). Selected regression gồm
journal 8 + schema 7 + push 9 + devices 4 + cattle 22 + feeding/care 29 +
health/vaccination 21 = 100 tests, zero failures/errors/skips theo Surefire của lượt
20/09. Sau review, đã chạy lại regression 100/100 PASS lúc 12:07, Maven exit 0;
test concurrency xác nhận writer B đang bị A chặn bằng `pg_blocking_pids` trước
khi release A. Chưa chạy toàn bộ suite repository.

Hậu kiểm SQL: không còn farm fixture `journal_*`/`push_*` hoặc constraint `test_sync_*`;
V38 success trong schema test. JVM regression cuối PID 25248 đã kết thúc. Không tạo container,
không sửa dữ liệu database ứng dụng. Review độc lập đã hoàn tất và reviewer đã đóng;
finding P2 về bằng chứng contention đã sửa bằng test, không thay production code.
Nền tảng 2D.3a đạt gate để chuyển sang inventory/projection và producer coverage 2D.3b.

### Snapshot projection 2D.3b1 — 2026-09-20

`SyncCoreProjections` và `SyncCoreProjectionMapper` định nghĩa allowlist riêng cho
CATTLE, BARN, PRODUCTION_BATCH, GROWTH_RECORD. Không đưa purchasePrice, occupancy
hoặc adgKgPerDay vào payload offline. SOLD/EXITED vẫn được giữ; cattle đã xóa mềm
bị mapper từ chối để producer dùng DELETE/tombstone. Mapper không thay quyền truy
cập, không ghi journal và không bổ sung route public.

Unit mapper 6 tests và application JsonMapper serialization 4 tests đã PASS.
Full core-service suite kết thúc ngày 20/09 lúc 17:08, Maven exit 0: 94 suites,
657 tests, 655 passed, 0 failures/errors, 2 skipped. Hai test opt-in không chạy:
VisionFastApiSmokeTest (chưa cấp vision.smoke.python) và Phase1CDemoSeedTest
(không bật phase1c.demo). Không suy ra xác minh AI service thực từ kết quả này.

Reviewer độc lập không thực hiện được do usage limit; đã tự review phạm vi projection,
không tuyên bố có independent-review approval. JVM test PID 22864 đã thoát.
Không thay DTO online, dependency, migration hoặc tạo container mới; chưa commit.
Producer integration, chín projection còn lại, visibility invalidation,
bootstrap/pull/ACK và mobile vẫn là các gate tiếp theo; UC13 chưa hoàn tất.

### Snapshot core producers 2D.3b2 — 2026-09-20

Đã nối `SyncCoreChangePublisher` (MANDATORY) vào CattleService, CatalogService,
SaleTransactionService.confirm và CattleExitService.confirm. Event được ghi cùng
transaction với nghiệp vụ, bên trong action idempotency; sale-preview replay với
key khác cũng không phát trùng. Sync push growth đi qua cùng producer, không hook
thêm tại worker. Soft-delete phát tombstone; sale/exit phát CATTLE UPSERT trạng thái
SOLD/EXITED. Không đổi API online hoặc schema; deviceId để null vì service không
nhận trusted device context, changedBy là actor đã authorize.

Verification cuối lúc 22:16: `mvn -q -f services/core-service/pom.xml test`, exit 0;
96 suites, 666 tests = 664 PASS + 2 opt-in SKIP, 0 failure/error. Chín test producer
kiểm tra core changes, immutable payload, replay, rollback intake/sale/exit,
MANDATORY, cross-farm rejection và push growth replay. Hai skip vẫn là smoke FastAPI
thực và seed demo, không phải producer test.

Cleanup test bổ sung journal/counter theo farm fixture; hậu kiểm không còn farm
`producer_*` hoặc constraint `test_terminal_*` ở hậu kiểm lượt cuối. JVM 12652 đã thoát.
Reviewer Noether không trả review do usage limit và đã được đóng; chỉ self-review.
Chưa commit/push. Hai khoảng trống coverage đã được bổ sung: lỗi ở SOLD event thứ hai
rollback nguyên trạng sale plan/items/audit; retry và hai đường replay chỉ hoàn tất
plan, tăng version và ghi SALE_CONFIRMED một lần. Bốn request sale/exit khác farm
hoặc FIELD_WORKER đều bị từ chối, không đổi watermark/event count, không tiêu thụ
preview hoặc tạo terminal record/receipt. Lượt bổ sung này chỉ sửa test và cleanup,
không sửa production code. Log: `services/core-service/target/terminal-coverage-full.log`.
Các projection/writer nghiệp vụ còn lại, scope invalidation, pull/bootstrap/ACK
và mobile vẫn chưa hoàn tất.

### Snapshot triển khai 2D.2

Regression ngày 2026-09-19, đối chiếu kết quả 2026-09-20: 85 tests (push 9, device 4, cattle lifecycle 22,
feeding/care 29, health/vaccination 21), zero failures/errors/skips; Maven exit 0.
PostgreSQL 55432/smartcattle_test và Redis 16379/DB15. YAML và bốn schema refs của
push đã kiểm tra; đây không phải kiểm định OpenAPI đầy đủ bằng validator chuyên dụng.

`POST /sync/push` đã có typed dispatcher cho bốn command nêu trên; contract máy đọc
tại `openapi-sync-push-v1.yaml`. Mỗi operation chạy trong transaction riêng, cùng
transaction với nghiệp vụ và receipt. V37 tạo `sync_push_receipts`, tách biên nhận
inbound khỏi `sync_change_logs` dành cho change feed tương lai. Chưa có pull/ACK
hoặc cập nhật `lastSyncAt` để tuyên bố hoàn tất một lượt đồng bộ hai chiều.

Envelope/payload không hợp lệ làm cả request thất bại trước khi ghi. Lỗi nghiệp vụ
trả kết quả riêng từng operation. Cùng device/operationId và payload đã chuẩn hóa
qua DTO trả `REPLAYED`; khác hash trả `CONFLICT`. Chuẩn hóa DTO không cam kết mọi
biểu diễn số hoặc chuỗi tương đương về nghiệp vụ đều cho cùng hash: client phải
giữ nguyên command khi retry. Lỗi bất ngờ có thể trả 500 sau khi operation trước
đã commit; retry với ID cũ để nhận lại receipt, không tạo ID mới.

Kiểm thử tích hợp push bao phủ bốn loại ghi, replay, retry đồng thời, partial
results, đổi payload cùng ID, thiết bị chéo chủ/trang trại, thu hồi thiết bị,
batch không hợp lệ và rollback nghiệp vụ khi lưu receipt thất bại. Bổ sung test
batch rỗng/quá 50/trùng ID, body quá 256 KiB, FIELD_WORKER ghi nhận khối lượng,
membership bị vô hiệu hóa chặn replay, bò SOLD/EXITED chặn cân mới và lịch chăm
sóc đã hủy chặn ghi nhận kết quả. Trạng thái terminal/lịch hủy được seed trực tiếp
trong fixture để kiểm tra push; không thay thế kiểm thử toàn bộ luồng xuất bán/hủy lịch.
Hai kỳ vọng test ban đầu được sửa từ một bản ghi cân về không có bản ghi cân:
khối lượng nhập đàn lưu riêng trong hồ sơ nhập, không phải growth_records.
Không thay đổi production code trong lượt bổ sung test này.

Các test cleanup đã hoàn thành không lỗi. Kiểm tra SQL độc lập sau đó chưa chạy
được vì Docker Desktop bị người dùng pause; không tự ý resume Docker. Chưa chạy
toàn bộ test suite của repository. Kiểm thử mobile thực, mất mạng/app restart
và đồng bộ hai chiều vẫn thuộc gate tích hợp tiếp theo, không suy ra từ replay test.

1. **2D.1 — device registry:** migration số kế tiếp (hiện dự kiến V36, kiểm tra lại
   trước khi tạo), đăng ký/thu hồi, tests role/tenant/ownership/retry. Không sửa V7.
2. **2D.2 — push:** typed allowlist bốn command, receipt nguyên tử, partial results;
   test mất response, concurrent retry, payload khác cùng key, quyền bị thu hồi,
   bò SOLD/EXITED, lịch đổi trạng thái, rollback khi receipt thất bại.
3. **2D.3 — pull/bootstrap/ACK:** chốt snapshot/cursor/retention và mọi producer;
   test concurrent commit ngược thứ tự, tombstone, đổi quyền, cursor giả/chéo tenant,
   snapshot qua nhiều trang trong lúc có cập nhật, ACK lặp/lùi và hết retention.
4. **Tích hợp mobile:** queue SQLite, backoff cho 429/5xx theo Retry-After,
   khôi phục sau app restart, pending/conflict UI; phối hợp đồng đội, tách khỏi BE.

Gate: integration tests dùng PostgreSQL disposable 55432/smartcattle_test và Redis
16379/DB15 hiện có. Không dùng database ứng dụng. Unit test DTO/dispatcher và OpenAPI
validation trước handoff. UC13 chỉ hoàn tất khi cả hai chiều và mobile integration
được xác minh; Phase 2 tiếp tục mở trong lúc thực hiện các lát cắt này.

### Snapshot operation projections 2D.3b3 — 2026-09-21

Đã định nghĩa allowlist projection nội bộ cho chín loại dữ liệu vận hành: danh mục
thức ăn, lịch cho ăn, nhật ký cho ăn, lịch chăm sóc, bản ghi chăm sóc, lịch tiêm
phòng, target tiêm phòng, bản ghi tiêm phòng và công việc. Projection được tách khỏi
DTO/entity online để kiểm soát chính xác field được phép đưa vào change feed tương lai.

Giá tham chiếu thức ăn, đơn giá, chi phí và mọi field tài chính bị loại khỏi payload;
quantity/quantityKg, lịch, trạng thái, assignment, nội dung chăm sóc và lịch sử tiêm
phòng vẫn được giữ để phục vụ vận hành offline. Mapper chỉ chuyển đổi dữ liệu đã được
service online authorize; nó không tự cấp quyền đọc và không thay thế scope policy.

Verification: `SyncOperationProjectionSerializationIntegrationTest` đạt 6/6 PASS
với `MAVEN_EXIT=0`; test kiểm tra exact JSON field set, nullable relationship,
business date/time, enum/status và financial-field exclusion. Chưa nối producer cho
chín projection, chưa xử lý invalidation khi đổi assignee/membership và chưa mở
pull/bootstrap/ACK. Vì vậy 2D.3b3 chỉ là nền projection, chưa hoàn tất UC13.

### Snapshot operation producers 2D.3b4 — 2026-09-21

Đã nối change journal vào các đường ghi của feed, chăm sóc, tiêm phòng và công việc.
Publisher dùng transaction bắt buộc và nhận bản ghi cuối cùng sau khi service đã kiểm
tra quyền. Các đường tạo/sửa lịch, ghi hoặc void nhật ký, thay đổi target/kết quả tiêm
phòng, cập nhật task, materialize thủ công và materialize scheduler đều được bao phủ.

Refresh target tiêm phòng chỉ phát các target thực sự thay đổi; task phát event sau
insert/update để không bỏ qua đường ghi trực tiếp qua `MaterializeRepository`. Device ID
để null cho thay đổi do server tạo, còn `changedBy` là actor đã được authorize.

Verification: `SyncOperationProducerIntegrationTest` đạt 2/2 PASS; các regression liên
quan đạt `SyncCoreProducerIntegrationTest` 6/6, `SyncOperationProjectionSerializationIntegrationTest`
6/6, `FeedingCareIntegrationTest` 29/29 và `HealthVaccinationIntegrationTest` 21/21,
Maven exit 0. Test bao phủ allowlist tài chính, replay không phát trùng và rollback
toàn transaction khi journal bị lỗi. Full core-service suite đạt 98 test suites,
674 tests, 0 failure, 0 error và 2 skipped; Maven exit 0. Log kiểm thử:
`services/core-service/target/operation-producer-full.log`.

Các gate còn lại: invalidation khi đổi assignment/membership, pull/bootstrap/ACK,
retention/cursor và tích hợp mobile SQLite/offline restart. Chưa mở API pull và chưa
tuyên bố UC13 hoàn tất.

### Scope invalidation 2D.3b5 — 2026-09-21

V39 bổ sung `farm_memberships.sync_scope_version` với giá trị khởi tạo bằng `0`.
`SyncScopeVersionService` tăng watermark nguyên tử trong cùng transaction với
mutation nguồn, không tự cấp quyền và không thay đổi role/membership status.

Các writer tạo hoặc đổi assignee cho lịch cho ăn, chăm sóc và tiêm phòng đều cập
nhật scope version: tạo lịch có assignee tăng version của membership mới; đổi
assignee tăng version của cả membership cũ và mới. Các đường ghi kết quả, đổi trạng
thái, refresh target và materialize task không tự thay đổi tập dữ liệu nhìn thấy nên
không tăng version. `WorkTaskMaterializationService` không bị sửa vì chỉ materialize
theo assignment đã có từ source schedule.

Verification: focused scope/producer regression đạt 56/56; full Core suite đạt
99 test suites, 680 tests, 0 failure, 0 error và 2 skipped; Maven exit 0. Test dùng
PostgreSQL `127.0.0.1:55432/smartcattle_test` và Redis `127.0.0.1:16379` DB15.

Lát cắt này chỉ chuẩn bị watermark nội bộ. Chưa mở pull/bootstrap/ACK, chưa trả lỗi
`SYNC_SCOPE_CHANGED`, chưa có retention/cursor và chưa tích hợp mobile SQLite/offline
restart. UC13 vẫn chưa được tuyên bố hoàn tất.

### Bổ sung UC27/28 (2026-09-27)

Snapshot và event WORK_TASK mới có `sourceType`, `version`, tiến độ và các trường
lifecycle. Payload journal cũ không được sửa hồi tố; client gặp event thiếu `version`
phải refetch/bootstrap, không mặc định version=0. Sync push thêm
`WORK_TASK_START`, `WORK_TASK_PROGRESS`, `WORK_TASK_COMPLETE` với `entityId` là
task ID. Gửi lệnh phụ thuộc theo thứ tự, chỉ tăng expectedVersion sau APPLIED hoặc
REPLAYED; dừng/refetch khi CONFLICT/REJECTED. Giao lại tăng scope version cho hai
membership và chặn worker cũ cả khi replay receipt. Chi tiết:
[UC27/28 work lifecycle](uc27-28-work-lifecycle.md).
