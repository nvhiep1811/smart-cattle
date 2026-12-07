# Phase 3A — AI Agent contract and implementation boundary

**Bổ sung 05/10/2026:** có `barn.list/get`, `production_batch.list/get` và nhánh
ADVICE sinh lời giải thích từ một snapshot đọc đã kiểm quyền. Đọc
[contract/handoff grounded advice](uc11-grounded-advice-handoff.md) cho dữ liệu mới,
fallback, quota, replay và quyền trên nguồn. Checkpoint cũ bên dưới không tự chứng minh
lát cắt mới đã qua full regression hay nghiệm thu FE/provider.

Trạng thái: 3A.1 đã triển khai backend chỉ đọc; 3A.2 đã triển khai proposal có cấu trúc; 3A.3 hiện hỗ trợ tám tool xác nhận qua bản nháp ngôn ngữ tự nhiên (xem mục 4). Kết quả 949 pass và smoke `gemini-3.6-flash` 6/6 bên dưới là bằng chứng của lượt ngày 27/09/2026, trước khi mở rộng tám tool; không được xem là kiểm chứng live cho chúng. Action route vẫn mặc định tắt; luồng FE và độ ổn định provider dài hạn chưa được chốt.

Tài liệu này là ranh giới kỹ thuật cho Phase 3A. BCKL.pdf là tài liệu tham khảo;
các quyết định sản phẩm đã duyệt, contract hiện hành và logic authorization trong
Core Service mới là cơ sở thiết kế. Mô hình ngôn ngữ không được
trở thành nguồn cấp quyền hoặc nguồn truy cập trực tiếp dữ liệu nghiệp vụ.

## 1. Nguyên tắc authorization

- Kết quả READ của Agent và MCP dùng chung danh sách trường đầu ra được phép.
  Các tool `cattle.get/list` không trả giá mua hoặc ghi chú nội bộ; kết quả mới
  được lọc trước khi lưu hội thoại. Khi đọc lịch sử hoặc replay, backend lọc lại
  snapshot cũ trước khi trả response, không thực thi lại tool hay sửa bản ghi gốc.
  Projection không thay thế kiểm quyền hiện tại trên farm và nguồn dữ liệu.

- Mọi yêu cầu AI Agent phải đi qua xác thực JWT hiện hành.
- Phạm vi farm được xác định từ membership đang hoạt động và `X-Farm-Id`; không lấy
  `users.role` hoặc claim `role` legacy để cấp quyền.
- `SUPER_ADMIN` là quyền quản trị nền tảng, không mặc nhiên được đọc hoặc thay đổi dữ
  liệu nghiệp vụ của mọi farm.
- `FARM_OWNER` và `FIELD_WORKER` chỉ được dùng tool trong phạm vi farm mà membership
  cho phép và theo policy của từng nghiệp vụ.
- Tool name, resource id, farm id và các tham số do LLM trả về đều là dữ liệu không tin
  cậy; server phải kiểm tra lại bằng allowlist, DTO validation và application policy.

## 2. Ranh giới tích hợp

Luồng xử lý hiện tại:

```text
User -> Agent API -> Intent/Tool Planner -> Allowlist + Tenant Policy
     -> Read Tool hoặc Action Preview
     -> Explicit Confirmation -> Existing Application Service
     -> Repository/Database -> Audit -> User Response
```

- External LLM chỉ hỗ trợ hiểu yêu cầu, tạo nội dung và đề xuất tool call có cấu trúc.
- LLM không được truy cập PostgreSQL, Redis, repository hoặc service nội bộ trực tiếp.
- Agent phải gọi lại application service hiện có thay vì tự viết SQL hoặc tự thay đổi
  entity.
- Khi LLM timeout, trả nội dung không hợp lệ hoặc không xác định được intent, hệ thống
  phải từ chối an toàn và không thay đổi dữ liệu.

## 3. Phạm vi tool Phase 3A

### 3.1. Read-only tools dự kiến và phạm vi đã mở

Đã mở `cattle.get`, `cattle.list`, `cattle.growth`; các lịch và bản ghi
`feeding.schedule`, `feeding.log`, `care.schedule`, `care.record`,
`vaccination.schedule`, `vaccination.record` (mỗi nhóm có `.list` và `.get`),
`work.list/get`, `notifications.list`, `health.record.list/get`,
`diagnosis.history`, `growth.report`, `fcr.summary`, `expense.list/get`,
`finance.summary`, `sale.plan.list/get`, `sale.transaction.list/get`,
`herd.report`, `health.report` và `feeding.report`.
Các nhóm tra cứu hiện có gồm:

- Tra cứu cá thể bò, lịch sử và trạng thái vòng đời.
- Tra cứu tăng trưởng, ADG, thức ăn và FCR theo phạm vi được phép.
  FCR READ/grounded ADVICE là chỉ số tác nghiệp owner/worker trong đúng trại; export,
  xác nhận completeness và báo cáo tài chính vẫn owner-only. Thiếu evidence giữ tỷ lệ null/lý do.
- Tra cứu lịch cho ăn, chăm sóc, tiêm phòng, công việc và thông báo.
- Tra cứu chi phí, doanh thu/ước tính và báo cáo tóm tắt.
- Tra cứu kết quả hỗ trợ chẩn đoán hình ảnh và lịch sử theo dõi.

Ba báo cáo UC12 được Agent gọi qua chính reporting service đã phân quyền:
`herd.report` là ảnh chụp hiện tại, không nhận khoảng ngày; nhóm chuồng và đợt nuôi
trả tối đa 10 nhóm mỗi loại, kèm cờ cho biết có bị giới hạn hay không.
`health.report` và `feeding.report` chỉ dành cho Chủ trang trại, bắt buộc `from`/`to`
theo `YYYY-MM-DD`, chịu giới hạn tối đa 366 ngày của reporting service và trả tối đa
10 bản ghi chi tiết. Projection của sức khỏe không gồm ghi chú nội bộ; projection cho
ăn không gồm đơn giá từng log hoặc ghi chú. Nhóm thức ăn tối đa 10 loại và có cờ
truncation; dùng màn hình Báo cáo để xem đầy đủ khi bị giới hạn. Báo cáo không suy luận
bệnh, hiệu quả khẩu phần hoặc dữ liệu không có trong nguồn.

Kết quả phải giữ nguyên giới hạn phân trang, lọc, field whitelist và quyền hiển thị của
API nghiệp vụ. AI Agent không được mở rộng dữ liệu chỉ vì người dùng hỏi bằng ngôn ngữ
tự nhiên.

Nhóm tool nghiệp vụ trả trang đầu tối đa 10 bản ghi, `.get` nhận UUID chính xác;
`notifications.list` có tùy chọn `unreadOnly` và không đánh dấu đã đọc.
`Message.kind=READ` đi kèm `sources` tối đa 10 tham chiếu; trường nội bộ/audit
và giá tiền từng lần cho ăn không nằm trong projection của Agent.

Quyền đọc được kiểm tra lại khi lưu kết quả, replay và mở lịch sử hội thoại,
bao gồm vai trò, phân công và sự tồn tại của từng nguồn đã lưu. Nếu quyền hoặc
nguồn không còn hợp lệ, API trả `403 FORBIDDEN`; FE không dùng nội dung cache để
thay cho kết quả bị từ chối. Replay không gọi lại provider, không chạy lại tool
và không tính thêm quota. Snapshot bò cũ được kiểm tra bằng ID trong payload đã
lưu, không cần cập nhật dữ liệu lịch sử.

### 3.2. Mutation tools có kiểm soát

Allowlist hiện hành chỉ tạo bốn loại lịch/công việc, kế hoạch xuất bán và ba loại bản ghi thực tế (mục 4). Không mở tool sửa/xóa, thanh toán hoặc giao dịch bán. Mỗi mutation phải theo chuỗi:

1. Phân tích yêu cầu và xác định tool trong allowlist.
2. Kiểm tra tenant, membership, quyền nghiệp vụ và trạng thái dữ liệu.
3. Tạo bản xem trước nêu rõ đối tượng, trường dữ liệu, giá trị mới và phạm vi ảnh hưởng.
4. Hiển thị bản xem trước cho người dùng.
5. Chỉ khi người dùng xác nhận rõ ràng, gọi application service với idempotency key.
6. Ghi audit kết quả thành công, bị từ chối, lỗi quyền hoặc lỗi thực thi.

Trong Phase 3A chưa mở mutation cho xuất bán, kết thúc nuôi, thanh toán, thay đổi quyền,
quản lý membership hoặc các thao tác có hậu quả không thể đảo ngược nếu chưa có contract
và policy riêng.

## 4. Contract API hiện tại

Chín endpoint đã triển khai: ba endpoint hội thoại/tra cứu, một endpoint draft,
bốn endpoint proposal và một endpoint execute. Sáu endpoint action (draft,
tạo/xem proposal, confirm, reject, execute) bị khóa mặc định (`APP_AGENT_ACTIONS_ENABLED=false`);
ba endpoint hội thoại/tra cứu không phụ thuộc cờ này.

```text
POST /api/v1/agent/conversations
GET  /api/v1/agent/conversations/{conversationId}
POST /api/v1/agent/conversations/{conversationId}/messages
POST /api/v1/agent/conversations/{conversationId}/action-drafts
POST /api/v1/agent/conversations/{conversationId}/action-proposals
GET  /api/v1/agent/action-proposals/{proposalId}
POST /api/v1/agent/action-proposals/{proposalId}/confirm
POST /api/v1/agent/action-proposals/{proposalId}/reject
POST /api/v1/agent/action-proposals/{proposalId}/execute
```

Response dùng `ApiResponse<T>` hiện hành (`success`, `code`, `message`, `data`). Một action proposal có:
`proposalId`, `conversationId`, `farmId`, `toolName`, `targetResource`, `proposedChanges`,
`confirmationStatus`, `expiresAt`, `executionStatus`, `auditReference`, `executionResult`
(nullable, chỉ có kết quả khi thành công). Lỗi dùng envelope lỗi chung,
không có trường lỗi riêng trong proposal. Không trả secret, token hoặc dữ liệu ngoài tenant scope.

Hai POST inference `/messages` và `/action-drafts` bắt buộc `Idempotency-Key` dạng
`YYYY-MM:<UUID>` theo tháng UTC của server. Retry giữ nguyên key và payload, kể cả
khi sang tháng mới; thành công được replay cùng resource, không gọi lại provider.
`409 AI_REQUEST_IN_PROGRESS` trả riêng `{operationId, deadline}` trong `data` và
`Retry-After` 1–5 giây, đọc được qua CORS. Không tự đổi key khi pending/uncertain.
Không áp dụng yêu cầu header inference này cho create/confirm/reject/execute proposal.
Usage tháng nằm trong entitlement của farm. Poll operation ở
`GET /farms/{farmId}/ai-requests/{operationId}` bằng chính người gọi; response chỉ có
trạng thái/reference, không chứa nội dung AI. Messages 20/phút và drafts 10/phút
kiểm tra cả IP và tài khoản; đổi IP/farm không reset cửa sổ tài khoản. Retry vẫn có
thể nhận 429 nhưng không tính thêm inference. Xem [hướng dẫn usage/status](subscription-entitlements-handoff.md#usage-tháng-và-status-riêng-của-người-gọi).
Phần quota tháng đang triển khai Task 7–8; chưa xem contract usage/status hoặc rollout
ENFORCE là đã bàn giao hoàn chỉnh.

Route proposal có cấu trúc của 3A.2 vẫn chỉ chấp nhận `care_schedule.create`;
route `/action-drafts` riêng mới phân tích ngôn ngữ tự nhiên cho tám tool. Proposal hết hạn sau 10 phút theo đồng hồ PostgreSQL;
confirm/reject xung đột hoặc quá hạn trả 409. `CONFIRMED_PENDING_EXECUTION` không đồng nghĩa
đã tạo lịch: `/confirm` giữ `NOT_EXECUTED`; chỉ `/execute` mới gọi CareService.
`/execute` không định nghĩa body hoặc idempotency key từ client. Server dùng `agent-proposal:{proposalId}`,
khóa proposal, kiểm tra lại quyền/đối tượng/assignee và deadline trước khi ghi kết quả;
deadline được kiểm tra thêm tại `beforeCommit` bằng đồng hồ PostgreSQL để rollback
nếu hết hạn trong lúc thực thi.
Gọi lặp sau thành công trả cùng resource ID; lỗi nghiệp vụ được ghi `EXEC_FAIL` với mã lỗi,
hết hạn được ghi `EXEC_EXPIRE` tối đa một lần. Nếu ghi audit lỗi sau rollback thất bại,
API vẫn trả lỗi gốc, không báo thành công giả.
`taskContent` trong preview được chuẩn hóa bằng `trim()` như CareService. Điều kiện hết hạn
được kiểm tra lại ngay trong câu lệnh đổi trạng thái; các sự kiện audit không bị xóa dây
chuyền khi proposal bị xóa ở cơ sở dữ liệu (migration V50).

`POST /action-drafts` nhận `{ "content": "..." }` (1–2000 ký tự) cho
thành viên trang trại đang hoạt động. Body có field lạ, kiểu dữ liệu sai hoặc
ký tự NUL bị từ chối. Response 201 chứa `data.kind` = `PROPOSAL`,
`CLARIFICATION` hoặc `UNSUPPORTED`, `data.message` và `data.proposal`.
Chỉ `PROPOSAL` mới có proposal; hai trường hợp còn lại lưu cặp tin nhắn
người dùng/assistant nhưng không tạo dữ liệu nghiệp vụ. Core kiểm tra lại quyền
sau cuộc gọi Gemini; từng tool chỉ nhận đối tượng, ngày giờ và giá trị có bằng
chứng trong câu gốc. Riêng đề xuất lịch chăm sóc cũ vẫn yêu cầu mã bò chính xác,
thời gian cụ thể và nội dung thường lệ không mang tính điều trị. Core lưu
proposal cùng hai tin nhắn trong một transaction. Gemini lỗi/timeout hoặc
trả kết quả không hợp lệ → HTTP 503; nếu DB còn hoạt động, Core chỉ lưu một trao
đổi lỗi chung, không lưu nội dung trả về thô của Gemini hay proposal.
Luồng FE: gửi `/action-drafts` → xem `proposal.proposedChanges` → người dùng bấm
xác nhận bằng `/confirm` → bấm thực hiện bằng `/execute`. Không tự gọi hai endpoint
sau khi draft, và không dùng `/messages` để tạo proposal.

UC11 hiện có các tool xác nhận: `care_schedule.create`, `work_task.create`,
`feeding_schedule.create`, `vaccination_schedule.create`, `sale_plan.create`
(chỉ Chủ trang trại), và `care_record.create`, `feeding_log.create`,
`vaccination_record.create` (thành viên trang trại theo quyền nghiệp vụ).
`sale_plan.create` chỉ lập kế hoạch, không tạo giao dịch bán hoặc thanh toán;
nếu thiếu cân nặng/đơn giá thì `data.message` báo chưa ước tính được doanh thu.
Ba tool bản ghi thực tế yêu cầu thời điểm đã qua và giá trị quan sát do người
dùng cung cấp rõ ràng; quyền phân công và trạng thái lịch/đối tượng được kiểm tra
lại khi xác nhận và khi thực thi. `proposal` luôn thuộc đúng người tạo; người
khác cùng trang trại không được xác nhận hoặc thực thi hộ. Các tool đều dùng
`agent-proposal:{proposalId}` làm idempotency key khi gọi service nghiệp vụ.

Hội thoại và tin nhắn đã có migration `V48__agent_read_conversations.sql`.
Khi hỏi tiếp, Core chỉ đưa tối đa bốn tin USER gần nhất (mỗi tin tối đa 300 ký tự)
của đúng hội thoại và farm vào planner; không đưa `tool_result`, thông tin đăng nhập
hoặc dữ liệu hội thoại khác vào Gemini. Core kiểm tra lại quyền sau khi planner trả
kết quả và trước khi lưu. Câu hỏi giống credential/thông tin thẻ hoặc tài khoản
thanh toán bị từ chối trước khi gọi Gemini; tin cũ khớp rào lọc này bị bỏ khỏi
ngữ cảnh gửi provider. Đây là rào lọc thận trọng, không phải hệ thống DLP đầy đủ.
Hội thoại trả tối đa 20 tin nhắn gần nhất,
giới hạn 100 tin nhắn và 30 KB dữ liệu cho mỗi kết quả tool. Smoke riêng với Gemini
thật đã đạt 6/6 ngày 27/09/2026 (mục 8.5); chưa thay thế E2E qua Gateway/UI.

## 5. Giới hạn nội dung sức khỏe và chẩn đoán

AI Agent chỉ cung cấp thông tin tham khảo dựa trên dữ liệu hệ thống hoặc thông tin người
dùng cung cấp. Agent không được tự đưa ra kết luận chẩn đoán lâm sàng, kê thuốc, đưa phác
đồ điều trị hoặc thay thế bác sĩ thú y. Kết quả mô-đun hình ảnh vẫn chỉ là hỗ trợ sơ bộ
với các nhãn đã được đánh giá trong đề tài.

## 6. Chia lát triển khai

- **3A.1 — Read-only boundary:** DTO, conversation request, intent result, tool registry,
  tenant policy và các tool tra cứu đầu tiên.
- **3A.2 — Preview/confirmation:** action proposal, trạng thái hết hạn, confirm/reject,
  idempotency và kiểm tra quyền lần cuối.
- **3A.3 — Controlled mutation:** gọi application service hiện có, transaction, audit và
  xử lý lỗi theo từng tool.
- **3A.4 — Resilience/security gate:** timeout/circuit breaker cho LLM, fallback an toàn,
  kiểm thử prompt/tool injection, cross-tenant, replay confirmation và audit completeness.

## 7. Điều kiện chấp nhận trước khi mở rộng phạm vi

- Không có tool call ngoài allowlist được thực thi.
- Không thể đọc chéo farm bằng `farmId`, resource id hoặc prompt được chế tạo.
- Không thể thay đổi dữ liệu nếu thiếu xác nhận hợp lệ hoặc proposal đã hết hạn.
- Xác nhận lặp lại không tạo mutation trùng.
- Mọi mutation đều đi qua application service, transaction và audit.
- LLM không có đường gọi trực tiếp tới database/repository.
- Lỗi hoặc timeout của LLM không làm hệ thống thay đổi dữ liệu ngoài ý muốn.
- Các response sức khỏe/chẩn đoán vẫn thể hiện đúng tính chất tham khảo.

## 8. Gate resilience/security 3A.4 — kiểm chứng ngày 26/09/2026

- Cả hai planner có connect timeout 3 giây và deadline 10 giây cho toàn bộ HTTP
  response, kể cả khi provider đã gửi header nhưng body chưa hoàn tất. Hết hạn hoặc
  bị ngắt sẽ hủy HTTP future, trả lỗi `SERVICE_UNAVAILABLE`; không tự retry.
- Giới hạn body ngay khi nhận: 64 KiB cho read-only, 32 KiB cho action draft.
  Decoder từ chối JSON trùng khóa, dữ liệu nối thêm, nhiều candidate/call và tool
  hoặc tham số ngoài allowlist.
- Circuit breaker riêng cho mỗi planner: cửa sổ 10 lần gọi, tối thiểu 5 lần,
  mở khi tỷ lệ lỗi provider đạt 50%; chờ 30 giây rồi cho một lần thử half-open.
  Khi circuit đang mở, trả 503 và không gửi request mới tới provider.
- Bộ hồi quy kiểm tra quyền theo farm/người tạo, thu hồi membership trong lúc gọi
  planner, proposal hết hạn, xác nhận/thực thi lặp, audit, rollback và concurrency.
  Lỗi planner không tạo lịch chăm sóc; luồng draft chỉ có thể lưu trao đổi lỗi chung.

**Bằng chứng:** `Agent*`, `Gemini*` và `FeedingCareIntegrationTest`: 124 test trong
20 class, không failure/error/skipped; Maven exit 0. Test
`GeminiPlannerTimeoutTest` đã tái hiện cả hai planner chờ quá 12 giây trước bản sửa,
sau sửa trả lỗi trong khoảng 10 giây khi body bị treo. HTTP dùng server loopback,
không gọi Gemini thật.

PostgreSQL test trên cổng 55432 dùng database tạm riêng, Redis test trên cổng 16379
dùng DB 14. Đã kiểm chứng migration từ database sạch tới V51 và nâng proposal V50
lên V51. Cảnh báo schema V54 ở lượt chạy trước đến từ schema cũ, không xuất hiện
trong lượt kiểm chứng sạch này. Database tạm được dọn sau kiểm thử.

Phạm vi bằng chứng trên là kiểm chứng backend tự động của các tool đã triển khai.
Trước khi mở action trong môi trường triển khai, còn cần smoke test Gemini thật
với model/cấu hình thực tế và kiểm chứng luồng FE từ draft tới confirm/execute.

### 8.1. Smoke test provider thật — opt-in

`GeminiLiveSmokeTest` dùng sáu prompt tổng hợp Việt/Anh, gọi trực tiếp hai planner
và kiểm tra source policy của bản nháp; không khởi tạo Spring context, không truy
cập database, không tạo proposal hay lịch chăm sóc. Mặc định cả sáu ca bị bỏ qua.
Chỉ chạy khi đã nạp `GEMINI_API_KEY`, `GEMINI_MODEL` vào environment của tiến trình
và chủ động bật cờ (có phát sinh lời gọi/chi phí provider):

```powershell
# Từ services/core-service; không truyền API key qua tham số dòng lệnh.
mvn -q '-Dgemini.smoke.enabled=true' '-Dtest=GeminiLiveSmokeTest' test
```

Lượt ngày 26/09/2026 với `gemini-3.7-flash` phát hiện hai điểm lệch wire contract:

- `responseFormat.text.mimeType` phải là enum `APPLICATION_JSON`, không phải chuỗi
  MIME `application/json` (request cũ được provider trả HTTP 400).
- `FunctionCall` có metadata `id` tùy chọn. Decoder nay cho phép `id` dạng chuỗi
  không rỗng, tối đa 1.024 ký tự; vẫn từ chối trường lạ và kiểm tra `name`/`args`
  nghiêm ngặt. Metadata này không thay thế proposal ID hoặc quyền thực thi.

Đối chiếu: [GenerateContent REST reference — TextResponseFormat và FunctionCall](https://ai.google.dev/api/generate-content).
Hai test hồi quy đã tái hiện lỗi trước sửa; bộ Gemini offline sau sửa đạt 30 test,
không failure/error, sáu ca live được bỏ qua đúng mặc định.

**Live chưa đạt toàn bộ:** lượt sau sửa có 2/6 ca đạt (bản nháp chăm sóc tiếng Việt
qua source policy và yêu cầu bổ sung ngày giờ), bốn ca còn lỗi HTTP trước decoder.
Kiểm tra riêng request đã sửa ghi nhận HTTP 503 `UNAVAILABLE`, thông báo model
đang quá tải. Không tự retry, không đổi model hoặc nới kiểm soát để làm test xanh.
Cần chạy lại sáu ca khi provider ổn định; kết quả này chưa chứng minh E2E trên FE.

### 8.2. Tiếp tục kiểm chứng ngày 27/09/2026

- Đọc lại Surefire của lượt hồi quy sau bản sửa wire contract: 127 test backend
  không failure/error, sáu ca live bỏ qua. Phiên shell cũ đã kết thúc và không còn
  truy xuất được exit code; không coi đây là một lượt chạy mới ngày 27/09.
- Chạy lại độc lập sáu ca live với `gemini-3.7-flash`: hai ca đạt (tra cứu tăng
  trưởng tiếng Anh, bản nháp chăm sóc tiếng Anh qua source policy), ba ca chạm
  deadline 10 giây và một ca lỗi HTTP trước decoder; Maven exit 1. Không suy diễn
  lỗi HTTP này là 503 khi chưa thu được status của chính request đó. Chưa chốt
  độ ổn định live, không cộng các ca đạt ở nhiều lượt thành một bộ test đạt.
- Rà soát trực tiếp phạm vi thay đổi: optional call `id` không đi vào proposal,
  `name`/`args` vẫn theo allowlist; smoke test không ghi DB. Reviewer phụ bị giới
  hạn lượt dùng, không có kết luận review độc lập; agent cũ không còn được tìm
  thấy khi tiếp tục phiên.
- Sau khi người dùng unpause Docker, chạy lại `Agent*`, `Gemini*` và
  `FeedingCareIntegrationTest` trên PostgreSQL test 55432/database tạm
  `smartcattle_phase3a4_wire_20260926`, Redis test 16379/DB 14: 133 ca trong 21
  class, gồm **127 pass, 6 live skip**, không failure/error; Maven exit 0.
  Đã xác nhận không còn tiến trình Maven/Surefire, database tạm có 0 kết nối rồi
  xóa và kiểm tra database không còn tồn tại. Container, volume và database dự án
  được giữ nguyên. `git diff --check` đạt; chưa commit/push.

### 8.3. Smoke test với model 3.6 do người dùng chọn — 27/09/2026

- Xác nhận `.env` đã dùng `gemini-3.6-flash`; không thay đổi API key, deadline
  10 giây, token budget hoặc decoder. Chạy `GeminiLiveSmokeTest` có bật cờ live.
- Kết quả: **5/6 pass, 1 error, 0 skipped; Maven exit 1**. Năm ca đạt gồm từ chối
  mutation ở luồng đọc, bản nháp tiếng Việt, hỏi bổ sung ngày giờ, tra cứu tăng
  trưởng tiếng Anh và tra cứu bò tiếng Việt; thời gian từng ca khoảng 2,37–3,08 giây.
- Ca bản nháp chăm sóc tiếng Anh trả về sau 7,593 giây, nhận HTTP 200 nhưng bị
  `GeminiActionDraftDecoder.decode` từ chối ở kiểm tra cấu trúc parts (dòng 44
  tại thời điểm kiểm thử). Không có timeout trong lượt này; chưa thu được phản hồi
  của chính ca lỗi để phân biệt thiếu call, nhiều call hoặc có text ngoài call.
- Một lượt này chưa đủ kết luận free tier gây chậm, 3.6 ổn định hơn lâu dài, hoặc
  live gate đã đạt. Không cộng ca đạt từ các lượt khác để tuyên bố 6/6.
- Lệnh chẩn đoán riêng chỉ định in status/finish reason/field names ban đầu bị
  auto-review chặn vì gửi prompt hệ thống lấy từ source tới Google. Sau khi người
  dùng duyệt rõ payload, đã chạy đúng một request với prompt hiện có và dữ liệu
  giả lập: HTTP 503, error status `UNAVAILABLE`, không có candidate/finish reason
  hay token usage. Đây là request khác, không giải thích được cấu trúc HTTP 200
  bị decoder từ chối ở ca tiếng Anh trước đó. Không in API key/nội dung sinh ra,
  không retry tự động, không nới decoder hoặc sửa production code.

### 8.4. Metadata của chính response trong smoke test — 27/09/2026

- Bổ sung `GeminiSmokeMetadata` trong test sources và decoder test-only bọc
  decoder thật. Chỉ xuất số candidate/part, cờ text/thought/functionCall, enum
  finish reason đã allowlist và token count dạng số. Không xuất text, argument,
  tên field tùy ý, call ID, signature, prompt hay API key. Ba test riêng kiểm tra
  không rò rỉ chuỗi do provider điều khiển và xử lý body lỗi/quá cỡ.
- Lượt live vẫn dùng `gemini-3.6-flash`, deadline 10 giây, `maxOutputTokens=512`:
  **5/6 pass, 1 timeout ở bản nháp tiếng Anh, Maven exit 1**. Không tái hiện lại
  chính lỗi cấu trúc của lượt trước. Response tiếng Việt HTTP 200 ghi nhận
  `finish=MAX_TOKENS`, một functionCall, `thoughtTokens=500`, `outputTokens=57`;
  decoder hiện vẫn chấp nhận call này. Response hỏi bổ sung ngày giờ có `STOP`.
- Theo [hướng dẫn thinking cho GenerateContent](https://ai.google.dev/gemini-api/docs/generate-content/thinking),
  output cap tính cả thought tokens; giảm thinking level là hướng giảm độ trễ
  mà không dựa vào một output cap quá nhỏ. Đây là bằng chứng về vấn đề cấu hình
  và thiếu kiểm tra finish reason, không phải bằng chứng rằng free tier là nguyên
  nhân của mọi lỗi, hoặc token cap gây ra chính timeout tiếng Anh.
- Sau thay đổi chỉ ở test: `Gemini*`, `AgentDraftSourcePolicyTest` đạt **43 pass,
  6 live skip**, không failure/error, Maven exit 0. Chưa chạy lại toàn bộ Core
  suite trong lượt này; không thay production code, DB, `.env`, không commit/push.

### 8.5. Thinking budget và điều kiện hoàn tất — 27/09/2026

- Theo phạm vi đã duyệt, cả hai planner gửi `thinkingConfig.thinkingLevel=LOW`
  và `maxOutputTokens=2048`; cả hai decoder chỉ chấp nhận `finishReason=STOP`.
  Thiếu/null/sai kiểu hoặc các trạng thái `MAX_TOKENS`, `SAFETY`, `RECITATION`,
  trạng thái không biết đều bị từ chối trước khi diễn giải intent/function call.
  Giữ nguyên deadline 10 giây, giới hạn body, allowlist và luồng xác nhận/thực thi.
- TDD: bộ bốn lớp planner/decoder có 27 test, tái hiện bốn failure trước sửa.
  Sau sửa, `Gemini*`, `AgentDraftSourcePolicyTest`: **45 pass, 6 live skip**,
  không failure/error, Maven exit 0. Các fixture kiểm tra phần khác của envelope
  có `STOP` hợp lệ để không vô tình chỉ kiểm tra lỗi thiếu finish reason.
- Live với `gemini-3.6-flash`: **6/6 pass trong cùng một lượt, không skip,
  Maven exit 0**. Thời gian từng ca 1,67–4,83 giây; cả ba response bản nháp có
  một functionCall và `finishReason=STOP`. Hai bản nháp Việt/Anh qua source policy;
  ca thiếu ngày giờ yêu cầu bổ sung, không tự tạo lịch. Chỉ dùng prompt tổng hợp,
  không ghi DB, không in API key hoặc nội dung response.
- Đây là smoke test thành công tại thời điểm chạy, không bảo đảm SLA của provider
  hoặc thay thế kiểm thử UI draft → confirm → execute. Các action route vẫn tắt
  mặc định.
- Hồi quy toàn bộ Core bằng `mvn test` (không lọc `-Dtest`): **959 ca trong 138
  report class, 949 pass, 10 skip, 0 failure/error; Maven exit 0**. Mười ca opt-in
  gồm sáu Gemini live, một Vision FastAPI smoke, một demo seed và hai benchmark
  sync retention. Gemini live đã chạy riêng như trên; không coi ba nhóm opt-in
  còn lại là đã được kiểm chứng trong lượt này.
- Lượt full dùng PostgreSQL `localhost:55432/smartcattle_phase3a4_finish_20260927`,
  Redis test `localhost:16379`/DB 14, tắt payOS thật và giới hạn Spring context
  cache ở tám context. Migration/integration chạy trong database mới, không dùng
  database ứng dụng. Sau khi Maven/Surefire kết thúc và xác nhận 0 kết nối, đã
  xóa database tạm và xác nhận không còn tồn tại; dữ liệu này chỉ là fixture có
  thể tái tạo bằng test. Không xóa container/volume, không flush Redis.
- Review độc lập bốn lớp production và bốn lớp test không có finding actionable
  trong phạm vi thay đổi; reviewer không tự chạy lại test hoặc audit toàn bộ
  authorization. Đã đóng reviewer. `git diff --check` và kiểm tra whitespace
  các file untracked được sửa đạt. Không đổi `.env`, không commit/push.

## 9. Bàn giao FE và kiểm thử tích hợp

### 9.1. Chuẩn bị môi trường dev

Đọc [OpenAPI Agent](openapi-agent-v1.yaml); các route đã được tham chiếu trong
[OpenAPI Core](openapi-core-v1.yaml). Base URL qua Gateway là
`http://localhost/api/v1`, debug Core trực tiếp là `http://localhost:8080/api/v1`.
Điện thoại thật phải dùng IP máy chạy Gateway, không dùng localhost.

Chỉ sửa các biến cần thiết trong `.env` hiện có, không thay toàn bộ file:

```dotenv
GEMINI_API_KEY=<key-chỉ-đặt-ở-backend>
GEMINI_MODEL=gemini-3.6-flash
APP_AGENT_ACTIONS_ENABLED=true
```

Đây là opt-in **dev**, không phải khuyến nghị bật production. Cờ mặc định trong
code, `.env.example`, Compose dev/prod vẫn là `false`. Cờ chỉ khóa action routes;
tra cứu vẫn cần key/model hợp lệ. Không đưa key vào `VITE_*`, `EXPO_PUBLIC_*`,
request FE, log hoặc ảnh chụp màn hình. `APP_AI_ENABLED`/`AI_SERVICE_TOKEN` của
Vision là cấu hình khác, không bật Gemini Agent.

Sau khi chủ động sửa cấu hình dev, chạy từ repo root:

```powershell
docker compose --env-file .env -f infrastructure/docker/docker-compose.dev.yml up -d --build --no-deps core-service
```

Compose phải recreate container để nhận environment mới; chỉ `restart` không nạp
lại environment. Khi chạy Core native, restart tiến trình sau khi cập nhật `.env`.
Không cần build lại Vision Service để thay Gemini. Lượt đồng bộ tài liệu này không tự
chạy lệnh trên, không đổi `.env` hay bật action trên môi trường đang chạy.

Chuẩn bị tài khoản test `FARM_OWNER`, `FIELD_WORKER`, farm thứ hai và một bò ACTIVE
có mã riêng trong farm test. Đăng nhập theo Auth contract, lấy access token và
chọn đúng `X-Farm-Id`. Không dùng tài khoản/dữ liệu thật để thử mutation hoặc thu
hồi membership. Flyway phải có V48–V51; không chạy lại SQL migration thủ công.

### 9.2. Luồng HTTP FE cần tích hợp

Tất cả request dưới đây gửi `Authorization: Bearer <accessToken>` và
`X-Farm-Id: <farmId>`. POST có JSON gửi `Content-Type: application/json`.
Tên `{id}`/`{conversationId}` là cùng loại UUID hội thoại, lấy từ `data.id`.

| Bước | Request / thao tác | Kết quả phải kiểm tra |
| --- | --- | --- |
| Tạo hội thoại | `POST /agent/conversations`, không body | 201, giữ `data.id`; hội thoại riêng theo user + farm |
| Tra cứu | `POST /agent/conversations/{id}/messages` với `{"content":"Tìm cá thể bò có mã FE-BO-01."}` | 201, `data` là Message; đọc `toolName` và `data.data`, không parse văn xuôi |
| Tạo draft | `POST /agent/conversations/{id}/action-drafts` với content đầy đủ bên dưới | 201; phân nhánh bằng `data.kind`, không coi mọi 201 là đã tạo proposal |
| Xem trước | Khi `kind=PROPOSAL`, lưu `data.proposal.proposalId` | Hiển thị `targetResource`, `proposedChanges`, `expiresAt`; chưa có lịch chăm sóc |
| Xác nhận | Người dùng bấm xác nhận → `POST /agent/action-proposals/{proposalId}/confirm`, không body | 200; `confirmationStatus=CONFIRMED_PENDING_EXECUTION`, `executionStatus=NOT_EXECUTED` |
| Thực hiện | Người dùng bấm thực hiện → `POST /agent/action-proposals/{proposalId}/execute`, không body/key | 200, `executionStatus=SUCCEEDED`, `executionResult.resourceId` là ID lịch |
| Đối chiếu | `GET /care-schedules/{resourceId}` với cùng farm | Lịch tồn tại và khớp preview; chỉ lúc này hiển thị hoàn tất |
| Từ chối | Với proposal PENDING khác: `POST /agent/action-proposals/{proposalId}/reject`, không body | `REJECTED` + `NOT_EXECUTED`, không có lịch được tạo |

Ví dụ content draft: `Lên lịch vệ sinh cho FE-BO-01 ngày 03/10/2026 lúc 08:30.`
Thay mã bằng bò ACTIVE thực sự trong farm test và ngày giờ bằng **thời điểm tương lai**
theo giờ nghiệp vụ (mặc định `Asia/Ho_Chi_Minh`). Có thể dùng định dạng
`2026-10-03 08:30`; chưa hỗ trợ yêu cầu tương đối như “ngày mai”. `scheduledAt` là
local date/time không `Z`/offset; `expiresAt`, `createdAt`, `executedAt` là Instant.

`CLARIFICATION`/`UNSUPPORTED` có `proposal=null`: không hiển thị nút confirm/execute.
Khi bổ sung thông tin, gửi lại **toàn bộ câu yêu cầu** với mã bò, ngày, năm, giờ và
công việc; Core chưa đưa lịch sử hội thoại vào Gemini. `/messages` luôn chỉ đọc,
không tự chuyển một câu yêu cầu mutation sang `/action-drafts`.

### 9.3. Trạng thái, retry và giới hạn UI

| confirmationStatus | executionStatus | Ý nghĩa / hành động FE |
| --- | --- | --- |
| PENDING | NOT_EXECUTED | Xem preview; cho xác nhận hoặc từ chối nếu chưa hết hạn |
| CONFIRMED_PENDING_EXECUTION | NOT_EXECUTED | Đã xác nhận, chưa chạy; có thể bấm thực hiện |
| CONFIRMED_PENDING_EXECUTION | SUCCEEDED | Hiển thị kết quả; giữ nguyên resourceId khi retry |
| EXPIRED | NOT_EXECUTED | Hết hạn trước xác nhận; tạo yêu cầu mới nếu người dùng muốn |
| CONFIRMED_PENDING_EXECUTION | EXPIRED | Hết hạn sau xác nhận; không cho thực hiện |
| REJECTED | NOT_EXECUTED | Đã từ chối; không cho confirm/execute |

- TTL proposal là 10 phút **từ lúc tạo**, confirm không gia hạn. Đồng hồ server
  quyết định; countdown FE chỉ để hiển thị. Khi mở lại preview, gọi GET proposal.
  Confirm lặp có thể trả 200 nhưng `executionStatus=EXPIRED`; luôn xét cả hai trạng thái.
- Nếu execute mất response: GET lại **cùng proposalId**. Nếu SUCCEEDED, dùng kết
  quả đã lưu; nếu còn hợp lệ và chưa chạy, retry `/execute` cùng ID. Không tạo một
  proposal mới để thay cho retry execute. Server tự quản lý idempotency key.
- Tạo hội thoại/draft/proposal và gửi message **không có idempotency key**. Không
  tự retry các POST này khi mất response; có thể sinh bản ghi khác. Chặn double
  submit trong lúc chờ, báo trạng thái chưa xác định và yêu cầu người dùng kiểm tra.
- FE giữ conversationId/proposalId theo user + farm, xóa khỏi state khi logout/đổi
  tài khoản. Hiện không có API liệt kê hội thoại/proposal; tin nhắn draft không chứa
  proposalId, nên GET hội thoại không phục hồi được proposal ID đã bị mất.
- Response trả một lần, không streaming. Timeout HTTP client cần lớn hơn deadline
  provider 10 giây để nhận lỗi Core; không hứa hẹn mọi request hoàn tất trong 10 giây.
- Rate limit tính theo IP và từng controller method trong 60 giây: tạo hội thoại,
  draft, proposal, execute là 10; gửi message/confirm/reject là 20; GET là 60.
  Không polling dày hoặc retry liên tục, đặc biệt khi nhiều người cùng NAT.
- GET hội thoại trả 20 tin gần nhất theo thứ tự cũ → mới, không có phân trang tin
  cũ. Hội thoại tối đa 100 tin. Tool list/growth chỉ trả trang 0, tối đa 10 mục;
  dùng API nghiệp vụ khi cần dữ liệu trang tiếp theo.
- `message` hiện có cả tiếng Việt và tiếng Anh; không phải API dịch hoàn chỉnh.
  FE dùng `code`, `kind`, `toolName` và các trạng thái cho logic/i18n, không so sánh
  chuỗi thông báo. Không render nội dung người dùng/model như HTML không kiểm soát.

### 9.4. Lỗi và checklist nghiệm thu còn mở

| HTTP | Xử lý FE |
| --- | --- |
| 400 | Kiểm tra body/UUID/header/ngày giờ; giữ input để sửa |
| 401 | Theo luồng Auth hiện có; không tự gửi lại mutation khi kết quả trước chưa rõ |
| 403 | Dừng thao tác; cập nhật quyền/farm membership, không đổi farm để bypass |
| 404 | Hội thoại/proposal/đối tượng không tồn tại hoặc không thuộc phạm vi; không suy diễn có dữ liệu ở farm khác |
| 409 | GET trạng thái hiện tại; phân biệt hết hạn, quyết định xung đột, hội thoại đầy hoặc đối tượng thay đổi |
| 429 | Dừng gửi dồn; cho thử lại sau, không giả định có `Retry-After` |
| 503 | Action đang tắt, thiếu cấu hình, provider/Redis lỗi hoặc circuit mở; không báo đã thực hiện |

Draft lỗi provider có thể lưu trao đổi lỗi chung; GET hội thoại để đồng bộ UI,
không giả định 503 luôn có hoặc luôn không có tin mới. Lỗi khác/5xx ngoài bảng vẫn
phải có trạng thái UI an toàn, không hiển thị thành công hoặc exception nội bộ.

**Bằng chứng đã có:** toàn bộ Core và sáu ca live trong mục 8.5. Đây là kết quả
của lượt chạy trước trong ngày 27/09, không phải E2E qua Gateway/UI.

- [x] Gateway → JWT + farm → Gemini thật → draft → confirm → execute → GET lịch:
  một lịch duy nhất; ghi lại thời gian, model, HTTP/status và ID test, không ghi key/token.
- [x] Draft thiếu ngày giờ/clinical: clarification hoặc unsupported,
  không tạo lịch; worker được tra cứu nhưng bị chặn action khi feature được bật.
- [ ] Từ chối, proposal hết hạn, mất response/retry execute: không có lịch trùng;
  không sửa thời gian DB dùng chung để ép hết hạn (chờ TTL hoặc dùng fixture cô lập).
- [x] User/farm khác, membership bị thu hồi: từ chối truy cập; dữ liệu test riêng,
  không thu hồi membership đang dùng của người thật.
- [ ] FE Web/Mobile: loading, hết hạn, đổi farm, reload preview, lỗi mạng, double click;
  không tự confirm/execute. Chưa coi Agent action là thao tác offline được hỗ trợ.
- [ ] Phase 3B: tải có giới hạn, health/metrics và triển khai; chưa chạy tải hàng loạt
  lên Gemini thật/free-tier trong lượt bàn giao này.

Sau nghiệm thu mới xem xét bật action ở môi trường triển khai. Không thêm tool mới
hay chốt toàn bộ UC11 chỉ vì một luồng chăm sóc đã đạt.

### 9.5. Checkpoint đồng bộ tài liệu — 27/09/2026

- Đã đối chiếu chín operation Agent trong ba controller với OpenAPI Agent và chín
  Path Item reference trong OpenAPI Core: không thừa/thiếu route. Bổ sung HTTP 400
  cho GET hội thoại (farm header/UUID không hợp lệ) theo boundary hiện có.
- Kiểm tra bằng YAML parser local: không trùng key/lỗi cú pháp; 99 `$ref` nội bộ
  Agent resolve được; operationId duy nhất; kiểm tra chọn lọc request schema và
  enum; Compose dev/prod giữ default-off và model mapping đúng. Đây không phải
  tuyên bố đã kiểm chứng mọi response runtime bằng OpenAPI validator.
- Đã kiểm tra 43 liên kết tương đối trong mục lục/contract/bốn kế hoạch 3A,
  `git diff --check` và whitespace các file untracked được sửa.
- Ba kiểm tra tài liệu ban đầu thất bại (thiếu 400, trạng thái live cũ, thiếu link
  Agent trong mục lục); sau sửa đều đạt. Checkpoint đầu bốn kế hoạch chỉ rõ phần
  đã có implementation/test và phần Gateway/UI còn mở, giữ nguyên lịch sử RED.
- Lượt này chỉ sửa Markdown/OpenAPI; không thay Java, migration, dependency,
  `.env`, Docker runtime, không gọi Gemini, không chạy lại Maven suite. Số liệu
  949 pass / 10 skip và live 6/6 là bằng chứng lượt trước tại mục 8.5.
- Bước tiếp theo: chạy checklist 9.4 trên môi trường dev cô lập có action opt-in;
  lưu kết quả thực tế trước khi chuyển sang kiểm chứng UI/tải của Phase 3B.

### 9.6. Gateway smoke thực tế — 27/09/2026 (chưa chốt bàn giao)

**Phạm vi:** jar mới build bằng `mvn -q -DskipTests package` (exit 0), chạy trên
Java 21 trong container Core tạm, Gateway dev tạm tại `127.0.0.1:18081`, PostgreSQL
test với database riêng và Redis test DB13 (trống trước/sau). Gemini thật dùng
`gemini-3.6-flash`, action bật riêng cho smoke. Bản sao cấu hình Gateway chỉ bỏ hai
upstream fallback về host để không chạm backend đang dùng; không sửa cấu hình gốc.
`nginx -t` và health qua Gateway đạt. Không chạy lại toàn bộ Maven suite trong lượt này.

**Kết quả đã đạt:**

- Đăng ký hai farm, đăng nhập bằng mật khẩu, tạo bò ACTIVE, tạo hội thoại; thiếu
  JWT trả 401, thiếu farm header trả 400, user/farm khác không đọc được dữ liệu (404).
- Gemini đọc danh sách bò đúng farm (201, 2163 ms); draft tạo proposal đúng bò
  (201, 4083 ms). Confirm trả 200 (28 ms), SQL xác nhận chưa tạo lịch.
- Execute trả 200 (129 ms); GET proposal (18 ms), execute lại cùng ID (20 ms)
  và GET lịch (19 ms) đều trả 200. Kết quả/audit reference không đổi; một sự kiện
  EXEC_OK và đúng một lịch. Nội dung, bò và thời gian lịch khớp preview.
- Conversation `73302ab4-c0b1-4772-984b-830b4a78c080`, proposal
  `55ba451b-3f10-43f4-b006-1ffb46947e5d`, lịch
  `1aa359b5-6d8f-49ec-8295-45bdbf7c8266` là fixture đã dọn, không phải ID dùng cho FE.
- Lượt kiểm tra bổ sung không gọi Gemini đạt **18 kiểm tra HTTP** (exit 0): từ chối,
  execute chưa confirm, execute đã từ chối/hết hạn; worker bị chặn action và proposal,
  không đọc hội thoại riêng của owner, mất quyền khi membership bị thu hồi. Worker
  đọc được hội thoại của mình trước khi bị thu hồi. Farm negative không sinh lịch;
  toàn DB test cuối lượt vẫn chỉ có một lịch của happy path.
- Hết hạn được ép trên đúng proposal trong DB dùng một lần. Retry đã kiểm tra sau
  response thành công; **chưa mô phỏng mất response mạng thực tế**, chưa chạy browser/UI.

**Điểm chưa đạt / cần xử lý trước bàn giao qua Gateway:**

1. Request draft thiếu ngày giờ trả **503 sau 338 ms** trong lượt live thứ hai;
   suite dừng tại đây (exit 1), clinical case chưa chạy tới. Chưa thu được trạng thái
   upstream/nhánh decoder gây lỗi nên không kết luận do free-tier, quota hay timeout.
   Conversation này vẫn chỉ có một proposal happy path. Tổng cộng năm request Gemini
   thật trong hai lượt; không retry hàng loạt. Kết quả live 6/6 ở mục 8.5 là lượt trước,
   không thay thế ca thất bại này. Worker live LLM read cũng chưa chạy trong lượt Gateway.
2. **CORS dev có lỗi cấu hình hiện hữu:** GET health qua Gateway với
   `Origin: http://localhost:5173` trả hai `Access-Control-Allow-Origin`:
   `http://localhost:5173` và `*`, kèm credentials `true`. Preflight POST Agent trả
   204 với origin/allow-headers `*`, không có allow-credentials. Gateway tự thêm CORS
   và chặn OPTIONS, trong khi Core cũng cấu hình CORS. Browser không chấp nhận origin
   trùng; wildcard allow-headers cũng không thay thế việc cho phép `Authorization`
   tường minh. Cần thống nhất một nơi xử lý CORS và kiểm chứng origin được phép/bị từ
   chối trước khi bàn giao luồng FE gọi Gateway khác origin. Nguồn:
   [MDN duplicate origin](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/CORS/Errors/CORSMultipleAllowOriginNotAllowed),
   [MDN allow headers](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Access-Control-Allow-Headers).

Hai lỗi harness ban đầu đã được tách khỏi lỗi sản phẩm: PowerShell format ngày dùng
separator theo locale khiến `dd/MM/yyyy` thành dấu gạch ngang (backend clarification
đúng); fixture barn rỗng bị policy từ chối đúng với 409. Sau sửa format bằng
InvariantCulture và tạo bò ACTIVE, các ca tương ứng đạt. Không nới policy sản phẩm.

**Dọn dẹp:** đã dừng/xóa hai container mang nhãn `phase3a-gateway-20260927`, xóa DB
`smartcattle_phase3a_gateway_20260927` sau khi xác nhận không còn kết nối và kiểm tra
DB không tồn tại. Redis DB13 có 0 key, không flush Redis. Script/config smoke tạm đã
được xóa; giữ nguyên jar build, container dự án, volume và `.env`. Không commit/push.

**Bước kế tiếp tại checkpoint này (đã tiếp tục ở mục 9.7):** sửa và retest CORS dev; khoanh vùng an toàn ca Gemini 503 và chạy lại
những ca live chưa đạt/chưa chạy. Sau đó kiểm tra diff/secret, chọn file và tách commit
khi được duyệt. Kiểm chứng UI/mất mạng/tải của Phase 3B vẫn là gate riêng, không tuyên bố
hoàn tất Phase 3 hay toàn bộ UC11 từ kết quả smoke này.

### 9.7. CORS đã sửa; live model mới và hồi quy — 27/09/2026

**Thay đổi có phạm vi:**

- `infrastructure/nginx/nginx.conf` và `nginx.prod.conf`: bỏ CORS wildcard và
  short-circuit OPTIONS ở cấp server; Core xử lý CORS cho các route Core bằng
  `CORS_ALLOWED_ORIGINS`. Policy direct-AI được giữ tại hai location AI riêng;
  không sửa JWT, RBAC, Java production, decoder hoặc chính sách execute.
- Thêm `infrastructure/nginx/tests/cors_smoke.py` (Python standard library):
  năm test HTTP thực, gồm bốn biến thể preflight Auth/Passkey/Agent/PATCH,
  origin bị cấm, 401 có CORS hợp lệ và client không gửi Origin. RED trên cả hai
  cấu hình cũ (tám assertion failure); GREEN 5/5 trên từng cấu hình mới.
  `nginx -t` đạt cho cả hai. Đây là kiểm tra header/proxy, không phải browser E2E.
- Thêm `GeminiQuotaFailureTest`: hai ca cho read/draft xác nhận upstream 429
  được chuyển thành SERVICE_UNAVAILABLE, không lộ nội dung provider/key/prompt
  và không tự retry. Test đặc tả hành vi hiện có, không thay chính sách lỗi.

**Chẩn đoán 503 và model:**

- Khi tái hiện với model cũ `gemini-3.6-flash`, ca missing-date thất bại tại nhánh
  HTTP khác 200 trước decoder. Một request chẩn đoán bằng đúng payload planner
  ghi nhận **HTTP 429, RESOURCE_EXHAUSTED, một quota violation**. Không ghi raw body,
  key, prompt hoặc thông tin quota/project. Chứng minh nguyên nhân ở lượt tái hiện;
  không suy ngược chắc chắn cho response 503 cũ vốn chưa lưu upstream status.
- Người dùng đổi `.env` sang **`gemini-3.5-flash-lite`**, không phải agent tự thay
  model để bỏ qua lỗi. Không đổi default trong Compose/Java hoặc `.env.example`.
- Lượt live sáu ca với model mới: **5 pass, 1 failure, 0 error/skip** (8,333 giây).
  Ca `englishCareDraftPassesServerSourcePolicy` nhận
  `NoAction(MISSING_DETAILS, TASK_CONTENT)` với câu “Schedule routine care ...”
  thay vì Propose. Đây là khác biệt diễn giải bảo thủ, không phải HTTP/decoder lỗi,
  nhưng vẫn là **ca chưa đạt kỳ vọng**; không sửa assertion hay báo suite 6/6 xanh.
  Ba response draft đều HTTP 200, một functionCall, finishReason STOP.
- Không suy luận chính xác quota theo ngày/phút hay thời điểm reset từ một mã 429.
  Kiểm tra giới hạn project/model tại AI Studio khi cần:
  [Google rate limits](https://ai.google.dev/gemini-api/docs/rate-limits),
  [troubleshooting](https://ai.google.dev/gemini-api/docs/troubleshooting).

**Wire bổ sung qua Gateway → Core → Gemini mới: PASS (exit 0).**

Chạy jar build hiện tại trên Java 21, action opt-in, PostgreSQL database riêng
`smartcattle_phase3a_lite_wire_20260927`, Redis test DB13, Gateway dev đã sửa.
Fallback Gateway trỏ loopback trong container, không trỏ backend app đang dùng.
Hai tài khoản/farm và một bò ACTIVE hoàn toàn tổng hợp; chỉ thêm membership
FIELD_WORKER bằng fixture SQL trong DB này.

| Ca live | Kết quả quan sát | Thời gian HTTP |
| --- | --- | --- |
| Thiếu ngày giờ | 201 CLARIFICATION, không proposal | 1813 ms |
| Kê đơn điều trị | 201 UNSUPPORTED, không proposal | 1656 ms |
| Tiếng Anh với công việc cụ thể “clean barn” | 201 PROPOSAL, sau đó reject thành công | 953 ms |
| Tiếng Việt “vệ sinh”, đủ mã/ngày/giờ | 201 PROPOSAL | 1375 ms |
| Worker tra cứu bò cùng farm qua Gemini | 201 cattle.list, chứa đúng ID bò | 1594 ms |

Confirm (200, 16 ms) chưa tạo lịch, SQL count=0; execute (200, 141 ms) và retry
cùng ID (200, 15 ms) trả cùng executionResult. GET lịch (200, 32 ms) khớp bò/ngày giờ.
SQL cuối lượt: **một lịch, một EXEC_OK**. Worker gửi action bị chặn 403 trước provider.
Tổng 16 HTTP request trong script wire; năm request gọi Gemini. Chạy lại CORS trên
Core wire mới cũng đạt 5/5. Không mô phỏng mất response mạng hoặc chạy tải.

IDs fixture: conversation `3c584d8e-f7da-470a-84c3-e44b9ff689f1`, proposal thực thi
`d53083a0-09e1-418e-b535-65c2c2e018c1`, lịch
`64506f77-7fa2-4b9e-b2fd-feba4055649b`. Không dùng các ID này làm dữ liệu bàn giao.

**Hồi quy:** `mvn -q -Dspring.test.context.cache.maxSize=8 test` không lọc lớp,
database mới `smartcattle_phase3a_cors_20260927` trên PostgreSQL test 55432,
Redis test 16379. **961 ca / 139 report class: 951 pass, 10 skip, 0 failure/error,
Maven exit 0**. Gồm hai ca quota mới; mười ca opt-in vẫn là sáu Gemini live,
một Vision, một seed và hai sync benchmark. Số liệu live được báo riêng ở trên.

Lệnh package-scope ban đầu đã dừng vì pattern bao gồm integration test; lượt full
sau đó cấu hình DB riêng rõ ràng, không nạp `.env` (ngoài password DB truyền riêng).
Schema resolver thấy trên DB ứng dụng có migration cuối từ 25/09, không phải schema
mới của lượt này; không dọn/xóa schema đó. Cảnh báo Mockito dynamic agent/CDS và
warning từ các ca negative vẫn xuất hiện, không bị ghi thành test failure.

**Bàn giao:** có thể chuẩn bị lọc diff/secret và commit cho FE tích hợp với các giới
hạn được công bố. Chưa tuyên bố mọi câu tiếng Anh đều tạo proposal, toàn bộ live suite
xanh, UI/mất mạng/tải đạt hay Phase 3 hoàn tất. FE phải hỗ trợ CLARIFICATION và lỗi
503; action vẫn default-off. Cần kiểm chứng UI và xác định có yêu cầu riêng cho câu
“routine care” chung chung hay chấp nhận hỏi lại. Không tự động retry tạo draft.

Hai file Nginx mới **chưa reload lên Gateway ứng dụng đang chạy**; chỉ các Gateway
test đã sử dụng bản sửa. Sau khi chọn đúng môi trường để áp dụng, kiểm tra `nginx -t`
trong container đó rồi reload/recreate Gateway; không cần rebuild Core cho sửa CORS.

**Cleanup đã xác nhận:** bốn container CORS/wire tạm đã dừng và xóa; hai DB mới
đã drop sau khi xác nhận 0 kết nối, truy vấn lại trả 0 DB. Script wire và test chẩn
đoán tạm đã xóa; giữ test CORS/quota để hồi quy và log/report build trong `target`.
Redis DB13 trống; DB15 còn tám key có TTL 575–578 giây tại lúc kiểm tra (không key
vĩnh viễn), để Redis tự hết hạn, không flush. JVM test đã kết thúc, không tạo subagent.
Không đổi `.env`, không reset/stage/commit/push hay xóa dữ liệu app.
