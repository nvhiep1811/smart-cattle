# Hướng dẫn chạy SmartCattle

Từ máy trống đến khi chạy được backend, web quản trị, app hiện trường trên điện thoại và bộ test.
Lệnh viết cho macOS/Linux; chỗ nào Windows khác thì có thêm lệnh PowerShell.

## Mục lục

1. [Cài đặt cần có](#1-cài-đặt-cần-có)
2. [Lấy mã nguồn và cài phụ thuộc](#2-lấy-mã-nguồn-và-cài-phụ-thuộc)
3. [Tạo file `.env`](#3-tạo-file-env)
4. [Chạy backend bằng Docker](#4-chạy-backend-bằng-docker)
5. [Nạp dữ liệu mẫu](#5-nạp-dữ-liệu-mẫu)
6. [Chạy web quản trị](#6-chạy-web-quản-trị)
7. [Chạy app hiện trường trên điện thoại](#7-chạy-app-hiện-trường-trên-điện-thoại)
8. [Chạy test](#8-chạy-test)
9. [Dừng, khởi động lại, làm sạch dữ liệu](#9-dừng-khởi-động-lại-làm-sạch-dữ-liệu)
10. [Sự cố thường gặp](#10-sự-cố-thường-gặp)

## Sơ đồ khi chạy ở máy

| Thành phần      | Chạy bằng                 | Địa chỉ                                              |
| --------------- | ------------------------- | ---------------------------------------------------- |
| PostgreSQL 16   | Docker (`smartcattle-db`) | `localhost:5432`                                     |
| Redis 7         | Docker                    | `localhost:6379`                                     |
| Core API (Java) | Docker                    | `http://localhost:8080/api/v1`                       |
| AI service      | Docker                    | `http://localhost:8000`                              |
| Web trang trại  | Vite trên máy             | `http://localhost:5173`                              |
| Web Super Admin | Vite trên máy             | `http://admin.localhost:5173`                        |
| App hiện trường | Expo trên máy + Expo Go   | Metro `:8081`, quét QR bằng điện thoại               |
| Swagger Core    | Docker                    | `http://localhost:8080/api/v1/swagger-ui/index.html` |

Web và app chỉ gọi Core. Core gọi AI service để quét da. Core tự tạo bảng (Flyway) mỗi lần khởi động.

---

## 1. Cài đặt cần có

| Công cụ              | Phiên bản                                | Dùng để                                           |
| -------------------- | ---------------------------------------- | ------------------------------------------------- |
| Docker Desktop       | mới nhất                                 | Chạy Postgres, Redis, Core, AI service            |
| Node.js              | 20 trở lên (khuyên dùng 22)              | Web và app mobile                                 |
| pnpm                 | 12.3.4                                   | Quản lý gói cho cả monorepo                       |
| Git                  | bất kỳ                                   | Lấy mã nguồn                                      |
| Expo Go (điện thoại) | bản mới nhất trên App Store / Play Store | Mở app hiện trường (SDK 57)                       |
| Java 21 (JDK)        | 21                                       | Chỉ cần khi chạy test Core hoặc mở Core trong IDE |
| Python 3.12 + uv     | 3.12                                     | Chỉ cần khi chạy test AI service                  |

Cài pnpm đúng phiên bản qua Corepack (đi kèm Node):

```bash
corepack enable
corepack prepare pnpm@12.3.4 --activate
pnpm -v   # 12.3.4
```

Không cần cài Maven: Core có sẵn `mvnw`, và Docker tự build Core.

## 2. Lấy mã nguồn và cài phụ thuộc

```bash
git clone <url-repo> smart-cattle
cd smart-cattle
pnpm install
```

`pnpm install` ở gốc repo cài cho cả `apps/web-admin` và `apps/mobile-field`.

## 3. Tạo file `.env`

```bash
cp .env.example .env
```

```powershell
Copy-Item .env.example .env
```

Mở `.env` và điền ít nhất các biến sau. Đây là bí mật chỉ dùng ở máy mình; **không bao giờ commit `.env`**.

| Biến                            | Giá trị                                                                                                                                            |
| ------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------- |
| `POSTGRES_PASSWORD`             | mật khẩu tự đặt                                                                                                                                    |
| `REDIS_PASSWORD`                | mật khẩu tự đặt                                                                                                                                    |
| `JWT_SECRET`                    | chuỗi ngẫu nhiên dài (lệnh tạo ở dưới)                                                                                                             |
| `EMAIL_OUTBOX_ENCRYPTION_KEY`   | 32 byte ngẫu nhiên dạng base64 (lệnh tạo ở dưới); thiếu thì không gửi được email mời/xác minh                                                      |
| `EMAIL_OUTBOX_DELIVERY_ENABLED` | `false` khi phát triển: email chỉ nằm trong hàng đợi, không gửi thật                                                                               |
| `APP_AI_ENABLED`                | `true` nếu muốn quét da thật                                                                                                                       |
| `AI_SERVICE_TOKEN`              | chuỗi ngẫu nhiên; Compose đưa cùng một giá trị cho Core và AI service                                                                              |
| `CORS_ALLOWED_ORIGINS`          | giữ mặc định; chỉ thêm `http://localhost:8081` khi chạy app mobile trên trình duyệt (mục 7). Web quản trị đi qua proxy của Vite nên không cần CORS |

Tạo chuỗi ngẫu nhiên:

```bash
openssl rand -base64 48   # JWT_SECRET, AI_SERVICE_TOKEN
openssl rand -base64 32   # EMAIL_OUTBOX_ENCRYPTION_KEY
```

```powershell
[Convert]::ToBase64String((1..48 | ForEach-Object { Get-Random -Maximum 256 }))  # JWT_SECRET, AI_SERVICE_TOKEN
[Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))  # EMAIL_OUTBOX_ENCRYPTION_KEY
```

Muốn gửi email thật (mời nhân viên, quên mật khẩu) thì điền `MAIL_*` (Gmail App Password) và đặt
`EMAIL_OUTBOX_DELIVERY_ENABLED=true`. Khi đó **mọi email đều gửi thật**, nên chỉ dùng địa chỉ của mình khi thử.

Các biến R2 (`R2_*`) để trống vẫn chạy được; chỉ phần lưu ảnh lên Cloudflare R2 không hoạt động.

## 4. Chạy backend bằng Docker

Chạy từ gốc repo:

```bash
ATTACHMENTS_ENABLED=false ATTACHMENTS_WORKER_ENABLED=false \
docker compose --env-file .env \
  -f infrastructure/docker/docker-compose.dev.yml \
  -f infrastructure/docker/docker-compose.ai-candidate.yml \
  up -d --build core-service ai-service
```

```powershell
$env:ATTACHMENTS_ENABLED="false"; $env:ATTACHMENTS_WORKER_ENABLED="false"
docker compose --env-file .env `
  -f infrastructure/docker/docker-compose.dev.yml `
  -f infrastructure/docker/docker-compose.ai-candidate.yml `
  up -d --build core-service ai-service
```

- Lệnh này dựng Postgres, Redis, Core và AI service. Lần đầu build Core mất vài phút.
- File `docker-compose.ai-candidate.yml` chọn model quét da `1.1.0-candidate`. Bỏ dòng đó thì dùng model `1.0.0`.
- Hai biến `ATTACHMENTS_*=false` tắt tính năng đính kèm file. Tính năng này cần thêm ClamAV và bucket R2 riêng,
  khi phát triển không có, và nếu bật thiếu cấu hình thì Core không khởi động được.
- Gateway Nginx (cổng 80) không cần khi phát triển: web và app gọi thẳng Core ở cổng 8080.

Kiểm tra đã chạy xong:

```bash
docker compose -f infrastructure/docker/docker-compose.dev.yml ps
curl http://localhost:8080/api/v1/actuator/health/readiness   # {"status":"UP"}
curl http://localhost:8000/api/v1/ai/ready                     # 200 khi model và token sẵn sàng
```

Xem log khi có lỗi:

```bash
docker logs -f smartcattle-core
docker logs -f smartcattle-ai
```

## 5. Nạp dữ liệu mẫu

Chỉ nạp **sau khi Core đã khởi động xong lần đầu** (lúc đó Flyway đã tạo bảng). Các script chạy lại nhiều lần
vẫn an toàn. Nếu đổi `POSTGRES_USER`/`POSTGRES_DB` trong `.env` thì sửa `-U` và `-d` cho khớp.

```bash
for f in seed-dev.sql seed-dev-support.sql seed-dev-barns.sql; do
  docker cp infrastructure/postgres/$f smartcattle-db:/tmp/$f
  docker exec smartcattle-db psql -v ON_ERROR_STOP=1 -U smartcattle -d smartcattle_db -f /tmp/$f
  docker exec smartcattle-db rm /tmp/$f
done
```

```powershell
foreach ($f in 'seed-dev.sql','seed-dev-support.sql','seed-dev-barns.sql') {
  docker cp infrastructure/postgres/$f smartcattle-db:/tmp/$f
  docker exec smartcattle-db psql -v ON_ERROR_STOP=1 -U smartcattle -d smartcattle_db -f /tmp/$f
  docker exec smartcattle-db rm /tmp/$f
}
```

Phải nạp `seed-dev.sql` trước. Sau khi nạp xong, dữ liệu mẫu gồm:

- trang trại demo **Đồng Xanh** với 7 chuồng và 56 con bò;
- lịch cân hằng tuần, ca bệnh gần đây và việc chăm sóc hôm nay;
- 17 phiếu hỗ trợ ở đủ các trạng thái.

Tài khoản demo (mật khẩu chung `SmartCattleDev!2026`, **chỉ dùng ở máy phát triển**):

| Tên đăng nhập                  | Vai trò     | Đăng nhập ở                               |
| ------------------------------ | ----------- | ----------------------------------------- |
| `demo.admin`                   | Super Admin | `http://admin.localhost:5173`             |
| `demo.owner`                   | Chủ trại    | `http://localhost:5173`                   |
| `demo.worker1`, `demo.worker2` | Nhân viên   | (xem mục 7 để có tài khoản đăng nhập app) |

## 6. Chạy web quản trị

```bash
pnpm dev:web
```

- Cổng trang trại: `http://localhost:5173`, đăng nhập `demo.owner`.
- Cổng Super Admin: `http://admin.localhost:5173`, đăng nhập `demo.admin`. Web chọn cổng theo tên miền
  (`admin.*`), và trình duyệt tự hiểu `admin.localhost` là máy mình, không cần sửa file hosts.

Vite chuyển mọi request `/api` sang Core ở `http://localhost:8080`, nên web không cần cấu hình gì thêm.

## 7. Chạy app hiện trường trên điện thoại

Điện thoại và máy tính phải **cùng một mạng Wi-Fi**.

**Bước 1. Trỏ app tới Core qua IP mạng LAN của máy tính.** Điện thoại không hiểu `localhost`.

```bash
ipconfig getifaddr en0        # macOS, ví dụ 192.168.1.20
```

```powershell
ipconfig                      # Windows: dòng IPv4 Address của card Wi-Fi
```

Tạo file `apps/mobile-field/.env.local`:

```bash
EXPO_PUBLIC_API_URL=http://192.168.1.20:8080/api/v1
```

**Bước 2. Chạy Metro:**

```bash
pnpm dev:mobile
# hoặc xóa cache khi app hiển thị bản cũ:
pnpm --filter mobile-field start --clear
```

**Bước 3. Mở app:**

- iPhone: quét QR trong terminal bằng app Camera, rồi mở bằng **Expo Go**.
- Android: mở **Expo Go**, chọn "Scan QR code".

Expo Go trên store chỉ chạy được Expo SDK mới nhất, và dự án đang ở SDK 57.

**Bước 4. Có tài khoản nhân viên.** App đăng nhập bằng **số điện thoại + mật khẩu**, nên cần tạo nhân viên trên web trước:

1. Vào web bằng `demo.owner`, mở **Nhân viên**, bấm **Thêm nhân viên** và nhập họ tên, số điện thoại.
2. Ở dòng nhân viên vừa tạo, chọn **Mã kích hoạt**. Web hiện mã và mã QR.
3. Trên app, ở màn đăng nhập bấm **Lần đầu? Kích hoạt bằng mã**, quét QR hoặc gõ mã, rồi đặt mật khẩu.
4. Từ lần sau, đăng nhập bằng số điện thoại và mật khẩu đó.

Nếu chọn mời qua email thay vì mã kích hoạt, nhân viên đặt mật khẩu trên trang web trong email. Cách này cần cấu hình email ở mục 3.

**Quét da bằng AI:** đăng nhập app, bấm tab **Quét da**, chọn bò, rồi chụp ảnh hoặc chọn ảnh có sẵn.

- Cần `APP_AI_ENABLED=true` và `AI_SERVICE_TOKEN` trong `.env`.
- Mỗi lần gửi ảnh tính một lượt quét vào hạn mức AI của trại.

**Chạy app trên trình duyệt** (tiện để thử nhanh): trong terminal Metro bấm `w`, app mở ở `http://localhost:8081`.
Cần thêm `http://localhost:8081` vào `CORS_ALLOWED_ORIGINS` rồi khởi động lại Core, và đặt
`EXPO_PUBLIC_API_URL=http://localhost:8080/api/v1`.

**Bản development (khi Expo Go không đủ):** deep link `smartcattle://` hoặc thư viện native riêng cần build bản dev:
`npx expo run:android` (cần Android Studio) hoặc `npx expo run:ios` (cần Xcode, chỉ trên macOS).

## 8. Chạy test

### Web và mobile

```bash
pnpm check:all     # ESLint, TypeScript, Prettier, build web
pnpm typecheck:mobile && pnpm lint:mobile
```

### Core (Java)

Test của Core chạy trên một **Postgres riêng cho test ở cổng 55432**, để không đụng dữ liệu phát triển.
Redis dùng chung container dev, nhưng test dùng database Redis số 15.

Tạo Postgres test (một lần; user/mật khẩu giống `POSTGRES_USER`/`POSTGRES_PASSWORD` trong `.env`):

```bash
docker run -d --name smartcattle-test-pg -p 127.0.0.1:55432:5432 \
  -e POSTGRES_DB=smartcattle_test -e POSTGRES_USER=smartcattle -e POSTGRES_PASSWORD=<POSTGRES_PASSWORD> \
  postgres:16.15-alpine3.24
```

Chạy test. Lệnh dưới nạp `.env` vào shell, bỏ qua dòng `CORE_JAVA_OPTS` (có dấu cách, làm shell báo lỗi), rồi trỏ datasource sang DB test:

```bash
cd services/core-service
set -a; source <(grep -v -e '^#' -e '^CORE_JAVA_OPTS' ../../.env); set +a
export APP_AI_ENABLED=false
export SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:55432/smartcattle_test
export SPRING_DATASOURCE_USERNAME=$POSTGRES_USER SPRING_DATASOURCE_PASSWORD=$POSTGRES_PASSWORD
export OVERRIDE_SPRING_DATASOURCE_URL=$SPRING_DATASOURCE_URL
export OVERRIDE_SPRING_DATASOURCE_USERNAME=$POSTGRES_USER OVERRIDE_SPRING_DATASOURCE_PASSWORD=$POSTGRES_PASSWORD
./mvnw test                                   # toàn bộ
./mvnw test -Dtest='Support*Test' -Dsurefire.failIfNoSpecifiedTests=false   # một nhóm
```

```powershell
cd services/core-service
Get-Content ..\..\.env | Where-Object { $_ -match '^[A-Z0-9_]+=' -and $_ -notmatch '^CORE_JAVA_OPTS' } |
  ForEach-Object { $k, $v = $_ -split '=', 2; Set-Item "env:$k" $v.Trim('"') }
$env:APP_AI_ENABLED = "false"
$env:SPRING_DATASOURCE_URL = "jdbc:postgresql://localhost:55432/smartcattle_test"
$env:SPRING_DATASOURCE_USERNAME = $env:POSTGRES_USER; $env:SPRING_DATASOURCE_PASSWORD = $env:POSTGRES_PASSWORD
$env:OVERRIDE_SPRING_DATASOURCE_URL = $env:SPRING_DATASOURCE_URL
$env:OVERRIDE_SPRING_DATASOURCE_USERNAME = $env:POSTGRES_USER; $env:OVERRIDE_SPRING_DATASOURCE_PASSWORD = $env:POSTGRES_PASSWORD
.\mvnw.cmd test
```

Kết quả nằm trong `target/surefire-reports/`. Ba điểm cần biết:

- Khoảng 21 lớp test về đính kèm và xác minh tiêm phòng dùng schema riêng `attachment_a1_verify`. Chạy riêng chúng với
  `-Dspring.flyway.default-schema=attachment_a1_verify -Dspring.jpa.properties.hibernate.default_schema=attachment_a1_verify -Dspring.datasource.hikari.schema=attachment_a1_verify`,
  và export thêm `SPRING_FLYWAY_DEFAULT_SCHEMA`, `SPRING_JPA_PROPERTIES_HIBERNATE_DEFAULT_SCHEMA`,
  `SPRING_DATASOURCE_HIKARI_SCHEMA` cùng giá trị đó (test crash-recovery chạy một JVM con chỉ đọc biến môi trường).
- `AttachmentParserProcessTest.childReceivesNoApplicationEnvironment` luôn lỗi trên macOS: hệ điều hành tự thêm biến môi trường cho tiến trình con. Trên Windows/Linux test này qua.
- Sau khi đổi tên hoặc xóa migration, chạy `./mvnw clean test`. Thư mục `target/` cũ còn giữ file cũ, Flyway sẽ báo trùng version.

### AI service (Python)

```bash
cd services/ai-service
uv sync
uv run python -m unittest discover -s tests -v
```

## 9. Dừng, khởi động lại, làm sạch dữ liệu

```bash
# Dừng backend (giữ dữ liệu)
docker compose --env-file .env -f infrastructure/docker/docker-compose.dev.yml stop

# Build lại Core sau khi sửa code Java
ATTACHMENTS_ENABLED=false ATTACHMENTS_WORKER_ENABLED=false \
docker compose --env-file .env -f infrastructure/docker/docker-compose.dev.yml \
  -f infrastructure/docker/docker-compose.ai-candidate.yml up -d --build core-service

# Xóa sạch DB rồi làm lại từ đầu (mất hết dữ liệu dev)
docker compose --env-file .env -f infrastructure/docker/docker-compose.dev.yml down -v
```

Sau `down -v`, chạy lại mục 4 rồi mục 5.

Khi pull code mới có thêm migration, chỉ cần build lại Core: Flyway tự chạy migration mới.
**Không sửa hoặc xóa migration đã chạy** (`services/core-service/src/main/resources/db/migration`). Cần đổi gì thì viết migration mới.

## 10. Sự cố thường gặp

| Hiện tượng                                             | Cách xử lý                                                                                                                                                                                                                                       |
| ------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `port is already allocated` ở 5432, 6379, 8080 hoặc 80 | Một dự án khác đang giữ cổng. Dừng nó, hoặc đổi `POSTGRES_PORT`/`REDIS_PORT` trong `.env`.                                                                                                                                                       |
| Core khởi động rồi tắt ngay                            | Xem `docker logs smartcattle-core`. Thường do thiếu biến bắt buộc trong `.env`, hoặc quên tắt `ATTACHMENTS_*`.                                                                                                                                   |
| Flyway báo `Validate failed`                           | DB còn lịch sử migration cũ. Làm sạch DB theo mục 9.                                                                                                                                                                                             |
| Web đăng nhập báo lỗi mạng                             | Kiểm tra Core: `curl http://localhost:8080/api/v1/actuator/health/readiness`.                                                                                                                                                                    |
| Expo Go báo "incompatible SDK"                         | Cập nhật Expo Go lên bản mới nhất trên store.                                                                                                                                                                                                    |
| Điện thoại không mở được app (quay mãi)                | Phải cùng Wi-Fi với máy tính. Trên Windows, cho phép Node.js qua Windows Defender Firewall (cổng 8081). Có thể thử `npx expo start --tunnel`.                                                                                                    |
| App báo "Không kết nối được máy chủ"                   | `EXPO_PUBLIC_API_URL` phải là IP LAN (không phải `localhost`). Mở `http://<IP>:8080/api/v1/actuator/health` bằng trình duyệt trên điện thoại; nếu không vào được thì mở cổng 8080 trên firewall. Sửa `.env.local` xong phải khởi động lại Metro. |
| App vẫn hiển thị giao diện cũ sau khi pull             | Trong Expo Go mở menu dev (lắc máy) và chọn **Reload**. Nếu vẫn cũ, chạy `pnpm --filter mobile-field start --clear`.                                                                                                                             |
| Quét da báo máy chủ AI bận hoặc tạm dừng               | Kiểm tra `curl http://localhost:8000/api/v1/ai/ready`. Cần `APP_AI_ENABLED=true` và `AI_SERVICE_TOKEN` giống nhau cho cả hai service (Compose tự lo nếu đặt trong `.env`).                                                                       |
| Quét da báo hết lượt                                   | Hạn mức AI của trại đã dùng hết. Đợi một chút hoặc đổi gói cước của trại trong cổng Super Admin.                                                                                                                                                 |
