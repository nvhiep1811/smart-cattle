# UC11 — Backend handoff for confirmed AI Agent actions

## Tên hội thoại AI (26/10/2026)

- Create/detail/list trả thêm `title` (plain text, tối đa 120 Unicode code point).
  Hội thoại chưa có tên trả nhãn theo `Accept-Language`: `vi` → `Cuộc trò chuyện`,
  `en` → `Conversation`; hỗ trợ mã vùng và thứ tự ưu tiên (ví dụ `en-US, vi;q=0.8`).
  Thiếu/sai header, chỉ có wildcard hoặc không có ngôn ngữ được hỗ trợ thì dùng tiếng Anh.
  FE gửi header khi tạo, xem chi tiết và lấy danh sách; đổi locale không ghi lại tên/`updatedAt`.
  Tên thật do người dùng đặt hoặc lấy từ prompt không bị dịch. Tên đã lưu trùng nhãn
  mặc định vẫn giữ nguyên vì không thể phân biệt an toàn với tên do người dùng đặt.
- Ranh giới i18n: tên class/field, enum và mã lỗi dùng tiếng Anh ổn định. FE dịch nhãn
  giao diện và thông báo theo `code`; FE gửi ngôn ngữ đang chọn trong app qua header,
  không dựa ngầm vào ngôn ngữ trình duyệt/OS. Với nhãn tiêu đề mặc định, BE trả bản
  hiển thị theo header; FE không tự dịch `title` hay so sánh với `Conversation`/
  `Cuộc trò chuyện` để đoán tên thật. Đây là lựa chọn giữ contract `title` không rỗng,
  không chuyển field sang nullable hoặc thêm field bắt FE đổi cách tích hợp.
  Email và nội dung do BE render vẫn có thể dịch theo locale người nhận/cấu hình riêng;
  thay đổi này không sửa locale mặc định toàn ứng dụng hay nội dung tư vấn AI.
  Bản bổ sung [Backend i18n](backend-i18n-handoff.md) áp dụng VI/EN cho phản hồi
  hệ thống mới của Agent/draft, thông báo và trang phê duyệt; lịch sử/replay giữ nguyên.
- Ghi nhận khi rà nguồn FE ngày 27/10: client HTTP chung của web/mobile chưa chủ động
  gắn `Accept-Language` theo lựa chọn trong app. FE cần bổ sung ở client dùng chung,
  giữ header khi retry/refresh và nạp lại danh sách/chi tiết khi đổi ngôn ngữ; đồng thời
  sinh lại type client từ OpenAPI mới. Lượt BE này không sửa file FE/generated.
- Lần đầu lưu tin USER sẽ tạo tên từ prompt đã chuẩn hóa; không gọi LLM, không
  sinh tên từ tool result hay câu trả lời AI và không backfill nội dung cũ.
  Prompt trống/không dùng được hoặc chứa dữ liệu nhạy cảm không tạo tên;
  DB giữ `NULL`, API vẫn trả nhãn hiển thị không rỗng theo locale.
- Đổi tên: `PATCH /api/v1/agent/conversations/{id}/title`, Bearer + `X-Farm-Id`,
  JSON `{"title":"Theo dõi đàn bò"}`. Trả `ApiResponse<ConversationSummary>`.
  Chỉ creator đúng trại còn quyền được đổi, kể cả Owner cũng không đổi hộ người khác.
  Không tiêu quota AI hoặc đòi capability khi đổi tên; các lần gửi tin sau giữ tên đã đổi.
- Tên trống/quá dài/chứa credential hoặc thông tin thanh toán nhận 400; không phải
  hội thoại của mình nhận 404; mất quyền nhận 403. Body tối đa 8 KiB, rate limit 20/phút.
- FE render tên như text, không HTML. Sau gửi tin, tải lại summary/detail để lấy
  tên tự sinh (`POST messages` vẫn trả Message như cũ). Sau đổi tên, dùng summary
  trả về và cập nhật thứ tự theo `updatedAt`.
- V124 thêm cột nullable/constraint. Bản sửa i18n không thêm migration hoặc sửa dữ liệu cũ.
  Khi rollback app cũ, giữ cột/dữ liệu tên; không sửa checksum migration đã chạy.

Tư vấn mới và tra cứu trực tiếp chuồng/đợt nuôi được mô tả riêng tại
[bàn giao grounded advice](uc11-grounded-advice-handoff.md). Lát cắt này không thêm action
và không biến lời giải thích của Gemini thành xác nhận thực thi nghiệp vụ.

Trạng thái: backend action allowlist đã triển khai; action route vẫn mặc định tắt (`APP_AGENT_ACTIONS_ENABLED=false`). Đây là contract để FE tích hợp, không phải xác nhận E2E trên web/mobile hoặc bảo đảm mọi câu tự nhiên đều được Gemini hiểu đúng. Đọc schema chi tiết tại [OpenAPI Agent](openapi-agent-v1.yaml) và ranh giới tại [Phase 3A contract](phase3a-agent-contract.md).

## Luồng FE

Gửi JWT và `X-Farm-Id` của membership đang hoạt động cho mọi request. Tạo hội thoại bằng `POST /api/v1/agent/conversations`, rồi:

1. `POST /api/v1/agent/conversations/{conversationId}/action-drafts` với `{ "content": "..." }` và `Idempotency-Key` dạng `YYYY-MM:<UUID>` (tháng UTC của server). `data.kind=PROPOSAL` mới có `data.proposal`; `CLARIFICATION`/`UNSUPPORTED` không có hành động để xác nhận.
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

## Danh sách cho sidebar và nhật ký (22/10/2026, cập nhật 25/10/2026)

Route chỉ đọc, cùng JWT + `X-Farm-Id`, phân trang `page` (từ 0) và `size` (1–50, mặc định 20), trả `data={items,page{page,size,totalElements,totalPages}}`. Thiết kế: [spec](../superpowers/specs/2026-10-22-agent-history-lists-design.md).

- Sidebar hội thoại dùng `GET /api/v1/agent/conversations` sẵn có của backend: `{id,farmId,createdAt,updatedAt,title}`, không có nội dung tin nhắn. Cách hiển thị tên theo locale được mô tả ở đầu tài liệu.
- `GET /api/v1/agent/action-proposals?conversationId=&status=`: proposal của người gọi tạo từ hội thoại của chính họ (không gồm proposal MCP), `createdAt` mới nhất trước, mỗi dòng `{proposal,createdAt,decidedAt}` với `proposal` đúng shape của GET một proposal. Tắt cùng action route (`503` khi `APP_AGENT_ACTIONS_ENABLED=false`). `FIELD_WORKER` chỉ thấy `care_record.create`, `feeding_log.create`, `vaccination_record.create`, `growth_record.create`. `status` lọc theo trạng thái đã chiếu: proposal PENDING quá `expiresAt` thuộc `EXPIRED`, không thuộc `PENDING`; giá trị khác bốn trạng thái trả `400`.
- Gợi ý FE: chấm "chờ duyệt" trên sidebar = `GET /agent/action-proposals?status=PENDING` rồi nhóm theo `proposal.conversationId`. Nhật ký hoạt động ghép tin nhắn (`kind`, `toolName`, `createdAt`) với `createdAt` / `decidedAt` / `executionResult.executedAt` của proposal. Lượt AI tháng đọc ở `GET /farms/{farmId}/subscription/entitlements` (`aiUsage.meters`), không có route riêng.

## Retry và lỗi

- `POST /messages` và `POST /action-drafts` bắt buộc `Idempotency-Key`; khi mất response, chỉ retry cùng key và nội dung gốc. Replay thành công trả cùng kết quả/ID và không suy luận hoặc trừ lượt lần nữa. Route tạo proposal có cấu trúc không thuộc cơ chế inference key này: không tự retry khi mất response.
- `409 AI_REQUEST_IN_PROGRESS` trả `data={operationId,deadline}` của chính người gọi và `Retry-After` 1–5 giây (CORS đã expose). Đây là thời gian chờ gợi ý, không bảo đảm hoàn tất hay quyền tạo request mới. Giữ key/payload kể cả qua tháng; không tự rekey pending/uncertain. Usage tháng nằm trong entitlement; poll `GET /farms/{farmId}/ai-requests/{operationId}` chỉ bằng chính người gọi. Xem [hướng dẫn usage/status](subscription-entitlements-handoff.md#usage-tháng-và-status-riêng-của-người-gọi); Task 7–8 vẫn chưa chốt bàn giao.
- `409 AI_USAGE_LIMIT_EXCEEDED` khác `429 TOO_MANY_REQUESTS`: hết pool tháng của farm khác throttling kỹ thuật. `AI_REQUEST_EXPIRED` không được tự gửi lại key mới; cần quyết định mới của người dùng. Missing/malformed key trả `400 INVALID_INPUT`; cùng key đổi input hoặc key tháng cũ chưa từng được admit trả `409 CONFLICT`.
- `POST /execute` dùng idempotency key nội bộ `agent-proposal:{proposalId}`. Gọi lại sau thành công trả cùng resource; nhấn hai lần đồng thời không được tạo hai bản ghi.
- `409`: thường là hết hạn, quyết định xung đột hoặc đối tượng/phân công đã đổi. GET proposal và cho người dùng tạo bản nháp mới khi cần; không tự xác nhận lại.
- `403/404`: không đổi farm/người dùng để bypass. `429`: dừng gửi dồn. `503`: feature đang tắt hoặc provider/hạ tầng không sẵn sàng; tuyệt đối không hiển thị là đã thực thi. FE điều khiển bằng `code`/`kind`/trạng thái, không so sánh chuỗi `message`.
- Với lỗi planner/provider 503 ở nhánh đọc, Core cố lưu cặp tin nhắn có `kind=FAILURE` và nội dung chung sau khi kiểm tra lại quyền. Nếu DB không sẵn sàng, không có bảo đảm lưu; FE nên GET lại hội thoại trước khi hiển thị lịch sử, không suy đoán từ mã 503.

## Kiểm chứng khi tích hợp FE

- Chủ/nhân viên: đúng tool được thấy; nhân viên không tạo lịch hoặc sale plan; thành viên khác cùng farm không đọc/xác nhận proposal của người tạo.
- Hiển thị preview đầy đủ; confirm và execute là hai thao tác rõ ràng; xử lý từ chối, hết hạn, lỗi 503, bấm đúp và mất response rồi GET lại.
- Mobile offline: không queue một lệnh execute/confirm ngầm; chỉ gửi khi trực tuyến và có thao tác người dùng rõ ràng.
- Dùng Gemini/model và cấu hình triển khai thực để thử câu Việt/Anh đại diện; backend test mock planner không chứng minh độ hiểu ngôn ngữ của provider. Kiểm tra Gateway/JWT/CORS và trạng thái UI với dữ liệu thật riêng, không dùng dữ liệu production để test.
