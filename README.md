# SmartCattle

Hệ thống quản lý trang trại bò thịt. Chủ trại quản lý đàn, chuồng, lịch công việc và duyệt báo cáo trên web. Nhân viên nhận việc, ghi số đo và chụp ảnh trên ứng dụng di động.

Đề tài khóa luận Kỹ thuật phần mềm, Khoa Công nghệ Thông tin, Đại học Công nghiệp TP. Hồ Chí Minh (IUH). Sinh viên: Nguyễn Võ Hiệp (22707701) và Lê Quang Huy (22711831).

## Chạy trên máy cá nhân

Cài Git, Docker Desktop chạy Linux containers (hoặc Docker Engine kèm Compose v2), Node theo [`.node-version`](.node-version) và pnpm theo trường `packageManager` trong [`package.json`](package.json). Bản này dùng Node 24.22.1 và pnpm 12.29.0. Nếu dùng Docker để build backend, không cần cài Java hay Python trên máy.

Lệnh dưới đây dùng PowerShell. Chạy từ thư mục gốc sau khi clone:

```powershell
git clone https://github.com/nvhiep1811/smart-cattle.git
cd smart-cattle
pnpm install --frozen-lockfile
Copy-Item .env.example .env
```

Nếu đã có `.env`, bỏ qua lệnh sao chép để không ghi đè cấu hình. Điền `POSTGRES_PASSWORD`, `REDIS_PASSWORD` và `JWT_SECRET` riêng cho máy dev, thay toàn bộ giá trị mẫu. Sinh `JWT_SECRET` ngẫu nhiên thay vì dùng mật khẩu tài khoản. Không đưa secret production vào môi trường dev hoặc các biến `VITE_*` / `EXPO_PUBLIC_*`.

### 1. Khởi động backend bằng Docker

```powershell
$compose = 'infrastructure/docker/docker-compose.dev.yml'
docker compose --env-file .env -f $compose up -d --build postgres redis core-service
docker compose --env-file .env -f $compose ps
Invoke-RestMethod http://localhost:8080/api/v1/actuator/health/readiness
```

Chờ Core báo `UP`. Lần đầu Core chạy Flyway trên PostgreSQL local. Nếu không lên, đọc `docker compose --env-file .env -f $compose logs --tail 100 core-service`. Không chạy `down -v` để chữa lỗi khởi động: lệnh đó xóa dữ liệu lưu trong volume. Nếu có cổng hoặc container trùng với một stack khác, xử lý xung đột trước khi chạy.

### 2. Mở web và chuẩn bị tài khoản demo

```powershell
pnpm dev:web
```

Mở [http://localhost:5173](http://localhost:5173). Vite chuyển `/api` tới Core ở cổng `8080`, không cần khởi động Gateway để chạy web dev. PostgreSQL mới không có tài khoản demo mặc định.

- Để tự tạo tài khoản chủ trại và trại trên DB mới, đặt `ACCOUNT_ONBOARDING_ENABLED=true`, `FARM_CREATION_ENABLED=true` và `APP_PUBLIC_WEB_ORIGIN=http://localhost:5173` trong `.env`. Cấu hình SMTP test, đặt `EMAIL_OUTBOX_DELIVERY_ENABLED=true` và cấp `EMAIL_OUTBOX_ENCRYPTION_KEY` riêng (Base64 của 32 byte ngẫu nhiên). Chạy lại lệnh Compose ở bước 1 để Core nhận cấu hình. Mở [trang đăng ký](http://localhost:5173/register), xác nhận email và tạo trại. Xem [cấu hình email](docs/api/core-email-module-handoff.md).
- Từ web chủ trại, tạo hoặc mời nhân viên trong mục Nhân viên và hoàn tất kích hoạt trước khi đăng nhập mobile. Nếu mời **tài khoản đã tồn tại**, bật riêng `FARM_EXISTING_WORKER_INVITATIONS_ENABLED=true`. [Luồng cấp tài khoản nhân viên và kích hoạt](docs/api/uc03-farm-workers.md).

### 3. Mở ứng dụng mobile

Tạo `apps/mobile-field/.env.local` từ [`apps/mobile-field/.env.example`](apps/mobile-field/.env.example). Đặt `EXPO_PUBLIC_API_URL` theo thiết bị, giữ đuôi `/api/v1`:

| Thiết bị | Giá trị |
| --- | --- |
| Android Emulator trên máy chạy Docker | `http://10.0.2.2:8080/api/v1` |
| iOS Simulator trên Mac chạy Docker | `http://localhost:8080/api/v1` |
| Điện thoại thật cùng mạng với máy chạy Docker | `http://<IP-LAN-của-máy>:8080/api/v1` |

Mặc định Docker chỉ mở các cổng dev trên máy cục bộ. Khi thử điện thoại thật trên mạng riêng tin cậy, đặt `DEV_CORE_BIND_IP` trong tệp env của Compose thành IP LAN cụ thể của máy, rồi tạo lại container `core-service`. Khi thử xong, bỏ biến này và tạo lại container để trở về localhost. Không mở cổng ra Internet hoặc dùng dữ liệu mẫu trên mạng dùng chung.

```powershell
pnpm dev:mobile
```

Mở app trong Expo Go tương thích với SDK của dự án (Expo SDK 58), quét QR của Metro trên thiết bị thật hoặc nhấn `a` để mở Android Emulator. iOS Simulator cần macOS và Xcode. Đăng nhập bằng tài khoản nhân viên. Nếu Expo mở được nhưng không đăng nhập được, kiểm tra điện thoại truy cập được Core qua LAN, rồi khởi động lại Metro sau khi đổi file env. Dùng build nội bộ cho các ca cần cấu hình native, như push notification. Không dùng Firebase hoặc Expo credential production cho bài demo local.

### Bật AI khi cần demo

- **Trợ lý AI:** Cấu hình `GEMINI_API_KEY` cùng công tắc và model tương ứng trong `.env.example`. Trợ lý đọc dữ liệu theo quyền tài khoản. Đề xuất ghi cần người dùng xác nhận; không cần mở PayOS hay MCP để chạy demo.
- **Sàng lọc ảnh:** Kiểm tra trọng số ONNX và metadata theo đường dẫn `AI_MODEL_PATH` / `AI_MODEL_METADATA_PATH`. Đặt `APP_AI_ENABLED=true` và một `AI_SERVICE_TOKEN` dùng chung cho Core và Vision, rồi chạy:
  ```powershell
  docker compose --env-file .env -f $compose up -d --build vision-service core-service
  Invoke-RestMethod http://localhost:8000/api/v1/ai/ready
  ```
  Nếu thiếu tệp model, dùng artifact đúng phiên bản từ nhóm dự án. Luồng lưu ảnh còn cần cấu hình R2 riêng cho dev. Mô hình chỉ phân biệt `LSD` và `HEALTHY`; kết quả sàng lọc không thay thế chẩn đoán thú y.

## Thư mục và kiểm tra

- `apps/web-admin`: web React/Vite. `apps/mobile-field`: app React Native/Expo.
- `services/core-service`: API Spring Boot/Java 21, Flyway, PostgreSQL và Redis. `services/vision-service`: FastAPI, ONNX Runtime.
- `infrastructure/docker`: Compose dev/prod. `docs/api`: hợp đồng API. `docs/operations`: quy trình triển khai, backup và vận hành.

```powershell
pnpm check:all
node --test apps/web-admin/tests/deployment.test.mjs
pnpm --filter mobile-field test
python -m unittest discover -s tools/ci/tests -v
```

`check:all` kiểm frontend, không thay cho [Backend gates](.github/workflows/backend-ci.yml). CI chạy các bộ kiểm Core, Flyway, Vision và image trong môi trường riêng, không cần gọi provider thật.

Khi làm xong, dừng stack bằng `docker compose --env-file .env -f $compose down`. Lệnh này giữ lại volume để mở lại demo. Với staging hoặc production, dùng [runbook CI/CD](docs/operations/production-cd-runbook.md), không dùng file env hay Compose dev.
