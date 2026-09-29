# UC11 — Backend handoff for confirmed AI Agent actions

Trạng thái: backend action allowlist đã triển khai; action route vẫn mặc định tắt (`APP_AGENT_ACTIONS_ENABLED=false`). Đây là contract để FE tích hợp, không phải xác nhận E2E trên web/mobile hoặc bảo đảm mọi câu tự nhiên đều được Gemini hiểu đúng. Đọc schema chi tiết tại [OpenAPI Agent](openapi-agent-v1.yaml) và ranh giới tại [Phase 3A contract](phase3a-agent-contract.md).

## Luồng FE

Gửi JWT và `X-Farm-Id` của membership đang hoạt động cho mọi request. Tạo hội thoại bằng `POST /api/v1/agent/conversations`, rồi:

1. `POST /api/v1/agent/conversations/{conversationId}/action-drafts` với `{ "content": "..." }`. `data.kind=PROPOSAL` mới có `data.proposal`; `CLARIFICATION`/`UNSUPPORTED` không có hành động để xác nhận.
2. Hiển thị `proposal.toolName`, `targetResource`, toàn bộ `proposedChanges`, `expiresAt`. Không tự động xác nhận hoặc thực thi. Đừng suy diễn giá trị thiếu từ nội dung Gemini.
3. Khi chính người tạo đồng ý, gọi `POST /api/v1/agent/action-proposals/{proposalId}/confirm`; trạng thái lúc này là `CONFIRMED_PENDING_EXECUTION` và `NOT_EXECUTED`, chưa có bản ghi nghiệp vụ.
4. Gọi `POST /api/v1/agent/action-proposals/{proposalId}/execute`; chỉ khi `executionStatus=SUCCEEDED` và có `executionResult.resourceId` mới báo thành công. Có thể `GET /api/v1/agent/action-proposals/{proposalId}` để khôi phục trạng thái khi mạng chập chờn.

| Tool | Vai trò | Kết quả nghiệp vụ |
| --- | --- | --- |
| `care_schedule.create` | Chủ trang trại | Lịch chăm sóc |
| `work_task.create` | Chủ trang trại | Công việc/nhắc việc theo cơ chế sẵn có |
| `feeding_schedule.create` | Chủ trang trại | Lịch cho ăn |
| `vaccination_schedule.create` | Chủ trang trại | Lịch tiêm cho tối đa 20 bò được chọn rõ ràng |
| `sale_plan.create` | Chủ trang trại | Kế hoạch xuất bán; không tạo giao dịch bán/thanh toán |
| `care_record.create` | Thành viên theo phân công/quyền nghiệp vụ | Bản ghi chăm sóc thực tế |
| `feeding_log.create` | Thành viên theo phân công/quyền nghiệp vụ | Bản ghi cho ăn thực tế |
| `vaccination_record.create` | Thành viên theo phân công/quyền nghiệp vụ | Bản ghi tiêm phòng thực tế |

Các bản ghi thực tế đòi thời điểm và kết quả/số lượng/liều đã xảy ra, do người dùng cung cấp; không tự đánh dấu lịch hoàn tất. Kế hoạch xuất bán chỉ ước tính doanh thu khi có đủ cân nặng và đơn giá; không tự giả định. Core kiểm tra lại farm, quyền, phân công, trạng thái đối tượng ở các chặng; proposal chỉ thuộc người tạo và hết hạn sau 10 phút.

## Retry và lỗi

- Không tự retry `POST /action-drafts` hoặc route proposal có cấu trúc khi mất response: việc tạo proposal không có idempotency key từ client. Tin nhắn hội thoại không chứa `proposalId`, nên nếu chưa lưu ID thì không thể GET lại proposal chỉ từ hội thoại; cho người dùng quyết định gửi lại bản nháp, và tránh báo chắc rằng request trước chưa tạo proposal.
- `POST /execute` dùng idempotency key nội bộ `agent-proposal:{proposalId}`. Gọi lại sau thành công trả cùng resource; nhấn hai lần đồng thời không được tạo hai bản ghi.
- `409`: thường là hết hạn, quyết định xung đột hoặc đối tượng/phân công đã đổi. GET proposal và cho người dùng tạo bản nháp mới khi cần; không tự xác nhận lại.
- `403/404`: không đổi farm/người dùng để bypass. `429`: dừng gửi dồn. `503`: feature đang tắt hoặc provider/hạ tầng không sẵn sàng; tuyệt đối không hiển thị là đã thực thi. FE điều khiển bằng `code`/`kind`/trạng thái, không so sánh chuỗi `message`.
- Với lỗi planner/provider 503 ở nhánh đọc, Core cố lưu cặp tin nhắn có `kind=FAILURE` và nội dung chung sau khi kiểm tra lại quyền. Nếu DB không sẵn sàng, không có bảo đảm lưu; FE nên GET lại hội thoại trước khi hiển thị lịch sử, không suy đoán từ mã 503.

## Kiểm chứng khi tích hợp FE

- Chủ/nhân viên: đúng tool được thấy; nhân viên không tạo lịch hoặc sale plan; thành viên khác cùng farm không đọc/xác nhận proposal của người tạo.
- Hiển thị preview đầy đủ; confirm và execute là hai thao tác rõ ràng; xử lý từ chối, hết hạn, lỗi 503, bấm đúp và mất response rồi GET lại.
- Mobile offline: không queue một lệnh execute/confirm ngầm; chỉ gửi khi trực tuyến và có thao tác người dùng rõ ràng.
- Dùng Gemini/model và cấu hình triển khai thực để thử câu Việt/Anh đại diện; backend test mock planner không chứng minh độ hiểu ngôn ngữ của provider. Kiểm tra Gateway/JWT/CORS và trạng thái UI với dữ liệu thật riêng, không dùng dữ liệu production để test.
