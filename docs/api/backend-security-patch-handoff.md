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
Không đổi chính sách access token sau logout hay chính sách diagnosis đang xử lý
khi quyền bị thu hồi. Không sửa demo FE/mobile.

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
- `services/core-service/src/test/java/com/smartcattle/core_service/BackendSecurityRegressionIntegrationTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/JacksonNumericParsingTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/SubscriptionAdmissionRaceIntegrationTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/FarmWorkerManagementIntegrationTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/RedisFoundationIntegrationTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/SubscriptionOrderTimingTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/domain/auth/service/AuthHardeningTest.java`
- `services/core-service/src/test/java/com/smartcattle/core_service/domain/auth/service/AuthServiceTest.java`
- `docs/api/README.md`
- `docs/api/core-email-module-handoff.md`
- `docs/api/backend-security-patch-handoff.md`

Giữ riêng thay đổi có sẵn ở `AGENTS.md`, `CLAUDE.md`, thesis/diagram/planning và
`BCKL.pdf`; các file này không thuộc commit bản vá bảo mật.
