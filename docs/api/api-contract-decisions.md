# SmartCattle Core API — Contract decisions

> Trạng thái: chốt cho Phase 1A. Tài liệu này là hợp đồng triển khai hiện tại giữa Core Service, Web, Mobile và AI integration. Khi có thay đổi ở Phase sau, phải cập nhật tài liệu, OpenAPI và implementation trong cùng một thay đổi.

## 1. Nguồn và phạm vi

- `BCKL.pdf` là nguồn quyết định nghiệp vụ.
- `docs/architecture/smartcattle-architecture-decisions.md` là nguồn quyết định kiến trúc.
- `docs/api/openapi-core-v1.yaml` là hợp đồng máy đọc được cho Core API.
- Phase 1A chỉ chốt nền tảng Auth, tenant context, farm/cattle contract và Core → AI diagnosis boundary; chưa triển khai toàn bộ 47 bảng.

## 2. Base URL và versioning

- Base path: `/api/v1`.
- Core Service hiện chạy với Spring context path `/api/${API_VERSION:v1}`; controller path không lặp lại `/api/v1`.
- Không tạo endpoint không version trong phạm vi hiện tại.
- Mọi thay đổi phá vỡ contract phải tạo version mới hoặc có migration contract rõ ràng.

## 3. Response envelope

Mọi endpoint ứng dụng trả về envelope thống nhất:

```json
{
  "success": true,
  "code": "CATTLE_RETRIEVED",
  "message": "Cattle retrieved successfully",
  "data": {}
}
```

Quy ước:

- `success`: `true` khi request hoàn tất, `false` khi lỗi.
- `code`: mã ổn định để client xử lý, không dùng nội dung `message` làm điều kiện logic.
- `message`: thông báo mặc định, có thể được client dịch lại theo mã lỗi.
- `data`: payload thành công hoặc chi tiết validation; lỗi không có payload thì `null`.
- Lỗi validation dùng `code = INVALID_INPUT`, `data` là object `{field: message}`.
- Lỗi quyền dùng `401` khi chưa xác thực và `403` khi đã xác thực nhưng không đủ quyền.

Các HTTP status chính:

| Status | Ý nghĩa |
|---:|---|
| 200 | Đọc dữ liệu hoặc command hoàn tất |
| 201 | Tạo resource thành công, chỉ dùng khi endpoint cần phân biệt creation |
| 204 | Chỉ dùng cho endpoint không cần response body; ưu tiên envelope `200` cho API ứng dụng |
| 400 | Payload hoặc điều kiện nghiệp vụ không hợp lệ |
| 401 | Thiếu hoặc hết hạn xác thực |
| 403 | Không có role/membership phù hợp |
| 404 | Resource không tồn tại trong phạm vi được phép |
| 409 | Trùng resource, xung đột trạng thái hoặc idempotency conflict |
| 422 | Payload đúng định dạng nhưng không thỏa điều kiện nghiệp vụ sâu |
| 429 | Rate limit |
| 502/503/504 | External service lỗi, quá thời gian hoặc tạm thời không sẵn sàng |

## 4. Authentication và authorization

- Access token dùng `Authorization: Bearer <token>`.
- Refresh token chỉ được gửi đến `/auth/refresh`; client không tự suy ra quyền từ payload JWT.
- `SUPER_ADMIN`, `FARM_OWNER` và `FIELD_WORKER` là các role được hệ thống chốt.
- Client không được gửi trường `role` trong request đăng ký để tự cấp quyền.
- `platformRole` thuộc user; role nghiệp vụ trong farm thuộc `farm_memberships`.
- Endpoint nghiệp vụ phải kiểm tra cả role và membership active.
- `SUPER_ADMIN` không mặc nhiên có quyền đọc dữ liệu chăn nuôi chi tiết của mọi farm.
- Passkey challenge/registration state là dữ liệu tạm thời; Core Service kiểm tra lại user, challenge, origin và trạng thái credential ở bước verify.

## 5. Tenant context

- Endpoint nghiệp vụ theo farm yêu cầu header `X-Farm-Id`.
- Header chỉ là farm được người dùng chọn, không phải bằng chứng quyền truy cập.
- Server phải resolve `X-Farm-Id` qua token + `farm_memberships` và tạo `TenantContext` trước khi gọi application service.
- Không tin `farmId` do client gửi trong body hoặc query nếu không đối chiếu với tenant context.
- Repository/query bắt buộc có điều kiện farm scope; không có query nghiệp vụ “toàn bộ farm” cho user thông thường.
- Các endpoint quản lý resource có thể dùng `{farmId}` trên URL ở phase sau, nhưng vẫn phải kiểm tra chéo với membership; không được tạo hai cách chọn tenant cho cùng một endpoint.

## 6. Idempotency và retry

- Header `Idempotency-Key` dùng cho command có thể được gửi lại, tối đa 128 ký tự.
- Offline Mobile dùng `clientOperationId`; Core Service ánh xạ nó vào cùng cơ chế idempotency.
- Key được cô lập theo user, farm, HTTP method và route.
- Cùng key với cùng request hash được phép trả lại kết quả trước đó.
- Cùng key nhưng khác request hash trả `409 IDEMPOTENCY_CONFLICT`.
- Payment callback, sale confirmation, exit record và offline sync bắt buộc có idempotency.
- Không retry mù các command tạo hoặc chuyển trạng thái dữ liệu.
- Resilience4j chỉ retry external request an toàn hoặc có idempotency rõ ràng.

## 7. Pagination, filtering và thời gian

- Pagination dùng `page` bắt đầu từ `0`, `size` mặc định `20`, tối đa `100`.
- Bộ lọc không làm thay đổi tenant scope.
- `sort` có dạng `field,direction`; server chỉ cho phép whitelist field.
- Timestamp truyền bằng ISO-8601 UTC cho `Instant`.
- Ngày nghiệp vụ dùng `yyyy-MM-dd`; giờ lặp dùng `HH:mm:ss`.
- Server không dùng timezone do client gửi để thay thế timezone cấu hình nghiệp vụ.

## 8. Auth contract cần giữ tương thích

Các endpoint Auth hiện có được giữ path trong Phase 1B:

```text
POST   /auth/login
POST   /auth/refresh
POST   /auth/logout
POST   /auth/logout-all
POST   /auth/change-password
POST   /auth/forgot-password
POST   /auth/reset-password
GET    /auth/me
POST   /auth/passkey/register-options
POST   /auth/passkey/register-verify
POST   /auth/passkey/reauthenticate
POST   /auth/passkey/login-options
POST   /auth/passkey/login-verify
GET    /auth/passkey/list
DELETE /auth/passkey/{credentialId}
```

Đăng ký chủ trại là onboarding nghiệp vụ tại `POST /onboarding/farms`; API không cung cấp đăng ký tài khoản độc lập qua `/auth/register`.

`AuthResponse` tiếp tục có access token, refresh token, token type và user summary trong Phase 1B. User summary chỉ công bố `platformRole` ở cấp nền tảng và `memberships[].role` ở cấp trang trại; field `role` legacy không còn được trả trong API mới. Cột `users.role` vẫn được giữ trong database để tương thích dữ liệu và lịch sử migration, nhưng không được đọc để cấp quyền.

## 9. Migration order

Phase 1A chỉ chốt thứ tự, chưa chạy migration nghiệp vụ:

1. `V1__init_auth_schema.sql`: giữ làm baseline lịch sử của Auth hiện có.
2. `V2__farm_membership_and_roles.sql`: mở rộng identity/tenant gồm `platform_role`, tạo `farms`, `farm_memberships`, constraint/index và mapping an toàn từ field `role` cũ. Không tạo bảng `user_roles` độc lập nếu BCKL không yêu cầu.
3. `V3__farm_barn_batch_cattle.sql`: sử dụng `farms` đã có từ V2; tạo Barn/ProductionBatch/Cattle và các bản ghi intake, movement, growth theo thứ tự khóa ngoại.
4. `V4__feeding_care_health_expense.sql`: tạo nhóm vận hành, sức khỏe và chi phí.
5. `V5__sales_exit_and_reports.sql`: tạo xuất bán, kết thúc nuôi và projection/report query.
6. Các migration `V6+`: notification, subscription/payment, communication/support, sync và AI Agent theo từng phase.

Không sửa lại `V1` chỉ để làm cho nó giống mô hình mới. Nếu baseline cần điều chỉnh, tạo migration tiếp theo có dữ liệu backfill, constraint và rollback/recovery note rõ ràng. `ddl-auto` phải được chuyển về validate trước khi coi migration là nguồn schema duy nhất.

## 10. Cattle và diagnosis contract trong Phase 1A

Các endpoint được chuẩn bị contract trước khi implementation:

```text
GET    /farms
POST   /onboarding/farms
GET    /farms/{farmId}
PATCH  /farms/{farmId}
GET    /cattle
POST   /cattle
GET    /cattle/{cattleId}
PATCH  /cattle/{cattleId}
POST   /cattle/{cattleId}/intake
POST   /cattle/{cattleId}/movements
POST   /cattle/{cattleId}/growth-records
GET    /cattle/{cattleId}/history
POST   /diagnoses
```

Các endpoint cattle cần `X-Farm-Id`. `cattleId` phải được kiểm tra thuộc farm hiện tại. Không cho phép ghi dữ liệu vận hành mới cho cattle `SOLD` hoặc `EXITED`.

`POST /diagnoses` là boundary của Core Service: Core kiểm tra quyền, nhận ảnh hoặc reference ảnh, gọi AI Service qua adapter, kiểm tra response và quyết định lưu `DiseaseDiagnosis`. AI Service không được ghi trực tiếp PostgreSQL của SmartCattle.

Kết quả diagnosis chỉ gồm phạm vi `LSD` và `HEALTHY`, confidence, model version, processing time, source image reference và giới hạn hỗ trợ; không trả phác đồ điều trị hoặc kết luận lâm sàng.

## 11. External error contract

Khi AI Service, LLM hoặc Payment Gateway lỗi:

- Core Service trả mã lỗi ổn định, ví dụ `EXTERNAL_SERVICE_UNAVAILABLE`, `EXTERNAL_SERVICE_TIMEOUT` hoặc `EXTERNAL_SERVICE_RETRYABLE`.
- Không sinh dữ liệu giả để che giấu lỗi.
- Không ghi diagnosis/sale/payment thành công nếu bước external bắt buộc chưa xác nhận.
- Chi tiết kỹ thuật được ghi log/audit phù hợp nhưng không trả secret, access token hoặc stack trace cho client.

## 12. Gate trước Phase 1B

Phase 1A được xem là đạt khi:

- OpenAPI contract được lint thành công;
- Auth path và response envelope khớp controller hiện tại hoặc được đánh dấu rõ là thay đổi của Phase 1B;
- tenant context, idempotency và role boundary không còn mơ hồ;
- migration order cho Auth → Farm Membership được xác định;
- các foreign key nghiệp vụ của Phase 1C chưa được tạo ngoài contract;
- frontend có thể dùng OpenAPI/fixture mà không tự suy đoán response shape.

## 13. Điều chỉnh khi triển khai Phase 1B (2026-09-09)

- Quyết định ban đầu giữ `/auth/register` làm alias tương thích đã được thay thế ngày 2026-09-24. API công khai chỉ dùng `POST /onboarding/farms` để tạo tài khoản chủ trại cùng trang trại, membership và subscription mặc định trong một transaction; không cung cấp đăng ký tài khoản độc lập hoặc `POST /farms` để tự tạo thêm trang trại.
- Onboarding tạo user, farm, membership `FARM_OWNER`, subscription mặc định và refresh session trong một transaction PostgreSQL. Không nhận role hoặc lựa chọn gói trả phí từ client. Subscription foundation (`service_plans`, `farm_subscriptions`) được tạo sớm ở V2 vì UC19 cần; nghiệp vụ thanh toán tiếp tục ở phase sau.
- `User.platformRole` chỉ có `SUPER_ADMIN` hoặc null. `memberships[].role` mới mang `FARM_OWNER`/`FIELD_WORKER`. Field `User.role` đã được loại khỏi entity/DTO và không còn xuất hiện trong contract API.
- V2 vẫn ánh xạ dữ liệu legacy `ROLE_ADMIN` thành platform admin trong lúc nâng cấp. Cột `users.role` và các giá trị legacy khác được giữ nguyên để tương thích dữ liệu nhưng không còn là nguồn cấp quyền; không suy đoán trang trại cho user cũ. Membership cũ chưa có dữ liệu phải được đối chiếu trước khi bổ sung. Schema V1 giữ nguyên.
- JWT mới không phát hành claim `role`. Access token cũ còn claim này vẫn chỉ được chấp nhận nếu vượt qua các kiểm tra chữ ký, `ver`, user và trạng thái; claim legacy bị bỏ qua.
- `GET/PATCH /farms/{farmId}` đã triển khai làm vertical slice kiểm chứng tenant policy. PATCH hiện chỉ đổi `name`, giới hạn 150 ký tự, owner-only. X-Farm-Id nếu có phải trùng path; không có membership hợp lệ trả 403, kể cả SUPER_ADMIN. `GET /farms`, cattle và diagnosis mới là contract chờ phase tiếp theo.
- `TenantContext` là request scope; `TenantAccessPolicy` chỉ gán sau khi kiểm tra membership ACTIVE, farm ACTIVE và role. Các API nghiệp vụ mới phải gọi policy trong application service trước mọi truy cập dữ liệu.
- Refresh rotation khóa bản ghi PostgreSQL, mỗi token chỉ dùng một lần. Logout lặp lại một refresh token không tạo hiệu ứng thêm. Logout-all/change/reset tăng token version để vô hiệu hóa access token và refresh phiên cũ. Token legacy thiếu claim `ver` bị từ chối; đăng nhập lại hoặc refresh hợp lệ để nhận token mới.
- Auth không tự retry mutation. Onboarding gửi lại identity đã tồn tại trả 409, không tạo farm thứ hai; refresh/challenge/reset token đã dùng trả lỗi, không replay kết quả chứa secret. PATCH đổi tên là phép gán có hiệu ứng idempotent; chưa dùng kho Idempotency-Key chung cho các command phase sau.
- Forgot-password chỉ trả thông báo chung, không trả reset token hoặc expiry riêng của user. Gửi link qua SMTP; thiếu cấu hình gửi trả 503 cho mọi yêu cầu. Email chưa được kiểm chứng với nhà cung cấp thật. Reset token TTL 15 phút, Redis GETDEL một lần; nếu gửi mail lỗi token bị hủy và response vẫn không tiết lộ sự tồn tại của tài khoản.
- Passkey chỉ dùng RP ID/origin cấu hình server, không tin các header do client gửi; challenge Redis có TTL 5 phút, tiêu thụ nguyên tử, registration phải khớp chủ session đã xác thực. deviceId chỉ là metadata.
- Mật khẩu mới: ít nhất 8 ký tự, tối đa 72 byte UTF-8 (giới hạn BCrypt). Access token mặc định 15 phút; cấu hình JWT_EXPIRATION cũ có thể ghi đè nên cần kiểm tra khi triển khai. JWT_SECRET bắt buộc, không dùng fallback key công khai.
- Rate limit dùng sliding window Redis nguyên tử, định danh remoteAddr + handler; không tin X-Forwarded-For trực tiếp. Khi đặt sau NGINX phải cấu hình trusted proxy để có remoteAddr đúng; nếu chưa cấu hình, các request có thể dùng chung hạn mức theo IP proxy.
- CORS dùng allowlist cấu hình; Hibernate chỉ validate, Flyway quản lý migration. Chi tiết lỗi nội bộ không trả về client.

## 14. Điều chỉnh contract Phase 1C

Các quyết định dưới đây thay thế phần cattle dự kiến ở Phase 1A; cần đối chiếu OpenAPI và kiểm thử khi tích hợp UI.

- UC04 nhập bò là một command: `POST /cattle` tạo đồng thời hồ sơ và thông tin tiếp nhận, trạng thái ban đầu `ACTIVE`. UI không gửi hai request để tạo cattle rồi mới tạo intake. Đường dẫn `POST /cattle/{id}/intake` cũ không phải luồng nhập mới; hồ sơ đã có intake phải trả 409 khi thử ghi lần hai.
- Chủ trang trại quản lý chuồng, đợt nuôi, nhập/sửa hồ sơ và chuyển chuồng. Nhân viên được đọc dữ liệu thuộc trang trại và ghi nhận khối lượng; không được nhập bò hoặc sửa hồ sơ chỉ vì đang dùng ứng dụng di động. `SUPER_ADMIN` không có quyền vượt qua kiểm tra membership.
- `X-Farm-Id` chỉ lựa chọn phạm vi, không tự cấp quyền. Mọi truy vấn nghiệp vụ phải kiểm tra membership, trạng thái trang trại và role; các liên kết chuồng/đợt/cá thể còn được kiểm soát cùng trang trại ở cơ sở dữ liệu.
- Không sửa `barnId` hoặc trạng thái `SOLD`/`EXITED` qua PATCH hồ sơ. Chuyển chuồng sử dụng endpoint riêng, có lịch sử và kiểm tra sức chứa. Luồng xuất bán/kết thúc nuôi được triển khai ở phase nghiệp vụ tương ứng, không giả lập bằng PATCH trạng thái.
- Giá mua được lưu trong thông tin nhập bò. `expense_records` thuộc phase tài chính tiếp theo; không nhận `expenseRecordId` chưa có đối tượng để kiểm tra. Khi tích hợp tài chính phải thống nhất nguồn ghi nhận để tránh tính giá mua hai lần.
- ADG là chỉ số của từng cá thể, tính từ lần cân hợp lệ trước đó với khoảng ngày dương. Thiếu dữ liệu hoặc hai mốc cùng ngày trả giá trị chưa xác định, không thay bằng 0. Giá trị âm được giữ để phản ánh giảm khối lượng. FCR chưa thuộc Phase 1C.
- Danh sách và lịch sử phải phân trang, giới hạn tối đa 50 bản ghi mỗi trang. Huy cần dùng response DTO, không phụ thuộc cấu trúc phân trang nội bộ của Spring Data.
- Các command cattle có `Idempotency-Key`: cùng khóa và cùng payload phát lại kết quả đã lưu; cùng khóa nhưng payload khác trả 409. Quyền truy cập được kiểm tra lại trước khi phát lại. Khóa được cô lập theo người dùng, trang trại và thao tác, không dùng làm cơ chế vượt quyền.
- Migration V3 là migration bổ sung. V1/V2 giữ nguyên; bộ kiểm thử dùng schema riêng, không tự nâng cấp schema `public` của dịch vụ đang chạy. Fixture cho UI chỉ được nạp chủ động vào schema demo và không cung cấp mật khẩu mặc định.
