# Backend security patch — bàn giao triển khai

Ngày kiểm chứng: 04/10/2026. Nhánh: `feature/phase-3a-agent`.
Base commit: `b3c83876a1ca0c184443398facf1abcaef78c6ea`.
Kiểm chứng thực hiện trên bản sửa xuất phát từ base commit trên.
Tài liệu mô tả bản vá và bằng chứng kiểm chứng; trạng thái deploy cần xác nhận riêng.

## Phạm vi và ảnh hưởng tới FE

- **Password reset:** link vẫn single-use, TTL 15 phút. Link được gắn với credential
  lúc cấp; đổi/reset mật khẩu hoặc nhận lời mời nhân viên làm link cũ mất hiệu lực.
  Logout-all đơn thuần không làm mất hiệu lực link. Sau nâng cấp, link cấp bởi bản cũ
  bị từ chối an toàn; FE cho người dùng xin link mới qua `/auth/forgot-password` khi gặp
  `INVALID_RESET_TOKEN`. Không đổi payload hoặc endpoint.
- **Subscription:** tạo/replay đơn, checkout và đối soát thủ công kiểm lại quyền
  sau khi chờ khóa trang trại; tạo đơn còn kiểm lại sau khóa catalog. Trang trại bị
  đình chỉ, membership/tài khoản bị vô hiệu hóa hoặc mất vai trò owner trong lúc chờ
  thì trả `403`, không gọi provider. Luồng nội bộ vẫn lưu bằng chứng thanh toán đã
  tiếp nhận hợp lệ để không làm mất kết quả giao dịch.
- **Numeric input:** giữ Spring Boot `4.1.1`; Jackson 3 dùng BOM `3.1.7`, Jackson 2
  dùng BOM `2.21.7`. FE nên gửi JSON number theo OpenAPI; chuỗi số ngắn hợp lệ vẫn
  tương thích. MVC giới hạn chuỗi decimal theo numeric parser, mặc định 1.000 ký tự,
  trước khi trim/parse; vượt giới hạn trả `400`. Chuỗi văn bản, ngày và ID không đổi.

Không có migration mới, biến môi trường mới hoặc thay đổi quota thương mại.
Không đổi chính sách access token sau logout. Bản vá ban đầu không đổi chính sách
diagnosis đang xử lý; phần bổ sung được duyệt sau đó mô tả riêng ở cuối tài liệu.
Không sửa demo FE/mobile.

## Kiểm chứng và giới hạn

- Core full regression: **2.128 test, 2.105 pass, 23 opt-in skip**, không failure/error.
  Có 31 test regression mới, gồm reset capability, khóa PostgreSQL thực tế,
  admission/replay bị thu hồi quyền và numeric parser/MVC.
- `mvn -q -DskipTests package`: thành công. Đã mở Boot JAR để kiểm tra dependency
  Jackson 2/3 đã vá, Spring Boot 4.1.1 và các class mới thực sự được đóng gói.
- Sau package, artifact validator và parser lifecycle: **8 test pass**; kiểm tra
  child process/temporary directory được thu hồi. Trong đó một test artifact vốn
  opt-in ở full run được chạy riêng; 22 opt-in case còn lại chưa được kiểm chứng.
- AI service: chạy lại **51 test pass** trong `.venv`, gồm model ONNX đóng gói và
  ingestion boundary; không dùng Gemini, R2, email hoặc PayOS thật.
- `git diff --check`: đạt. GitNexus được dùng để đối chiếu phạm vi; index chưa cập
  nhật các symbol mới nên không dùng kết quả graph thay cho Git diff/test thực tế.

Bằng chứng Core: `.superpowers/attachments/87b62271f3744dbbbd7c108ed1d07aff/`.
Thư mục này được ignore, không commit XML/log/build artifact hoặc secret.
Full regression dùng PostgreSQL test 55432, Redis test 16379/DB 15; không dùng DB dev.

Đây là kiểm chứng các finding được duyệt, **không phải chứng nhận backend không
còn lỗ hổng**. Live provider, tải đồng thời, TLS/private bucket của deployment và
tích hợp FE/mobile thực tế vẫn cần gate riêng. Chưa kiểm chứng image Docker mới
hoặc bản đang phục vụ request sau deploy.

## Triển khai bản vá Core

Chạy từ repo root, với PostgreSQL/Redis hiện có và cấu hình `.env` hợp lệ:

```powershell
docker compose --env-file .env -f infrastructure/docker/docker-compose.dev.yml build core-service
```

Build không đồng nghĩa container hiện tại đã dùng bản mới. Khi chủ động triển khai
dev, dừng toàn bộ instance Core cũ rồi thay container; không chạy mixed-version
nếu muốn dựa vào reset capability được gắn credential:

```powershell
docker compose --env-file .env -f infrastructure/docker/docker-compose.dev.yml stop core-service
docker compose --env-file .env -f infrastructure/docker/docker-compose.dev.yml up -d --no-deps --force-recreate core-service
docker compose --env-file .env -f infrastructure/docker/docker-compose.dev.yml ps core-service
```

Việc stop/recreate sẽ ngắt Core trong lúc thay container. Core khởi động với cấu hình
thật có thể chạy email worker hoặc tác vụ provider đã bật; chỉ thực hiện khi người
vận hành chủ động cho phép. Không cần xóa/reset database, Redis hoặc Docker volume;
không dùng `down -v`, `FLUSHDB` hay ghi đè `.env`. Không gửi `compose config`/secret
vào chat hoặc tài liệu bàn giao. Prod cần lịch triển khai và xác nhận cấu hình riêng;
không áp các lệnh dev vào prod một cách tự động.

Sau deploy, kiểm tra readiness và các luồng reset mới, Sale Plan dùng chuỗi số ngắn,
tạo/replay đơn gói dịch vụ. Dùng tài khoản/dữ liệu test và provider giả cho regression;
không tạo thanh toán thật chỉ để xác nhận bản vá.

## Phạm vi bản vá

Một commit backend-security là hợp lý vì test tích hợp chung bao phủ cả auth và
numeric binding. Không cần tách nhỏ chỉ để tăng số commit.

Các file thuộc bản sửa:

- `services/core-service/pom.xml`
- `services/core-service/src/main/java/com/smartcattle/core_service/config/JacksonConfig.java`
- `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/AuthService.java`
- `services/core-service/src/main/java/com/smartcattle/core_service/domain/auth/service/PasswordResetRedisService.java`
- `services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/service/SubscriptionOrderService.java`
- `services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/service/PaymentDispatchService.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/integration/auth/BackendSecurityRegressionIntegrationTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/common/json/JacksonNumericParsingTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/integration/subscription/SubscriptionAdmissionRaceIntegrationTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/integration/farm/FarmWorkerManagementIntegrationTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/integration/foundation/RedisFoundationIntegrationTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/integration/subscription/SubscriptionOrderTimingTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/domain/auth/service/AuthHardeningTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/domain/auth/service/AuthServiceTest.java`
- `docs/api/README.md`
- `docs/api/core-email-module-handoff.md`
- `docs/api/backend-security-patch-handoff.md`

Giữ riêng thay đổi có sẵn ở `AGENTS.md`, `CLAUDE.md`, thesis/diagram/planning và
`BCKL.pdf`; các file này không thuộc commit bản vá bảo mật.

## Bổ sung được duyệt — race lưu chẩn đoán

Ngày 04/10/2026, xuất phát từ commit `ddcf5e75d25194d686c6c063dde3f1bc7ecad289`.
Không có migration, biến môi trường hay payload mới. Phạm vi bổ sung: chỉ
`DiagnosisPersistenceService.finalizeSave`, regression mới và contract/tài liệu UC10.

- Sau promote ảnh trên R2, giao dịch SQL cuối khóa theo thứ tự farm → actor →
  membership → preview → cattle. Kiểm quyền bằng SQL mới sau khi chờ khóa,
  không dùng principal/membership JPA đã cache. Giữ khóa quyền đến commit.
- Farm bị đình chỉ, membership bị vô hiệu hóa hoặc tài khoản bị khóa thắng
  trước admission cuối: trả `403`, không có `diagnosis_records` hay cleanup intent
  của một lần save thành công. Worker đang ACTIVE vẫn được Save.
- Save đã được nhận trong giao dịch cuối: cho hoàn tất; thu hồi sau đó không
  xóa hồ sơ. Nhánh replay của finalization vẫn kiểm quyền trước khi trả kết quả.
- Không ngắt yêu cầu AI/R2 đã gửi, không hoàn/tính lại quota inference đã hoàn tất.
  Bản ghi `SAVING` được giữ cho cleanup có fencing/grace hiện có; cleanup nội bộ
  không phụ thuộc quyền người dùng và giữ retry nếu xóa object thất bại.
  Ảnh được history tham chiếu không thuộc danh sách reclaim.

Test mới: `DiagnosisSaveRevocationIntegrationTest` có 11 case, dùng khóa PostgreSQL
thật và storage giả; không gọi provider live. Đã quan sát bản cũ có 10 failure,
không error, trước khi thêm guard; sau sửa cả 11 pass. Hồi quy tập trung bao gồm
chẩn đoán, cleanup, AI usage và subscription admission: **86 pass, không skip**.
YAML OpenAPI parse được; endpoint Save giữ response `403` theo contract hiện có.

Toàn bộ Core được chạy: 2.139 case, 23 opt-in skip. Lượt full đầu có 67 failure
trong 13 class vaccination, tất cả tại cleanup vì runner dùng schema mặc định
`phase1b_verify_final` thay vì `attachment_a1_verify` mà các fixture này yêu cầu;
fixture ở HEAD cũng có guard đó, không phải lỗi chẩn đoán được bản sửa tạo ra.
Chạy lại đúng 13 class với schema yêu cầu: **67 pass, không failure/error/skip**.
Tổng hợp các lượt có **2.116 case pass, 23 skip**; không mô tả lượt full đầu là
toàn xanh. Log `full.log` giữ nguyên bằng chứng thất bại, `vaccination-rerun.log`
ghi lượt chạy lại. Đã dọn riêng 118 tài khoản/trang trại giả của lượt cleanup lỗi,
đối chiếu username ngẫu nhiên trong log và thời gian tạo; xác nhận không còn
fixture đó. Không reset/xóa schema, DB, volume hay dữ liệu dev.

`mvn -q -DskipTests package` thành công. Đã mở Boot JAR, xác nhận class persistence
thực sự chứa khóa SHARE cho actor/membership mới và vẫn đóng gói Spring Boot
4.1.1. Reviewer độc lập không tìm thấy defect mới trong hai file Java được rà;
reviewer đã đóng, tiến trình test đã thoát. Schema chẩn đoán riêng không còn
fixture (users/farms/previews/records đều bằng 0).

Bằng chứng và runner local được ignore: `tmp/diagnosis-save-race/`.
Các lệnh Maven bên dưới cần môi trường đã trỏ đúng PostgreSQL test 55432 và Redis
test 16379/DB 15, tắt email/provider live; không chạy trực tiếp với `.env` dev:

```powershell
mvn -q "-Dtest=DiagnosisSaveRevocationIntegrationTest,DiagnosisPersistenceIntegrationTest,DiagnosisPreviewPersistenceIntegrationTest,DiagnosisImageCleanupRepositoryIntegrationTest,DiagnosisServiceTest,DiagnosisImageCleanupWorkerTest,AiMeteredVisionRecoveryTest,SubscriptionAdmissionRaceIntegrationTest" test
mvn -q "-Dspring.flyway.default-schema=attachment_a1_verify" "-Dspring.jpa.properties.hibernate.default_schema=attachment_a1_verify" "-Dspring.datasource.hikari.schema=attachment_a1_verify" test
mvn -q -DskipTests package
```

Chỉ có hiệu lực trên runtime sau khi chủ động build/deploy Core mới. Lượt bổ sung
này không tự triển khai, commit hoặc push.
