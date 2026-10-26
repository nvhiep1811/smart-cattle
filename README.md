# 🐄 SmartCattle - Hệ thống Quản lý Trang trại Chăn nuôi Bò thịt Ứng dụng Xử lý ảnh và AI

> **Đề tài Khóa luận Tốt nghiệp Đại học**  
> **Tên đề tài chính thức**: *Xây dựng hệ thống phần mềm quản lý trang trại chăn nuôi bò thịt ứng dụng xử lý ảnh và AI*  
> **Chuyên ngành**: Kỹ thuật Phần mềm — Khoa Công nghệ Thông tin  
> **Trường**: Đại học Công nghiệp TP. Hồ Chí Minh (IUH)  
> **Sinh viên thực hiện**:  
> 1. Nguyễn Võ Hiệp — MSSV: 22707701 (Lớp: DHKTPM18BTT)  
> 2. Lê Quang Huy — MSSV: 22711831 (Lớp: DHKTPM18BTT)  

---

## 📌 1. Giới thiệu Tổng quan

**SmartCattle** là hệ thống phần mềm quản lý trang trại chăn nuôi bò thịt đa nền tảng (Web Admin & Mobile Field App), tích hợp công nghệ Thị giác máy tính (Computer Vision) và Trí tuệ nhân tạo (AI) nhằm hỗ trợ theo dõi sức khỏe và sàng lọc ảnh da bò. Mô hình đang đóng gói chỉ phân loại hai nhãn `LSD` và `HEALTHY`; `HEALTHY` không khẳng định bò hoàn toàn khỏe mạnh, không loại trừ bệnh khác. Nấm da, ghẻ và vết thương chưa phải các lớp của mô hình hiện tại; kết quả không thay thế chẩn đoán thú y.

Hệ thống tiên phong áp dụng các chuẩn an ninh hiện đại bao gồm **Xác thực không mật khẩu FIDO2 / WebAuthn (Passkey)**, **Đăng nhập Sinh trắc học 1 chạm (Vân tay / Face ID)** trên thiết bị di động và **Redis Cache** cho Password Reset Token (TTL 15 phút), Passkey Challenge Session (TTL 5 phút) và Rate Limiting chống Brute-force.

---

## 🎯 2. Tính năng Cốt lõi Hệ thống

### 🌐 Ứng dụng Quản trị Web Admin (Chủ trại & Quản lý)
- **Bảng điều khiển Telemetry thời gian thực**: Thống kê quy mô đàn bò thịt, tổng quan tình trạng sức khỏe, chỉ số tăng trọng trung bình và phân bố chuồng trại.
- **Quản lý Vòng đời Bò thịt**: Quản lý lý lịch cá thể, nhật ký tiêm phòng/y tế, lịch chăm sóc và phối giống.
- **Báo cáo & Phân tích AI**: Tiếp nhận và phê duyệt kết quả chẩn đoán bệnh ngoài da từ ứng dụng di động.
- **Bộ chuyển đổi Giao diện (Theme Switcher)**: Hỗ trợ linh hoạt chế độ Light Mode, Dark Mode và System Theme với hệ thống Design Tokens 3 lớp.

### 📱 Ứng dụng Di động Trường quay Mobile Field (Kỹ thuật viên chuồng trại)
- **Đăng nhập Sinh trắc học 1 chạm**: Tự động liên kết tài khoản và mở khóa nhanh bằng Vân tay / Face ID qua `Expo Local Authentication`.
- **Chụp ảnh Chẩn đoán Bệnh Da Bò**: Tiếp nhận ảnh từ camera/thư viện, gửi tới AI Service và hiển thị kết quả chẩn đoán tức thì (Tên bệnh nghi ngờ, độ tin cậy %, mô hình lâm sàng và trạng thái sức khỏe).
- **Nhật ký Trường quay & Chế độ Offline**: Hỗ trợ lưu trữ cục bộ và đồng bộ dữ liệu an toàn về server trung tâm.

---

## 🛠️ 3. Công nghệ & Kiến trúc Sử dụng (Tech Stack)

### Frontend & Mobile
- **Web Admin**: React 19, Vite 6, TypeScript, Tailwind CSS v3.4.17 (Light/Dark/System Theme Switcher).
- **Mobile Field**: React Native 0.81.5, Expo SDK 54, NativeWind v4.1.23 (Tailwind CSS cho Native), Expo Router 6, Expo SecureStore, Expo Local Authentication.

### Core Backend & Security
- **Ngôn ngữ & Framework**: Java 21 LTS, Spring Boot 4.1.1 (theo `services/core-service/pom.xml`; Spring Data JPA và JDBC repository).
- **Security & Auth**: Spring Security 7.1.1 (Boot-managed, Stateless JWT), FIDO2 / WebAuthn Passkey.
- **Date/Time Standard**: Chuẩn hóa `java.time` (`Instant` UTC timestamps, `LocalDateTime`, `LocalDate`).
- **Database & Cache**: PostgreSQL 16.x (Relational DB), Redis 7.x (Token Blacklist Cache TTL < 1ms).

### AI & Computer Vision Service
- **Ngôn ngữ & Framework**: Python 3.12, FastAPI (phiên bản dependency được khóa trong `services/ai-service/uv.lock`).
- **Inference runtime**: ONNX Runtime CPU; mô hình EfficientNet-B0 đóng gói với hai nhãn `LSD` / `HEALTHY`. PyTorch/TorchVision phục vụ huấn luyện/export, không nằm trong runtime AI service.
- **Image Preprocessing & Quality**: Pillow + NumPy; resize/crop/normalize và quality checks hiện tại không dùng OpenCV. AI nhận multipart từ Core, không tự tải ảnh từ R2/S3.
- **AI Agent / Gemini**: Core gọi REST `generateContent` bằng Java `HttpClient`, dùng structured output/native function calling tùy adapter và bộ điều phối nghiệp vụ nội bộ; không dùng Google GenAI SDK hay LangChain/LangGraph.

### Hạ tầng & API Gateway
- **NGINX Reverse Proxy / Gateway**: Cân bằng tải, SSL/TLS Termination, Rate Limiting & Security Headers (`X-Client-Host`, `X-Client-Origin`).
- **Cloudflare R2 Object Storage**: Lưu trữ đám mây chuẩn S3-Compatible cho ảnh gốc và dữ liệu hình ảnh tổn thương da bò với chi phí băng thông $0 (Zero Egress Fee) và tích hợp Global CDN.
- **Docker Compose**: Containerization toàn bộ phân hệ dịch vụ hạ tầng.

---

## 📂 4. Cấu trúc Thư mục Monorepo

```text
smart-cattle/
├── apps/
│   ├── web-admin/              # Frontend Web Admin (React 19, Vite, Tailwind CSS v3)
│   └── mobile-field/           # Mobile Field App (React Native Expo SDK 54, NativeWind v4)
├── services/
│   ├── core-service/           # Backend Core (Spring Boot 4.1.1, Java 21, Security, Redis)
│   └── ai-service/             # AI Computer Vision Service (Python 3.12, FastAPI, ONNX Runtime)
├── infrastructure/
│   ├── docker/                 # File Docker Compose dev/prod
│   ├── nginx/                  # Cấu hình NGINX API Gateway
│   └── postgres/               # Script khởi tạo CSDL PostgreSQL 16
├── docs/                       # Tài liệu báo cáo & tài liệu kỹ thuật
│   └── thesis/                 # File Word & Markdown báo cáo Khóa luận tốt nghiệp
├── .prettierignore             # Cấu hình bỏ qua file tự sinh Expo CLI
├── package.json                # Monorepo configuration & scripts (pnpm check:all)
├── pnpm-lock.yaml              # Lockfile quản lý gói pnpm
└── README.md                   # Tài liệu hướng dẫn dự án chính thức
```

---

## 🚀 5. Lệnh Phát triển & Kiểm tra Pipeline (Development Scripts)

Dự án sử dụng **PNPM Monorepo** với bộ lệnh điều khiển tập trung:

> Hướng dẫn chạy đầy đủ từ máy trống (Docker backend, dữ liệu mẫu, web, app trên điện thoại, test): xem [HUONG-DAN-CHAY.md](HUONG-DAN-CHAY.md).

### 1. Khởi chạy Ứng dụng Web Admin
```bash
pnpm dev:web
# Truy cập tại: http://localhost:5173
```

### 2. Khởi chạy Ứng dụng Di động Mobile Field (Expo Go / Metro)
```bash
pnpm dev:mobile
# Xóa cache Metro nếu cần: pnpm --filter mobile-field start --clear
```

### 3. Kiểm tra Frontend Trước Commit
Chạy lệnh kiểm tra frontend 4 giai đoạn tự động (ESLint $\rightarrow$ TypeScript Strict $\rightarrow$ Prettier Format $\rightarrow$ Vite Build); lệnh này không kiểm tra backend, migration hay AI:
```bash
pnpm check:all
```

### 4. Định dạng Mã nguồn Tự động với Prettier
```bash
pnpm format         # Tự động sửa định dạng mã nguồn trên toàn bộ workspace
pnpm format:check   # Kiểm tra tính tuân thủ định dạng Prettier
```

### 5. Backend CI và kiểm tra lặp lại

Workflow [Backend gates](.github/workflows/backend-ci.yml) chạy trên PR, push `main` và manual dispatch: Core full suite (bao gồm migration, Redis và HTTP contract) + package; AI locked install + full suite + lean-runtime tests + wheel/sdist + Uvicorn smoke; Core-to-FastAPI contract; Dockerfile checks + cả hai image builds + smoke không có mạng ngoài. Không push image/deploy, không cần secret hoặc cấu hình production, không bật test provider thật.

```powershell
python -m unittest discover -s tools/ci/tests -v
python tools/ci/backend_gates.py all --dry-run  # Chỉ xem lệnh, không chạy DB/Docker
python tools/ci/backend_gates.py ai             # Python 3.12 + uv, không cần DB/provider
python tools/ci/backend_gates.py ml             # Test tooling/manifest/notebook offline, không train
python tools/ci/backend_gates.py mcp-ui         # Node 22+, không cài package JS
python tools/ci/backend_gates.py contract       # Java 21 + AI .venv; checkout sạch không có .env
```

Core full suite ghi fixture/migrate và chỉ được chạy với PostgreSQL **dùng một lần** tại `localhost:55432/smartcattle_test` (user `smartcattle_ci`, password fixture `ci-disposable-only`) cùng Redis riêng tại `localhost:16379`, database 15. CI tự cấp service containers, không dùng devDB/compose project. Sau khi tự chuẩn bị đúng các service test riêng, dùng checkout sạch không có `.env`: `python tools/ci/backend_gates.py core --isolated-services`. Core/contract gate kiểm tra tồn tại `.env` và từ chối trước Maven, không đọc/sửa/xóa file local; CI checkout mới không có file này. Không chạy Maven đồng thời trong cùng checkout; runner không `clean` hoặc sửa POM. Docker gate chỉ cho phép GitHub-hosted runner dùng một lần.

Runner không nạp `.env`, bỏ credential/config override kế thừa và tắt các live opt-in (Gemini, R2/scanner/gateway, vision provider, demo seed, workload/benchmark). AI/ML test dùng dependency group `test`; image runtime không cài nhóm này hoặc thư viện training. CI có job riêng cho ML tooling và MCP approval UI, không tải pretrained weights hay chạy training. Các test live vẫn cần phê duyệt và môi trường riêng; CI provider-free không chứng minh deployment hay tích hợp provider thật. Branch protection/required checks cần được thiết lập riêng trên GitHub.

---

## 🌐 6. Địa chỉ Các Dịch vụ Đầu cuối (Services Endpoint Table)

| Phân hệ / Dịch vụ | Địa chỉ phát triển (URL) | Mô tả ngắn |
|:---|:---|:---|
| **Web Admin App** | `http://localhost:5173` | Giao diện Quản trị Web cho Chủ trại |
| **Spring Boot Core API** | `http://localhost:8080/api/v1` | Server Backend xử lý nghiệp vụ chính |
| **FastAPI AI Service** | `http://localhost:8000` | Dịch vụ AI chẩn đoán bệnh da bò |
| **FastAPI Swagger Docs** | `http://localhost:8000/docs` | Tài liệu API tương tác AI Service |
| **PostgreSQL Database** | `localhost:5432` | CSDL Quan hệ PostgreSQL 16 |
| **Redis In-Memory DB** | `localhost:6379` | Bộ đệm Rate Limit & Session Token |
| **Cloudflare R2 Dashboard** | `https://dash.cloudflare.com` | Quản trị Object Storage & CDN Bucket |

---

## 🔒 7. Bảo mật & Quy chuẩn Phát triển

1. **Tuyệt đối không commit file `.env`**: Mọi thông tin nhạy cảm (`JWT_SECRET`, Mật khẩu CSDL, Chìa khóa Cloudflare R2) bắt buộc cấu hình qua biến môi trường.
2. **Tuân thủ Kiểm tra Pre-commit**: Chạy `pnpm check:all` cho frontend và các backend gate phù hợp ở trên trước khi push; frontend pass không chứng minh Core/migration/AI pass.
3. **Quy tắc Commit (Conventional Commits)**:
   - `feat(ui)`: Cập nhật tính năng giao diện mới.
   - `fix(mobile)`: Sửa lỗi phân hệ ứng dụng di động.
   - `chore(tooling)`: Cấu hình công cụ, script kiểm tra tự động.

---

## 📝 8. Thông tin Tác giả & Đăng ký Khóa luận

- **Tên đề tài**: *Xây dựng hệ thống phần mềm quản lý trang trại chăn nuôi bò thịt ứng dụng xử lý ảnh và AI*
- **Sinh viên thực hiện**: 
  1. **Nguyễn Võ Hiệp** — MSSV: `22707701` (Lớp: DHKTPM18BTT)
  2. **Lê Quang Huy** — MSSV: `22711831` (Lớp: DHKTPM18BTT)
- **Chuyên ngành**: Kỹ thuật Phần mềm
- **Trường**: Trường Đại học Công nghiệp TP. Hồ Chí Minh (IUH)
- **Năm thực hiện**: 2026

*Dự án được xây dựng phục vụ Khóa luận Tốt nghiệp Đại học.*
