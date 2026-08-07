# SmartCattle

SmartCattle là hệ thống quản lý trang trại chăn nuôi bò thịt, hỗ trợ quản lý vòng đời đàn bò từ khi nhập đàn, chăm sóc, theo dõi sức khỏe đến khi xuất bán.

Hệ thống ứng dụng xử lý ảnh và trí tuệ nhân tạo để hỗ trợ nhận dạng một số bệnh ngoài da ở bò.

## 1. Mục tiêu

- Quản lý thông tin cá thể bò.
- Quản lý chuồng trại và đàn bò.
- Theo dõi quá trình chăm sóc và cho ăn.
- Quản lý lịch tiêm phòng, khám bệnh và điều trị.
- Hỗ trợ nhận dạng bệnh ngoài da từ hình ảnh.
- Hỗ trợ nhân viên thao tác trên mobile trong điều kiện mất kết nối.
- Cung cấp dashboard và báo cáo cho chủ trại, quản lý.

## 2. Kiến trúc hệ thống

Dự án gồm các thành phần chính:

- `web-admin`: ứng dụng React dành cho chủ trại và quản lý.
- `mobile-field`: ứng dụng Expo dành cho nhân viên/trại viên.
- `core-service`: backend Spring Boot xử lý nghiệp vụ chính.
- `ai-service`: Python FastAPI xử lý ảnh và dự đoán bệnh.
- PostgreSQL: lưu dữ liệu nghiệp vụ.
- MinIO: lưu ảnh và các file đính kèm.
- Nginx: reverse proxy khi triển khai.

## 3. Công nghệ sử dụng

### Frontend

- React
- TypeScript
- Vite
- Expo
- React Native
- SQLite

### Backend

- Java
- Spring Boot
- Spring Security
- Spring Data JPA
- PostgreSQL

### AI Service

- Python
- FastAPI
- PyTorch hoặc TensorFlow
- OpenCV
- Pillow

### Hạ tầng

- Docker
- Docker Compose
- MinIO
- Nginx

## 4. Cấu trúc dự án

```text
smart-cattle/
├── apps/
│   ├── web-admin/
│   └── mobile-field/
├── services/
│   ├── core-service/
│   └── ai-service/
├── infrastructure/
│   ├── docker/
│   ├── minio/
│   ├── nginx/
│   └── postgres/
├── docs/
│   ├── api/
│   ├── architecture/
│   ├── database/
│   └── thesis/
├── .env.example
├── .gitignore
└── README.md
```

## 5. Yêu cầu môi trường

Cần cài đặt:

- Git
- Docker
- Docker Compose
- Node.js
- npm hoặc pnpm
- Java JDK
- Maven
- Python
- Expo CLI nếu phát triển mobile

## 6. Cài đặt

### Bước 1: Clone project

```bash
git clone <repository-url>
cd smart-cattle
```

### Bước 2: Tạo file môi trường

Linux/macOS:

```bash
cp .env.example .env
```

Windows PowerShell:

```powershell
Copy-Item .env.example .env
```

Mở file `.env` và điều chỉnh các giá trị cấu hình nếu cần.

### Bước 3: Khởi động các service bằng Docker Compose

```bash
docker compose -f infrastructure/docker/docker-compose.dev.yml up --build
```

### Bước 4: Dừng hệ thống

```bash
docker compose -f infrastructure/docker/docker-compose.dev.yml down
```

## 7. Các địa chỉ phát triển

| Thành phần         | Địa chỉ                    |
| ------------------ | -------------------------- |
| React Web          | http://localhost:5173      |
| Spring Boot API    | http://localhost:8080      |
| FastAPI AI Service | http://localhost:8000      |
| FastAPI Swagger    | http://localhost:8000/docs |
| MinIO API          | http://localhost:9000      |
| MinIO Console      | http://localhost:9001      |
| PostgreSQL         | localhost:5432             |

## 8. API chính dự kiến

```text
POST   /api/auth/login
GET    /api/cattle
POST   /api/cattle
GET    /api/cattle/{id}
PUT    /api/cattle/{id}
DELETE /api/cattle/{id}

POST   /api/health-records
GET    /api/health-records
POST   /api/ai/predictions

POST   /api/sync/push
GET    /api/sync/pull
```

## 9. Quy trình xử lý ảnh

```text
Mobile/Web
    ↓
Spring Boot Core Service
    ↓
MinIO lưu ảnh
    ↓
Python AI Service nhận yêu cầu
    ↓
AI trả kết quả dự đoán
    ↓
Spring Boot lưu kết quả
    ↓
Mobile/Web hiển thị kết quả
```

## 10. Offline-first trên mobile

Mobile app sử dụng SQLite để:

- Lưu dữ liệu bò cục bộ.
- Lưu lịch chăm sóc và khám bệnh.
- Lưu ảnh tạm khi thiết bị mất mạng.
- Đưa các thao tác chưa đồng bộ vào hàng đợi.
- Đồng bộ dữ liệu lên server khi có kết nối.

## 11. Lưu ý bảo mật

- Không commit file `.env` lên repository.
- Không sử dụng mật khẩu mặc định khi triển khai production.
- Thay đổi `JWT_SECRET` trước khi deploy.
- Thay đổi tài khoản MinIO mặc định.
- Giới hạn kích thước và định dạng file upload.
- Thiết lập backup định kỳ cho PostgreSQL và MinIO.

## 12. Trạng thái dự án

Dự án đang trong quá trình phát triển phục vụ đồ án tốt nghiệp.

## 13. Tác giả

- Họ tên: `Nguyễn Võ Hiệp - Lê Quang Huy`
- Email: `smart-cattle@company.vn`
- GVHD: `Nguyễn Vũ Lâm`
