# Phase 1C — Hướng dẫn tích hợp và dữ liệu demo

Cập nhật 05/10/2026: bổ sung sửa cân online có version/lý do/journal. Đọc [bàn giao correction UC08](growth-record-corrections-handoff.md); giữ contract tạo/list cân và Sync create cũ.

Phạm vi: chuồng nuôi, đợt nuôi, hồ sơ cá thể, nhập bò, chuyển chuồng, cân và lịch sử. Chức năng cho ăn/chăm sóc/tiêm phòng, tài chính, xuất bán và AI tiếp tục theo roadmap; không giả lập các chức năng đó bằng cách sửa trạng thái hồ sơ.

## Luồng UI cần bám theo

1. Đăng nhập, lấy trang trại từ `user.memberships` hoặc `GET /api/v1/farms`.
2. Gửi Bearer token và `X-Farm-Id` cho endpoint nghiệp vụ. Ẩn thao tác owner-only với nhân viên, nhưng backend vẫn kiểm tra độc lập.
3. Chủ trại tạo chuồng và đợt nuôi; tải hai danh sách này vào form nhập bò.
4. Gửi một `POST /api/v1/cattle` chứa đầy đủ hồ sơ và thông tin tiếp nhận. Giữ một `Idempotency-Key` cho một lần xác nhận; khi retry do mất phản hồi, giữ nguyên cả khóa và payload. Người dùng sửa payload phải tạo thao tác/khóa mới.
5. Chuyển chuồng dùng `/cattle/{id}/movements`; ghi cân dùng `/cattle/{id}/growth-records`. Không PATCH trạng thái vòng đời hoặc chuồng để thay các luồng này.
6. Làm mới hồ sơ/lịch sử sau khi máy chủ xác nhận. ADG chưa tính được hiển thị “Chưa đủ dữ liệu”, không hiển thị 0 kg/ngày.

`POST /cattle/{id}/intake` là đường dẫn dự kiến cũ, không còn là bước thứ hai của nhập bò. Các tên trường, enum và response cuối cùng xem [OpenAPI](openapi-core-v1.yaml).

### Chi tiết dễ nhầm khi làm form

- Form tạo bò gửi **một trong hai** `birthDate` hoặc `estimatedAgeMonths`, không gửi đồng thời cả hai. Tuổi ước tính là tuổi tại thời điểm nhập, không phải con số tự tăng được lưu lại mỗi ngày.
- Tạo chuồng/đợt nuôi có thể bỏ `status`, mặc định `ACTIVE`. Tên trùng trong cùng trang trại sẽ bị từ chối; không tự retry thao tác tạo catalog vì catalog chưa có receipt như các command cattle.
- Lần cân dùng `measuredAt`, không dùng tên dự kiến cũ `recordedAt`. `measuredAt` và `movedAt` là thời gian nghiệp vụ dạng `2026-09-09T08:30:00`, không thêm hậu tố UTC `Z`. Các mốc kiểm toán `createdAt`/`updatedAt` là UTC Instant.
- Response phân trang thống nhất `data.items` và `data.page` (`page`, `size`, `totalElements`, `totalPages`), trang đầu là 0 và `size` tối đa 50.
- ADG được tính lại khi đọc dữ liệu: thêm một lần cân lùi ngày có thể thay đổi ADG của lần cân kế tiếp. Sau khi ghi thành công, tải lại danh sách thay vì chỉ chèn thêm một dòng và giữ nguyên ADG cũ. Response phát lại theo Idempotency-Key là kết quả tại lần xử lý command ban đầu, không phải một lần đọc trạng thái mới.
- PATCH bỏ qua trường không gửi hoặc null; hiện chưa hỗ trợ xóa liên kết đợt nuôi bằng cách gửi null. Nếu cần bổ sung thao tác gỡ liên kết, phải chốt nghiệp vụ và API riêng trước khi UI cung cấp nút này.

## Fixture local, không nạp vào dữ liệu đang dùng

`Phase1CDemoSeedTest` được tắt trong build thông thường. Khi chủ động bật, fixture chỉ dùng schema `phase1c_demo`, Redis DB 14; không ghi vào schema `public`. Nó tạo một chủ trại, một nhân viên, hai chuồng, một đợt nuôi và ba cá thể có hồ sơ tiếp nhận.

Chỉ chạy lệnh dưới đây khi đã xác nhận kết nối PostgreSQL/Redis là môi trường local dành cho phát triển. Đặt biến `SMARTCATTLE_DEMO_PASSWORD` bằng mật khẩu local riêng (ít nhất 8 ký tự, tối đa 72 byte UTF-8); không commit mật khẩu vào repo.

```powershell
cd D:\KLTN\smart-cattle\services\core-service
mvn -Dtest=Phase1CDemoSeedTest -Dphase1c.demo=true -Dphase1c.demo.persist=true test
```

Fixture từ chối chạy nếu schema đã có người dùng; không xóa hoặc ghi đè dữ liệu cũ. Bỏ `-Dphase1c.demo.persist=true` để kiểm thử fixture và rollback, không giữ lại tài khoản. Nếu một bước thất bại, dữ liệu nghiệp vụ được rollback. Flyway có thể đã tạo schema và các bảng trước khi fixture chạy.

Tài khoản: `demo_owner` và `demo_worker`, dùng mật khẩu đã cung cấp qua môi trường. Không có mật khẩu mặc định. Việc tạo membership nhân viên trong fixture dùng SQL nội bộ vì API quản lý nhân viên thuộc phase khác; đây không phải endpoint công khai hay cơ chế onboarding mới.

Để UI dùng fixture, cần chạy **bản Core API mới** với cùng cấu hình schema `phase1c_demo` (Flyway, Hibernate và Hikari), Redis DB 14 và JWT secret local riêng. Không chỉ đổi `X-Farm-Id` để truy cập dữ liệu ở schema khác. Việc khởi chạy/cập nhật container được thực hiện riêng sau khi người dùng chấp thuận; build thành công không có nghĩa container hiện tại đã được nâng cấp.
