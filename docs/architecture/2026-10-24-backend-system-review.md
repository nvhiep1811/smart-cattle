# Rà soát toàn backend — 24/10/2026

## Kết luận và phạm vi

**Kết luận review ban đầu:** có 8 findings P2 cần sửa và regression
riêng. Chưa phát hiện P0/P1 được xác nhận trong lượt này; điều đó không chứng minh
hệ thống không còn lỗ hổng. Không sửa source, migration, cấu hình operator hoặc
stage/commit/push trong lượt review này.

**Cập nhật sau phê duyệt sửa:** F01–F08 đã được vá và regression tập trung đã xanh;
full Core 3.638 tests (26 skipped), build và validator artifact đều đạt. Xem
[bằng chứng khắc phục](2026-10-24-backend-findings-remediation.md).
Danh sách dưới đây giữ nguyên như hồ sơ phát hiện, không phải tám lỗi còn chưa vá.

Baseline: `40b421ede034bd8cb63ae1fd9d96f169d1e0e4e5`, nhánh
`refactor/backend-module-boundaries`, bao gồm cả thay đổi local staged/unstaged và
untracked thuộc backend. Index đang trống. Không bao gồm tài liệu luận văn,
diagram, dữ liệu train và nội dung dotenv/credential operator.

Phạm vi đã được sửa lại theo yêu cầu: **không chỉ B01–B04**. Kết luận trước đó về
hai vòng review và manifest 73 file chỉ áp dụng lát cắt B01–B04; không được dùng
làm chứng nhận toàn hệ thống. Manifest đó hiện tạm dừng.

## Phương pháp: hai vòng, có điều kiện thoát

1. **Vòng 1 — review source toàn backend theo nhóm:** ba reviewer độc lập, chỉ
   đọc, lần lượt phụ trách nghiệp vụ/dữ liệu; AI/MCP/billing; auth/chat/support/
   attachment/email. Agent chính kiểm Diagnosis/Vision và hạ tầng/CI/backup.
2. **Vòng 2 — xác nhận và loại false positive:** đối chiếu caller, validation,
   SQL/migration, các guard và test hiện có; hỏi lại reviewer về các tiền điều kiện
   chưa rõ; chạy reproducer số thập phân bằng đúng thư viện Jackson đã đóng gói.
   Những nghi vấn chưa chứng minh được reachability không được tính thành lỗi.

Đã kiểm kê/hash 1.777 file public source/test/contract/config, bao phủ 20 domain
Core. **Đây là kiểm kê phạm vi, không phải tuyên bố đã đọc thủ công từng dòng của
1.777 file.** Review tập trung các luồng quan trọng, biên quyền, giao dịch, replay,
quota, lifecycle và các phụ thuộc trực tiếp.

| Miền đã rà | Nội dung đối chiếu |
|---|---|
| Auth/Farm/Geo/Platform | Session, refresh/reset/passkey, verification/invitation, membership, nhiều trại, quản trị account |
| Catalog/Cattle/Operations/Reporting/Sales/Sync | Intake/movement/terminal state, cân/FCR, lịch/công việc, chăm sóc/điều trị/tiêm, correction/void, chi phí, báo cáo và sync |
| Agent/BusinessTool/AI settings | Provider routing/BYOK/failover, tools, proposal, delegated approval, bounded output, quota/replay |
| MCP/Subscription | OAuth/session/scope/farm binding, human approval, entitlement, payment evidence/settlement/recovery |
| Communication/Support/Attachment/Notifications/Email | Thành viên và tenant, reply/retry, private storage/scan/download, outbox, retention, thông báo |
| Diagnosis/Vision | Save/revocation/lease, private image, cleanup; service-token/body/image bounds, model lifecycle/readiness, scope policy |
| Gateway/Docker/Migrations/CI/Backup | Routing/transport, image/build perimeter, prod profile và roles, test runner, backup mã hóa và retention guards |

Context7 hỗ trợ đối chiếu tài liệu FastAPI/Docker chính thức. Graphify trả
`403 no_workspace`; không cấu hình lại tài khoản hoặc upload repository. Dùng
GitNexus và source để tiếp tục. Graph không bao phủ hết các lớp clinical untracked,
nên không dùng graph làm bằng chứng không có rủi ro.

## Findings đã xác nhận

Tất cả dưới đây là P2. “Xác nhận source” nghĩa là đã xác minh nhánh code và tiền
điều kiện; **không đồng nghĩa đã chạy regression tái hiện đầu-cuối**.

### F01 — Giữ quyền ghi support sau khi account admin bị vô hiệu hóa

- Vị trí: `services/core-service/src/main/java/com/smartcattle/core_service/domain/support/service/SupportTicketWorkflowService.java:60`
  (`replyAdmin`) và `domain/support/service/SupportConversationService.java:114`
  (`sendAdmin`, cùng source root).
- Request text-only lấy actor/quyền từ principal trước khi đợi lock farm/parent.
  Nếu một giao dịch khác disable admin trong lúc đợi, nhánh này không lock và đọc
  lại `users.enabled`/vai trò trước khi insert. Message và tác động giao dịch của
  nó vẫn có thể commit sau khi disable đã commit. Nhánh attachment có guard khác;
  không được suy guard đó bảo vệ nhánh text-only.
- Sửa hẹp: dùng guard account hiện tại và giữ lock tới commit, với thứ tự lock
  tương thích farm/parent và account administration; không chỉ thêm một lần đọc
  không khóa trước khi chờ.
- Regression cần có: request thực sự bị chặn tại lock parent, disable commit rồi
  giải phóng lock; nhận 403, không message/audit/notification/outbox mới.
- Bằng chứng: source/SQL/đường gọi; chưa chạy concurrency reproducer riêng.

### F02 — Mất độ chính xác BigDecimal khi đọc dữ liệu Operations

- Vị trí: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/shared/OperationsRepository.java:80`
  (`decode`); mapper tại `config/JacksonConfig.java:23`.
- `readTree` mặc định đi qua double trước khi chuyển sang DTO BigDecimal. Các
  cột giá/khối lượng/chi phí liên quan dùng `NUMERIC` không giới hạn scale; feed
  DTO không chặn input như `0.10000000000000001`. Đọc rồi PATCH chỉ đổi tên cũng
  có thể ghi lại giá đã bị làm tròn; tính chi phí có thể dùng số đã mất chính xác.
- Reproducer JVM dùng Jackson 2.21.7 của artifact đã chạy:
  `10000000000000000.01` trở thành `10000000000000000`; reader cấu hình chính xác
  riêng giữ nguyên giá trị. Đây là reproducer cơ chế parse, chưa phải HTTP/DB E2E.
- Sửa hẹp: reader/projection typed giữ decimal chính xác tại persistence boundary;
  không bật một cấu hình Jackson toàn cục mà chưa đánh giá tác động.
- Regression: create → GET → PATCH tên → actual → expense/Sync, giữ nguyên decimal;
  gồm medication trong giới hạn `@Digits` hiện có.

### F03 — Reason clinical hợp lệ nhưng không lưu được expense liên quan

- Vị trí: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/clinical/ClinicalRecordDtos.java:46`,
  `domain/operations/expense/SourceExpenseRepository.java:64` và
  `services/core-service/src/main/resources/db/migration/V7__expense_records.sql:13`.
- Contract cho reason tối đa 2.000 ký tự; void treatment chuyển nguyên reason sang
  `expense_records.void_reason VARCHAR(1000)`. Treatment có expense và reason
  1.001–2.000 ký tự qua validation nhưng giao dịch bị DB từ chối, rollback cả
  clinical/history/receipt.
- Sửa hẹp: migration mới nới cột tương thích contract; không cắt cụt lý do, không
  sửa migration đã áp dụng hoặc âm thầm hạ contract xuống 1.000.
- Regression: biên 1.000/1.001/2.000/2.001, atomicity, history và idempotent replay.
- Bằng chứng: DTO, caller và schema đã đối chiếu; chưa chạy DB reproducer riêng.

### F04 — Gemini/DeepSeek Gateway thiếu chặn byte trước deserialize

- Vị trí: `services/core-service/src/main/java/com/smartcattle/core_service/integration/ai/gateway/SpringAiProviderModels.java:148`
  (Gemini) và `:163` (DeepSeek).
- Hai nhánh tự dựng client nhưng không nối application-level bounded body như
  OpenAI/Anthropic. Kiểm tra text/function sau parse và `maxTokens` không thay thế
  giới hạn byte của toàn response envelope. Platform và BYOK cùng dùng factory
  này. Transport Gemini legacy có guard riêng, không bù cho Gateway.
- Sửa hẹp: cap trước parse cho cả hai adapter, gồm response không Content-Length
  và error body; bảo toàn timeout/failover/evidence và đóng resource đúng cách.
- Regression: local loopback trả body đúng biên/quá biên/chunked, không gọi provider
  thật; xác nhận không deserialize body quá giới hạn, không retry ngoài policy.
- Bằng chứng: source/client construction; chưa chứng minh OOM, không khẳng định
  mọi giới hạn nội bộ SDK đều vắng mặt.

### F05 — Conversation đầy vẫn gọi LLM trước khi chắc chắn thất bại

- Vị trí: `services/core-service/src/main/java/com/smartcattle/core_service/domain/agent/dialogue/AgentConversationService.java:88`,
  `AgentActionDraftService.java:112` và `AgentConversationRepository.java:159`.
- Với conversation đã đủ 100 messages, request mới vẫn admit/dispatch provider;
  chỉ tới persistence mới chặn `count > 98`. Người dùng không nhận kết quả, trong
  khi provider đã tốn lượt. Dùng key mới có thể lặp lại tình huống trong giới hạn
  throttle; completion không có kết quả không đồng nghĩa provider miễn phí.
- Sửa hẹp: preflight capacity sau phân loại replay, trước provider dispatch; vẫn
  giữ guard atomic cuối cho race 98 → 100. Không giữ transaction/row lock qua I/O.
- Regression: message/draft/delegated mới ở conversation đầy không gọi provider;
  replay thành công cũ vẫn chạy; hai request cạnh tranh tại 98 không vượt capacity.
- Bằng chứng: source flow và guard; chưa chạy provider-counter regression riêng.

### F06 — Chat/support chưa chặn kích thước JSON trước MVC

- Vị trí: `services/core-service/src/main/java/com/smartcattle/core_service/config/AuthRequestBodySizeLimitFilter.java:101`,
  `domain/communication/dto/FarmChatDtos.java:22` và
  `domain/communication/service/FarmChatService.java:133`.
- Các path chat/support chưa thuộc bounded-body filter. Danh sách target member
  chỉ có `@NotEmpty`; service copy/hash/sort trước khi kiểm tối đa 49 target.
  Parsing/validation diễn ra trước controller AOP rate limit, nên JSON lớn hoặc
  sai validation vẫn tiêu tài nguyên trước guard đó. Gateway có cap chung 50 MiB;
  đây không phải khẳng định ingress hoàn toàn không giới hạn.
- Sửa hẹp: mở rộng filter hiện có theo đúng paths/budget; `@Size` và cardinality
  check sớm, giữ nguyên payload hợp lệ và error envelope.
- Regression: known-length/chunked quá biên trả 413 trước MVC; max hợp lệ qua được;
  danh sách 50 target bị loại trước xử lý tập hợp/sort.
- Bằng chứng: filter/DTO/service/ordering; chưa benchmark hoặc chứng minh OOM.

### F07 — Public web origin có dấu slash được startup chấp nhận nhưng email từ chối

- Vị trí: `services/core-service/src/main/java/com/smartcattle/core_service/config/ProductionTransportValidator.java:77`,
  `domain/farm/service/FarmEmailVerificationService.java:149` và
  `domain/farm/service/FarmWorkerInvitationService.java:144`.
- `https://app.example.test/` là cấu hình được startup validator chấp nhận, nhưng
  regex ở verification/invitation từ chối. Đăng ký/cấp lời mời có thể trả 503;
  resend verification có thể bị che bởi response generic chống enumeration.
- Sửa hẹp: normalize và validate origin nhất quán tại một boundary, không tạo
  link double slash, không nới sang URL có path/query/fragment/userinfo.
- Regression: có/không slash cho startup, registration/resend và invitation;
  origin không hợp lệ vẫn fail closed.
- Bằng chứng: source/config contract; không đọc cấu hình riêng hoặc thử inbox.

### F08 — Save chẩn đoán kiểm lease bằng thời điểm trước khi đợi lock

- Vị trí: `services/core-service/src/main/java/com/smartcattle/core_service/domain/diagnosis/workflow/DiagnosisPersistenceService.java:90`
  (`finalizeSave`); invariant tại `domain/diagnosis/api/DiagnosisPreview.java:163`.
- `now` được caller lấy trước khi transaction đợi farm/actor/membership/preview/
  cattle locks. Nếu wait vượt save lease mà chưa bị attempt khác thay thế, bước
  `preview.complete(attemptToken, now)` vẫn coi lease còn hạn. Guard upload trong
  `finalizeMeteredPreview` đã đọc lại clock sau locks, nhưng save chưa làm tương tự.
- Sửa hẹp: đọc UTC clock hiện có sau các lock wait, dùng nhất quán lúc hoàn tất.
  Giữ nguyên chính sách quyền bị thu hồi và replay SAVED; không đánh đồng save
  lease với quyết định cho tác vụ đã được admit chạy qua preview expiry.
- Regression: giữ lock, tiến clock qua lease, giải phóng lock → stale attempt bị
  từ chối, không history/SAVED/cleanup thành công sai; replay và revocation giữ nguyên.
- Bằng chứng: source/state machine; chưa chạy DB lock-wait reproducer riêng.

## Chưa nâng thành finding / hardening riêng

- **H01 — Nested Docker secrets:** root `.dockerignore` hiện dùng `.env`, `.env.*`,
  `*.key`, `*.pem` thay vì globstar, trong khi web-admin Dockerfile copy cả thư mục
  app. Nên bổ sung loại trừ ở mọi cấp và test bằng synthetic context. Đây là rủi ro
  cấu hình có điều kiện; chưa xác nhận có secret nested hoặc image đã lộ secret.
  Cú pháp khác gitignore: xem [Docker build context](https://docs.docker.com/build/concepts/context/#dockerignore-files)
  và [Moby pattern matcher](https://github.com/moby/patternmatcher/blob/main/patternmatcher.go).
- **PayOS partial-payment/recovery:** source có thể conflict nếu reference của
  rejected partial event được dùng lại làm identity cho observation tổng đủ tiền.
  Chưa có bằng chứng provider thực sự tạo chuỗi top-up đó; fixture nhiều transaction
  hiện là UNDERPAID. Không coi là P2, không tự đổi settlement/replay policy.
  [PayOS API](https://payos.vn/docs/api/) xác nhận các trường aggregate, không đủ
  chứng minh scenario trên reachable.
- **Owner bị demote:** chưa có endpoint đổi Owner thành Worker; sửa role bằng SQL
  không chứng minh bypass reachable. Không nâng nghi vấn cache role thành finding.
- **Reset email:** vẫn dùng `EmailSender` đã chọn; Resend qua SMTP được hỗ trợ,
  `EMAIL_PROVIDER=resend` không tồn tại và bị từ chối. Không có provider-bypass.
- **Prod profile/readiness:** Compose production có `SPRING_PROFILES_ACTIVE: prod`
  tại dòng 136; AI readiness được Compose override. Không có hai lỗi này.

## Bằng chứng chạy và giới hạn

Các kết quả sau đã có từ snapshot B01–B04; không phải vừa chạy lại toàn suite
trong vòng review source này:

| Kiểm chứng | Kết quả thực tế |
|---|---|
| Full Core r3, kết thúc 24/10 09:48:16 +07 | 3.525 tests: 3.499 passed, 26 opt-in skipped, 0 failures/errors |
| Package Core + standalone validator | BUILD SUCCESS; executable artifacts đã tạo |
| Built validator artifact | 1/1, PNG/JPEG/PDF và dependency/temp perimeter |
| Core ↔ local Vision contract | 20/20; model deliberately disabled, không phải inference thật |
| Vision service / lean runtime | 85 + 4 passed ở checkpoint đã ghi |
| Architecture / CI runner | 12/12 và 25/25 |
| Backup provider-free / Compose contract | 41/41 và 5/5; dữ liệu/config giả |
| Decimal probe trong lượt review này | Tái hiện parser làm mất chính xác và scoped reader giữ số |

Source/test/runner digest 60 paths vẫn là
`eec8e68267ad601e8634da506ebaa31f1c101ff37e77a841b0f1714df3858618`.
Runtime test dùng JDK 23, bytecode target 21; không nhận là đã test runtime JDK 21.
Green regression không phủ các scenario mới F01–F08 và không xóa các finding này.

Không chạy mới: FE/mobile/browser/device acceptance; provider/payment/R2/scanner
thật; load/chaos/deployment; dependency/CVE hoặc image vulnerability scan đầy đủ.
Không đọc dotenv/private backup config, không đổi DB/container/bucket/scheduler.
Remote retention R2 vẫn cần conditional-delete capability/operator gate; không
được kích hoạt dựa trên kết quả fake tests. Production backup activation còn riêng.

## Thứ tự xử lý đề nghị và điều kiện chốt

1. F01 + F08: sửa authority/lease race và chứng minh bằng lock-wait tests.
2. F02 + F03: giữ chính xác dữ liệu và khớp contract/schema; migration mới an toàn.
3. F04 + F06: chặn tài nguyên trước parse; local bounded transport/request tests.
4. F05 + F07: tránh provider call vô ích, đồng bộ origin; test replay và email flow.
5. H01 là hardening nhỏ, có thể đi cùng nhóm perimeter nếu được duyệt. PayOS chỉ
   tiếp tục khi có contract/fixture đủ chứng minh, không tự mở scope thanh toán.

Sau khi được duyệt sửa: targeted RED→GREEN, một lần regression/build phù hợp trên
snapshot cuối, kiểm tra diff/contract/migration và staged impact rồi mới lọc/tách
commit. Không khởi động thêm vòng review rộng để tìm đủ số vòng. Nếu còn lỗi thật
hoặc kiểm chứng bị chặn, báo rõ thay vì tuyên bố sạch tuyệt đối.

Giữ Core modular monolith + Vision riêng; không thêm MQ/microservices hay rewrite
Clean Architecture. Các phát hiện trên cần boundary/guard/projection hẹp, không
cần tạo thêm hệ thống hoặc tách thư mục máy móc.
