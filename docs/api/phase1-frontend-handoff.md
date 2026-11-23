# Phase 1 — Hướng dẫn bàn giao cho Web/Mobile

Tài liệu này là điểm vào cho FE khi tích hợp các chức năng đã xây dựng trong Phase 1. OpenAPI và ghi chú theo từng lát cắt mới là nguồn chính xác cho request/response; trang này chỉ gom phạm vi, cách kết nối và các lưu ý dễ gây lỗi.

## Cập nhật auth/onboarding

[Module email hiện hành](core-email-module-handoff.md) thay thế luồng đăng ký cũ trả session ngay: đăng ký trang trại trả 202, xác minh email mới cấp session; nhân viên nhận lời mời và tự chọn mật khẩu. Response không còn `mustChangePassword` hay role tài khoản legacy. Fixture test/demo không thay thế các endpoint thật trong OpenAPI.

## Phạm vi đã có

- Xác thực, thông tin người dùng/trang trại, quản lý chuồng, đợt nuôi và vòng đời cá thể bò: [OpenAPI Core](openapi-core-v1.yaml), [hướng dẫn Phase 1C và fixture demo](phase1c-frontend-handoff.md).
- Cho ăn, chăm sóc và công việc: [Operations contract](phase1d-operations-contract.md), [OpenAPI Operations](openapi-operations-v1.json).
- Hồ sơ sức khỏe, thuốc và tiêm phòng: [Health/Vaccination contract](phase1d-health-vaccination-contract.md), [OpenAPI Health](openapi-health-v1.json).
- Xác nhận dữ liệu thức ăn và FCR: [FCR contract](phase1d-fcr-contract.md), [OpenAPI FCR](openapi-fcr-v1.json).
- Ghi nhận chi phí: [Expense contract](phase1d-expense-contract.md); route và schema hiện hành được mô tả trong OpenAPI Core.
- Chẩn đoán sơ bộ qua ảnh: [UC10 preview/save/history](phase1e-uc10-preview-state.md), [Vision Service contract](phase1e-vision-foundation.md). Adapter Core gọi AI Service nội bộ; trình duyệt/thiết bị không gọi trực tiếp AI Service.

## Kết nối và quy tắc request

- Core trực tiếp: `http://localhost:8080/api/v1`; qua API Gateway dev: `http://localhost/api/v1`.
- Mobile trên thiết bị thật phải dùng địa chỉ IP máy chạy Gateway, không dùng `localhost`.
- API cần đăng nhập nhận `Authorization: Bearer <accessToken>`. API theo trang trại nhận thêm `X-Farm-Id`; header này chỉ chọn phạm vi, không cấp quyền.
- Quyền của `SUPER_ADMIN`, `FARM_OWNER` và `FIELD_WORKER` do backend quyết định. FE ẩn thao tác không phù hợp để hỗ trợ UX nhưng không thay thế kiểm tra quyền phía server.
- Dùng envelope `ApiResponse` (`code`, `message`, `data`) và quy ước phân trang/định dạng ngày giờ được nêu trong OpenAPI. Chỉ gửi `Idempotency-Key` ở các command mà contract yêu cầu; retry phải giữ nguyên key và payload.

## Lưu ý tích hợp UC10

FE tải ảnh lên Core qua `POST /api/v1/diagnoses/preview`. Chỉ sau khi người dùng xác nhận mới gọi `POST /api/v1/diagnoses/{previewId}/save`; lịch sử đã lưu đọc qua `GET /api/v1/diagnoses`. Không gửi service token từ FE. Kết quả `LSD`/`HEALTHY` là phân loại ảnh hỗ trợ sàng lọc sơ bộ, không phải chẩn đoán lâm sàng hay chỉ định điều trị.

## Trạng thái kiểm chứng

Các test backend và smoke test riêng của từng service không thay cho tích hợp thực tế Web/Mobile → Gateway → Core. Trước khi xem Phase 1 đã nghiệm thu ở phía FE, cần chạy smoke test theo role cho đăng nhập/chọn trang trại, các luồng đọc/ghi cần dùng và UC10 với model được cấu hình. Fixture demo Phase 1C chỉ chạy trong schema/Redis DB riêng theo hướng dẫn của nó; không nạp vào dữ liệu đang dùng.
