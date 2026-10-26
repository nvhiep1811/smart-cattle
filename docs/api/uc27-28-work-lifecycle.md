# UC27/28 — Giao việc và cập nhật tiến độ (backend)

Base path `/api/v1`. Tất cả response dùng `ApiResponse`; command HTTP cần bearer token, `X-Farm-Id` và `Idempotency-Key`. Chủ trang trại xem toàn bộ việc trong farm và tạo/sửa/giao lại/hủy việc độc lập; nhân viên chỉ xem và cập nhật việc đang giao cho mình. SUPER_ADMIN không có quyền nghiệp vụ này.

`GET /work-tasks` giữ `page`, `size`; thêm `status`, `sourceType`, `assignedMembershipId`, `from`, `to` (hai mốc `scheduledAt` inclusive). `GET /work-tasks/{id}` trả cùng DTO. `sourceType` là `STANDALONE`, `FEEDING`, `CARE`, `VACCINATION`. `status` thêm `IN_PROGRESS` bên cạnh `PLANNED`, `COMPLETED`, `CANCELLED`. `version` là số nguyên không âm; `progressPercent` từ 0 đến 100. Việc từ lịch có thể không có `title`, `description`, `dueAt`, `priority`, `result`.

| Method/path | Quyền | JSON body |
|---|---|---|
| `POST /work-tasks` | Owner | `title`, `description?`, `scheduledAt`, `busyUntil`, `dueAt`, `priority`, `assignedMembershipId` |
| `PATCH /work-tasks/{id}` | Owner, chỉ STANDALONE chưa terminal | `expectedVersion`, các trường trên cần sửa |
| `POST /work-tasks/{id}/start` | Owner hoặc assignee | `expectedVersion` |
| `PATCH /work-tasks/{id}/progress` | Owner hoặc assignee | `expectedVersion`, `progressPercent` (0–99), `progressNote` |
| `POST /work-tasks/{id}/complete` | Owner hoặc assignee, chỉ STANDALONE | `expectedVersion`, `result` |
| `POST /work-tasks/{id}/cancel` | Owner, chỉ STANDALONE | `expectedVersion`, `reason` |

Ví dụ tạo: `{"title":"Kiểm tra hàng rào","scheduledAt":"2090-01-02T08:00:00","busyUntil":"2090-01-02T08:30:00","dueAt":"2090-01-02T17:00:00","priority":"NORMAL","assignedMembershipId":"<membership-uuid>"}`. Khoảng bận `[scheduledAt,busyUntil)` khác deadline `dueAt`. Các mốc là local business date-time, không có offset. `priority`: LOW/NORMAL/HIGH/URGENT. PATCH bỏ trường nghĩa là giữ nguyên; riêng `description:null` nghĩa là xóa mô tả. Không gửi `sourceType`, farm/actor ID, trạng thái hay version mới tùy ý.

Đọc [bàn giao chống trùng](work-assignment-occupancy-handoff.md) cho source duration/version, availability, sửa lịch cũ, group/split, typed409 và task timing states. Online GET/list có cảnh báo `deadlineOverdue`/`executionOverrun` được tính lúc đọc; Sync chỉ chứa planned facts, không lưu cờ động. Làm trễ không cấm ghi actual hợp lệ. Không đoán dữ liệu cũ hoặc dùng allowParallel để bỏ kiểm tra.

Luồng việc độc lập: `PLANNED → IN_PROGRESS → COMPLETED`; owner có thể hủy khi chưa terminal. Progress không được giảm. Giao lại reset về `PLANNED`, 0%, xóa ghi chú/mốc bắt đầu; các sửa khác giữ tiến độ. Việc từ lịch có thể Start/Progress nhưng chỉ hoàn thành bằng API ghi nhận cho ăn/chăm sóc/tiêm phòng; không gọi `/complete` để tự tạo actual record. Lịch nguồn có thể hủy/reopen theo quy tắc nghiệp vụ hiện có.

Không thể vừa đổi người nhận/thời điểm vừa giữ một task nguồn ở trạng thái COMPLETED hoặc chuyển nó sang CANCELLED trong cùng thao tác: lịch sử thực hiện phải giữ đúng người và thời điểm. Nếu lịch tiêm có thêm target chưa xong, luồng nghiệp vụ có thể mở task về PLANNED trước khi phân công lượt mới.

Mỗi thay đổi row tăng `version` đúng một lần; no-op và version cũ trả `409`, payload sai `400`, task không hiện diện trong quyền xem trả `404`. Retry cùng Idempotency-Key và payload trả kết quả trước đó mà không ghi trùng. Sau `409`, FE lấy lại task rồi yêu cầu người dùng quyết định; không tự ghi đè. `POST /work-tasks/materialize` vẫn chỉ tạo việc từ lịch trong window, không tạo STANDALONE.

Offline: snapshot và change-log mới có các trường lifecycle. Sync push nhận `WORK_TASK_START`, `WORK_TASK_PROGRESS`, `WORK_TASK_COMPLETE`; `entityId` là task ID, payload giống HTTP (không cần Idempotency-Key), receipt keyed theo device+operationId. Xếp hàng đúng thứ tự; chỉ nâng `expectedVersion` cho lệnh kế sau khi lệnh trước là `APPLIED` hoặc `REPLAYED`. Batch HTTP 200 vẫn có thể chứa `CONFLICT`/`REJECTED` từng operation: dừng chuỗi phụ thuộc và refetch. Worker bị giao lại không được xem task hoặc replay receipt cũ. Event lịch sử thiếu `version` không được tự coi là 0; bootstrap/refetch trước khi ghi. Cần kiểm thử thực tế mobile SQLite, mất mạng, restart và hai thiết bị trong giai đoạn FE.

Thông báo: assignee nhận WORK khi tạo/giao lại; owner nhận WORK khi worker hoàn thành việc độc lập. Không thông báo mỗi lần tăng %. Nhắc lịch áp dụng `PLANNED` và `IN_PROGRESS`, vẫn theo cửa sổ/dedup hiện hành. Backend kiểm thử bằng PostgreSQL/Redis test; tích hợp UI/mobile, live push và tải đồng thời quy mô triển khai chưa được xác nhận bởi tài liệu này.
