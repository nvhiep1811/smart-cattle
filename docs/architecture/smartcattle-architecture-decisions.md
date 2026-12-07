# SmartCattle — Quyết định kiến trúc hiện tại

> Tài liệu này là nguồn quyết định triển khai hiện tại cho các vấn đề kiến trúc nâng cao. Nội dung được đối chiếu với `BCKL.pdf` mới nhất và roadmap implementation. Các tài liệu phân tích kiến trúc cũ chỉ được dùng để tham khảo lịch sử, không tự động trở thành yêu cầu triển khai.

> **Đối chiếu ngày 18/10/2026:** Mục 8 là checkpoint Phase 1C, mục 9.1 là lựa
> chọn AI ban đầu, không mô tả đầy đủ runtime hiện tại. Các cập nhật ở mục 11–12
> bên dưới thay thế nhận định cũ tương ứng; trạng thái nghiệm thu nằm trong plan
> và handoff được liên kết, không suy ra từ tên pattern hoặc báo cáo đề xuất.

## 1. Nguyên tắc áp dụng

SmartCattle ưu tiên kiến trúc đơn giản, dễ kiểm thử và phù hợp với quy mô khóa luận. Mỗi pattern hoặc công nghệ chỉ được áp dụng khi giải quyết một vấn đề cụ thể trong hệ thống; không bổ sung hạ tầng chỉ để làm sơ đồ phức tạp hơn.

Core Service là nguồn sự thật cho dữ liệu nghiệp vụ, quyền truy cập và giao dịch. Vision Service, LLM và Payment Gateway là các hệ thống bên ngoài hoặc service có ranh giới riêng; Core Service không để các thành phần này truy cập trực tiếp cơ sở dữ liệu PostgreSQL.

## 2. Quyết định theo trạng thái

| Quyết định | Trạng thái | Phạm vi áp dụng hiện tại |
|---|---|---|
| Layered/Application Service | Bắt buộc | Controller → Application Service → Domain/Policy → Repository → DTO |
| Transaction boundary | Bắt buộc | Các command thay đổi dữ liệu và các bất biến vòng đời bò |
| State/Policy | Bắt buộc | Kiểm soát trạng thái `ACTIVE`, `SOLD`, `EXITED` và điều kiện nghiệp vụ |
| Specification/Query Object | Bắt buộc khi cần lọc | Tìm kiếm, lọc, báo cáo và kiểm tra tenant scope |
| Adapter/Anti-Corruption Layer | Bắt buộc | Vision Service, External LLM, Payment Gateway và các API bên ngoài |
| Pragmatic CQRS | Bắt buộc ở mức application | Tách command/query và DTO; dùng chung PostgreSQL, không dựng read database riêng |
| Strategy | Có điều kiện | Chỉ dùng khi có nhiều chính sách hoặc thuật toán thay thế; không tạo strategy giả cho một công thức duy nhất |
| Resilience4j | Bắt buộc tại external boundary | Core gọi Vision Service, LLM hoặc Payment Gateway |
| Redis | Bắt buộc theo use case | Session, Passkey challenge, rate limit, lock, idempotency và dữ liệu tạm thời |
| Client queue/offline sync | Bắt buộc trong phạm vi Mobile | Queue cục bộ, retry, idempotency key và server acknowledgement |
| Message Queue/Broker | Chưa áp dụng | Không dùng Kafka/RabbitMQ trong phạm vi hiện tại vì chưa có yêu cầu cần xử lý bất đồng bộ ở quy mô độc lập |
| Saga/Event Sourcing | Không áp dụng | Không có distributed transaction hoặc yêu cầu audit bằng event sourcing trong phạm vi hiện tại |
| Outbox Pattern | Có điều kiện | Chỉ bổ sung khi notification hoặc tác vụ bất đồng bộ cần bảo đảm phát sự kiện; không dùng để thay thế transaction nghiệp vụ Core |

## 3. Design Pattern áp dụng

### 3.1. Application Service và Transaction Script có kiểm soát

Mỗi command nghiệp vụ đi qua Application Service để kiểm tra quyền, tenant scope, điều kiện nghiệp vụ và transaction boundary. Domain logic được đặt trong policy/domain service khi logic có thể tái sử dụng hoặc cần kiểm thử độc lập. Không đưa nghiệp vụ vào controller và không để repository tự quyết định quyền.

### 3.2. State/Policy cho vòng đời cá thể bò

Các thao tác nhập, vận hành, xuất bán và kết thúc nuôi phải kiểm tra trạng thái cá thể. Giao dịch chuyển sang `SOLD` hoặc `EXITED` và tạo bản ghi kết thúc phải được thực hiện nguyên tử. Đây là pattern bắt buộc vì bảo vệ trực tiếp các bất biến đã chốt trong `BCKL.pdf`.

### 3.3. Specification hoặc Query Object cho truy vấn

Các bộ lọc theo farm, barn, production batch, trạng thái, khoảng thời gian và vai trò được tổ chức thành query/specification có thể kết hợp. Mục tiêu là bảo đảm mọi truy vấn đều mang tenant scope, tránh lặp điều kiện và tránh nhận `farmId` từ client mà không xác thực.

### 3.4. Adapter cho hệ thống bên ngoài

Core Service giao tiếp với Vision Service, LLM và Payment Gateway thông qua interface nội bộ và adapter tương ứng. Domain/application layer chỉ biết contract nội bộ; chi tiết HTTP client, timeout, authentication và format bên ngoài nằm ở infrastructure adapter.

### 3.5. Strategy có điều kiện

Strategy chỉ được tạo khi hệ thống thực sự có nhiều thuật toán hoặc chính sách có thể thay thế, ví dụ nhiều chính sách tính toán hoặc nhiều nhà cung cấp AI. Với một công thức ADG/FCR hoặc một model đang được đánh giá, dùng implementation trực tiếp là đủ và dễ kiểm thử hơn.

## 4. Resilience4j

Resilience4j chỉ áp dụng cho các lời gọi ra ngoài Core Service, không dùng để che giấu lỗi logic hoặc lỗi transaction trong PostgreSQL.

- `TimeLimiter`: giới hạn thời gian gọi Vision Service, LLM và Payment Gateway.
- `CircuitBreaker`: tạm ngắt lời gọi khi external service lỗi liên tục.
- `Retry`: chỉ retry lỗi tạm thời và thao tác an toàn/idempotent; không retry mù các command có thể tạo bản ghi trùng.
- `Bulkhead`: giới hạn tài nguyên dành cho các lời gọi AI/LLM để không làm nghẽn request nghiệp vụ thông thường.
- Fallback: trả lỗi có mã máy đọc được, trạng thái có thể thử lại và thông báo phù hợp; không tự tạo kết quả chẩn đoán giả.

Các command cần retry phải có idempotency key hoặc client operation id. Payment callback và offline sync bắt buộc kiểm tra idempotency trước khi ghi dữ liệu.

## 5. Pragmatic CQRS

CQRS được áp dụng ở mức application/service layer:

- Command DTO và command handler/service chịu trách nhiệm thay đổi dữ liệu.
- Query DTO và query service/repository chịu trách nhiệm đọc, lọc và tổng hợp dữ liệu.
- Có thể dùng projection hoặc query DTO tối ưu cho dashboard và báo cáo.
- Command và query vẫn dùng chung PostgreSQL và transaction model hiện tại.

Không dựng database đọc riêng, không đồng bộ read model qua message broker và không triển khai event sourcing trong phạm vi khóa luận.

## 6. Redis, idempotency và offline sync

Redis được dùng cho session, Passkey challenge, rate limiting, lock, dữ liệu tạm thời và idempotency ngắn hạn. Redis không phải nguồn sự thật cho dữ liệu nghiệp vụ.

Mobile offline lưu command được cho phép vào local queue với trạng thái `PENDING`, `SYNCED` hoặc `FAILED`. Khi đồng bộ, Core Service kiểm tra quyền, tenant scope, trạng thái dữ liệu và operation id trước khi ghi. Retry không được tạo bản ghi trùng.

## 7. Mapping với các phase

| Phase | Quyết định cần áp dụng |
|---|---|
| Phase 1A | Chốt API envelope, error code, idempotency key, timeout contract và ranh giới transaction |
| Phase 1B | Mở rộng Auth domain hiện có; dùng Application Service, Policy, Redis cho session/Passkey/rate limit và tenant guard; chưa cần Message Queue hoặc CQRS tách database |
| Phase 1C | Dùng State/Policy cho vòng đời bò và Specification/Query Object cho tenant-aware filters |
| Phase 1D | Dùng transaction boundary cho schedule/record/expense và query service cho ADG/FCR |
| Phase 1E | Dùng Adapter + Resilience4j khi Core gọi Vision Service; có timeout, circuit breaker, retry có điều kiện và bulkhead |
| Phase 2A | Dùng transaction boundary và State/Policy cho SOLD/EXITED; payment callback có Adapter, Resilience4j và idempotency |
| Phase 2D | Dùng client queue, operation id, retry và server acknowledgement; chỉ dùng Outbox nếu phát sinh tác vụ bất đồng bộ cần bảo đảm |
| Phase 3A | AI Agent chỉ gọi tool nghiệp vụ qua application boundary; không truy cập database trực tiếp |

## 8. Ghi chú hiện thực Phase 1C

- Auth/Farm membership tiếp tục dùng JPA. Catalog và cattle dùng `JdbcTemplate` trong repository với câu lệnh tham số hóa, DTO tường minh và `@Transactional` ở application service. Hai cách truy cập dùng chung DataSource và transaction manager; không tạo thêm database hoặc hệ thống ORM thứ hai.
- `CattleFilter` là query object cho các tiêu chí tra cứu. Các phép ghi và đọc có phương thức riêng; chưa tách thành hai hệ thống CQRS hay hai cơ sở dữ liệu.
- Command cattle và cập nhật catalog khóa hàng farm trong PostgreSQL trước khi kiểm tra lại quyền/sức chứa và ghi. Đây là cách tuần tự hóa đơn giản ở phạm vi một trang trại, tránh tranh chấp chỗ trống và deadlock do khóa hai chuồng theo thứ tự khác nhau. Đổi lại, các tác vụ ghi trong cùng farm phải đợi nhau; cần đo tải trước khi quyết định chuyển sang khóa hẹp hơn. Không giữ khóa trong lúc gọi dịch vụ bên ngoài.
- Kết quả command cattle được lưu trong `cattle_command_receipts` cùng transaction với thay đổi nghiệp vụ. Không dùng Redis làm nguồn duy nhất của kết quả chống trùng vì có thể mất tính nguyên tử giữa hai kho dữ liệu. Chưa tự hết hạn/xóa receipt; cần chốt chính sách lưu giữ trước khi vận hành dài hạn.
- `cattle_audit_logs` hiện là nhật ký kỹ thuật giới hạn ở cattle, không thay thế toàn bộ phân hệ kiểm toán nền tảng. Cần hợp nhất có migration khi triển khai audit chung; không tự sửa migration V3 đã được áp dụng để đổi tên bảng. Tương tự, các trường người ghi `created_by` cần được ánh xạ rõ khi đồng bộ đặc tả lưu trữ, thay vì coi báo cáo và schema hiện thực đã giống nhau hoàn toàn.
- FCR, xuất bán/kết thúc nuôi, expense ledger, AI adapters và offline sync protocol chưa nằm trong lát cắt này. Các phase sau phải mở rộng điều kiện chặn soft-delete/batch reassignment khi bổ sung bảng nghiệp vụ mới.

## 9. Quyết định kiến trúc cho Trợ lý ảo AI Agent (UC11)

### 9.1. Đánh giá lựa chọn: Google GenAI Native Function Calling vs. LangChain / LangGraph

- **Vấn đề đặt ra:** Khi mở rộng phạm vi AI Agent sang hỗ trợ thực hiện tác vụ nghiệp vụ (SUC-A03), liệu việc sử dụng trực tiếp Google Gemini API có đủ hay cần tích hợp thêm khung điều phối LangChain/LangGraph?
- **Đánh giá bản chất:**
  - Gemini API đóng vai trò là mô hình ngôn ngữ lớn (Reasoning Engine), cung cấp native Function Calling (Tool Use), Structured Outputs, System Instructions và Context Circulation.
  - LangChain là khung điều phối trung gian (Orchestration Framework). LangChain không thay thế mô hình mà vẫn gọi Gemini API ở tầng dưới.
- **Quyết định:** SmartCattle **gọi Gemini REST `generateContent` bằng Java `HttpClient` qua `GeminiTransport`, kết hợp bộ điều phối nghiệp vụ nội bộ (`AgentReadTools`, `AgentActionToolRegistry`)**, không dùng Google GenAI SDK và không đưa thêm LangChain/LangGraph vào kiến trúc Phase 3A. `GeminiIntentPlanner` dùng structured JSON; `GeminiActionDraftPlanner` khai báo native function calling, còn decoder và application service kiểm soát payload/quyền trước khi thực thi. Lý do:
  1. **Hiệu năng và độ trễ:** Loại bỏ các tầng trừu tượng trung gian của LangChain giúp giảm độ trễ phản hồi và chi phí tài nguyên mạng.
  2. **Bảo mật đa trang trại (Multi-tenant BOLA):** Các read tools và `AgentActionToolRegistry` dùng kiểm tra quyền ở application boundary, bao gồm `TenantAccessPolicy`, `farmId` và actor. Payload từ mô hình không tự cấp quyền hoặc được phép chạy SQL; không dùng autonomous ReAct loop gọi chuỗi tool ngoài phạm vi cho phép.
  3. **Cơ chế phê duyệt người dùng (Human-in-the-Loop):** Đối với các tác vụ làm thay đổi dữ liệu (tạo lịch, ghi nhận chi phí), mô hình chỉ sinh payload "Thẻ xác nhận tác vụ" (Confirmation Card) trả về giao diện người dùng. Việc thực thi chỉ diễn ra khi người dùng ấn nút "Xác nhận", phù hợp với mô hình request-response không trạng thái mà không cần cơ chế ngắt/khôi phục phức tạp của LangGraph Checkpointer.
  4. **Tính ổn định và bảo vệ khóa luận:** Tránh rủi ro thay đổi API thường xuyên (breaking changes) và gánh nặng phụ thuộc của LangChain; giúp kiến trúc trong sáng, dễ viết Unit/Integration Test và giải trình mạch lạc trước Hội đồng.

### 9.2. Điều kiện mở rộng trong tương lai
Khung điều phối LangChain/LangGraph chỉ được xem xét bổ sung khi hệ thống mở rộng sang:
1. **Mô-đun RAG cẩm nang thú y:** Yêu cầu xử lý khối lượng lớn tài liệu PDF/văn bản kỹ thuật chăn nuôi với cơ sở dữ liệu véc-tơ (`pgvector`) và tìm kiếm tương đồng ngữ nghĩa.
2. **Quy trình lập kế hoạch tự động đa bước (Multi-step Agentic Workflow):** Đòi hỏi đồ thị trạng thái có chu trình phân nhánh và phục hồi trạng thái phức tạp.

## 10. Baseline runtime và backend quality gates

- Core dùng Java 21 và Spring Boot **4.1.1** theo POM hiện tại, không phải Boot 3.4.x. Auth/farm membership dùng JPA; các domain repository JDBC dùng chung DataSource/transaction manager, không phải một ORM/database riêng.

- AI service chạy FastAPI + **ONNX Runtime CPU**, preprocessing và image-quality checks bằng **Pillow/NumPy**. PyTorch/TorchVision dùng khi training/export, không trong service runtime. Không có callsite `boto3`/`cv2` trong source/test AI service; AI nhận file từ Core, không trực tiếp truy cập R2 hoặc PostgreSQL.
- Mô hình disease hiện tại có đúng hai nhãn **`LSD` và `HEALTHY`**. `HEALTHY` là nhãn ảnh trong phạm vi dataset, không phải kết luận bò khỏe mạnh hoặc đã loại trừ bệnh khác. Giữ nguyên model ONNX, metadata, quality checks và các chính sách fail-closed; không suy rộng thành nhận diện nấm/ghẻ/vết thương.
- `.github/workflows/backend-ci.yml` và `tools/ci/backend_gates.py` định nghĩa các gate lặp lại: Core full suite/migration/Redis/HTTP contract + package; AI locked install/test/build/Uvicorn smoke; Core-to-FastAPI contract loopback; Dockerfile checks/image build/image smoke. CI dùng PostgreSQL `localhost:55432/smartcattle_test` và Redis `localhost:16379` database 15 trên runner dùng một lần, không dùng devDB hoặc production config.
- Runner tắt Spring `.env` imports, đồng thời yêu cầu checkout Core/contract không chứa `.env` trước khi chạy Maven (chỉ kiểm tra tồn tại, không đọc hoặc sửa file local); loại credential/config overrides kế thừa và không bật live-provider test. Tests provider/scanner/gateway/demo/workload opt-in và deployed end-to-end vẫn là gate riêng, không được coi là đã chứng minh chỉ bằng CI provider-free. Required checks/branch protection cần cấu hình trên GitHub; việc thêm workflow không tự bật chính sách merge.
- Việc bỏ `libgl1`/`libglib2.0-0` và native build tools cũ trong Dockerfile AI được giữ làm bước có điều kiện sau khi Linux image build + container smoke thành công; chưa dùng kết quả Windows unit tests thay cho bằng chứng image build.

### 10.1. Tổ chức package và ranh giới tầng

- Giữ package theo domain/nghiệp vụ. Với các lớp công khai đã tách trách nhiệm, đặt controller, service, repository, DTO và exception vào subpackage tương ứng. Chỉ tạo `entity` khi có entity thật; JDBC projection không cần entity giả.
- Controller gọi thao tác nghiệp vụ có kiểu dữ liệu rõ ràng, không lựa chọn bảng SQL hoặc phụ thuộc enum nội bộ của repository. Repository không phụ thuộc kiểu response được khai báo bên trong service; DTO dùng chung phải có chủ sở hữu độc lập.
- Service giữ kiểm quyền, tenant scope, validation, transaction và thứ tự thao tác. Repository giữ SQL, tham số và ánh xạ hàng. Việc chuyển SQL không được đổi khóa, mức isolation, thứ tự ghi/audit hoặc mở transaction qua network I/O.
- Không truyền `ResultSet`, JDBC row-mapper hoặc callback đọc hàng lên service để lách ranh giới này. Repository trả projection có kiểu; service vẫn sở hữu policy và việc diễn giải dữ liệu nghiệp vụ.
- Truy vấn message/link của attachment nằm trong repository của support hoặc communication, theo chủ sở hữu schema. Attachment giữ lifecycle/manifest và transaction orchestration; các adapter kiểm quyền được giữ có chủ đích, không suy ra rằng module đã hoàn toàn độc lập chỉ vì tách SQL.
- Một cụm implementation dùng package-private có thể giữ cùng package để bảo vệ encapsulation. Không chuyển internals thành `public` chỉ để đạt hình thức chia tầng. Các cụm attachment, agent và diagnosis có ràng buộc này; chia nhỏ chúng cần kiểm tra constructor, method và nested type, không chỉ modifier của class.
- Các HTTP streaming adapters vẫn ở phía web/integration của luồng gọi; tên có hậu tố `Service` không tự chứng minh đó là domain logic. Không kéo servlet hoặc provider transport vào DTO, repository hay policy thuần.
- Test kiến trúc provider-free bảo vệ các ranh giới đã chuẩn hóa; compile toàn bộ main/test và hồi quy HTTP/transaction/serialization vẫn là gate bắt buộc khi đổi package. Test source-dependency không thay thế test hành vi hoặc chứng minh mọi module đã độc lập.

## 11. Cập nhật quyết định ngày 18/10/2026

### 11.1. Một Owner có thể sở hữu nhiều trại

Giữ subscription, quota, dữ liệu và quyền theo từng farm; không chuyển sang mua gói
theo tài khoản. Migration V111 bỏ giới hạn một Owner chỉ có một trại, vẫn giữ tối đa
một Owner cho mỗi trại. API tạo thêm trại có idempotency, xác minh email, quyền hiện
tại và giới hạn mặc định 5 trại/Owner; mặc định chưa bật tính năng.

Không sao chép khóa BYOK, usage, MCP grant hoặc Sync binding sang trại mới. Cùng
Owner không có nghĩa request hoặc token của trại A được phép dùng dữ liệu trại B.
Hạ giới hạn không xóa dữ liệu cũ; rollback không dựng lại unique index theo user khi
đã có dữ liệu đa trại. Contract, cấu hình và checklist đổi trại phía FE/mobile nằm ở
[multi-farm handoff](../api/multi-farm-ownership-handoff.md).

### 11.2. Payment boundary, chưa phải tích hợp đa cổng

Subscription dùng record nội bộ, `PaymentGateway` và registry theo merchant channel
chính xác. Adapter payOS tái sử dụng HTTP client và verifier hiện có. Reconcile lấy
channel từ đơn đã lưu, không dùng merchant mặc định mới; channel chưa đăng ký trả
503, không tự chuyển cổng hoặc gửi lại create khi kết quả chưa xác định.

Lượt này không đổi API, JSON lưu trữ, migration, VND hoặc mã đơn dạng số; không thêm
adapter giả VNPay/MoMo, refund hay webhook hợp nhất. Vì vậy chưa chấp nhận các đề
xuất V112 hoặc `paymentMethod` trong báo cáo gốc. Provider mới cần adapter và kiểm
chứng riêng, có thể cần thay contract/schema. Xem [payment handoff](../api/payment-boundary-handoff.md)
và [kết quả kiểm chứng](../superpowers/plans/2026-10-18-payment-boundary.md).

### 11.3. AI Gateway và MCP thay thế nhận định Gemini-only

Khi `app.ai.gateway.enabled=true`, `RoutingAiGateway` chọn route do operator cấu hình;
`SpringAiProviderModels` dùng Spring AI cho OpenAI, Anthropic và Google GenAI, cùng
adapter HTTP riêng cho DeepSeek. Khi Gateway tắt, nhánh Gemini cũ được giữ theo cấu
hình tương thích. Đây là cập nhật của quyết định ban đầu ở mục 9.1, không phải yêu
cầu loại bỏ transport cũ trong lượt sửa đa trại/thanh toán.

LLM không tự cấp quyền hoặc ghi nghiệp vụ. Agent/MCP tiếp tục dùng tool allowlist,
kiểm quyền hiện tại và proposal có phê duyệt người dùng. OAuth MCP không phải JWT
đăng nhập ứng dụng; Apps/URL elicitation không thay thế Secure Approval Link, phiên
Core và CSRF. BYOK/Hybrid là cấu hình riêng từng trại, không tự dùng key hệ thống
khi thiếu consent. Vision giữ pipeline riêng.

Nguồn contract: [AI Gateway/MCP](../api/ai-gateway-mcp-handoff.md),
[BYOK/Hybrid](../api/ai-byok-hybrid-handoff.md),
[MCP session/Apps](../api/mcp-session-apps-handoff.md). Các flag tùy chọn và nghiệm
thu provider/client thật vẫn theo runbook của từng miền.

## 12. Quy tắc khi kết hợp JPA và JDBC

JPA và JDBC dùng chung PostgreSQL/DataSource và transaction manager hiện có. Đây
là lựa chọn truy cập dữ liệu theo nghiệp vụ, không tự chứng minh hệ thống đã tách
CQRS hay cần đổi toàn bộ repository về một công nghệ.

- Application service sở hữu transaction, kiểm quyền và thứ tự khóa. Repository giữ
  SQL/mapping; command không tự mở connection hoặc tạo transaction manager riêng.
- Nếu JDBC cần đọc dữ liệu JPA vừa thay đổi, flush đúng điểm phụ thuộc trước khi
  chạy SQL. `flush` gửi thay đổi xuống DB nhưng **không commit**. Ví dụ tạo farm:
  `saveAndFlush` farm/membership trước enrollment và receipt trong cùng transaction.
- Theo chiều ngược lại, JDBC có thể làm entity đang được JPA quản lý trở nên cũ.
  Dùng projection truy vấn mới hoặc refresh có chủ đích; không dùng entity cache cũ
  để quyết định quyền sau khi chờ khóa. Không gọi `clear` tùy tiện làm mất thay đổi
  chưa flush. Đây là vấn đề thời điểm đồng bộ/cache, không đồng nghĩa dirty read.
- Giữ thứ tự khóa đã kiểm chứng của từng command. Sau khi chờ khóa, đọc lại trạng
  thái tài khoản, membership và tài nguyên cần bảo vệ; không thêm khóa chéo farm
  hoặc chỉ dựa vào `farmId` client gửi.
- Ghi nghiệp vụ, receipt và audit/outbox cần nguyên tử trong cùng transaction.
  Không dùng Redis làm bản ghi duy nhất để bảo đảm tính nguyên tử chống trùng.
- Không giữ transaction/khóa qua HTTP, SMTP, LLM hoặc storage I/O. Payment lưu
  intent trước, gọi provider ngoài transaction rồi ghi kết quả với token fence;
  không nối tất cả các bước vào một transaction dài.
- Test thay đổi ở các ranh giới này cần PostgreSQL thật: rollback không để dữ liệu
  dở dang, cạnh tranh có chờ khóa, thu hồi quyền trong lúc chờ và replay không ghi
  lại. Mock/unit hoặc test cấu trúc không thay thế các ca đó.

Receipt nghiệp vụ đã có [retention 90 ngày và tombstone](../operations/backend-operations-monitoring.md).
Ghi chú “chưa chốt retention” trong checkpoint mục 8 đã được thay thế; không xóa
khóa/hash để tái dùng command cũ sau cửa sổ replay.

## 13. Hardening sau review 22/10/2026

[Bàn giao hardening backend](../api/backend-architecture-hardening-handoff.md) mô tả
durable auth notices, payment recovery có lease/backoff/operator retry, typed
Operations persistence, batch availability và reminder có ngân sách mỗi tick.
Giữ PostgreSQL outbox/jobs, chưa thêm broker. Core vẫn là modular monolith với
các cạnh phối hợp domain được chỉ rõ; kiểm tra ArchUnit bổ sung generic/method
body/service phẳng, không biến các package hiện có thành module độc lập trên danh nghĩa.
Public REST nghiệp vụ giữ nguyên; API operator recovery mới chỉ dành SUPER_ADMIN.

## 14. Module boundary và kiểm chứng 23/10/2026

[Bàn giao module backend](../api/backend-module-boundaries-handoff.md) ghi lại
ownership của journal, proposal/tool, attachment, account/enrollment/capacity và
cattle intake effects. Giữ package-private ở các cohort nội bộ, tổ chức package
theo trách nhiệm thay vì tạo lớp thư mục đồng loạt. Test dùng cùng ownership;
chỉ fixture thật sự liên tính năng được chia sẻ trong testsupport.

Source và bytecode không còn chu trình giữa các domain đã rà; sáu import của
tenant/security/error kernel vẫn được chỉ rõ và có guard chống mở rộng. Không
coi kết quả này là domain-free common, deploy độc lập hoặc nghiệm thu HA.
