# Shared Attachments Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Attachment JPEG/PNG/PDF dùng được trong farm chat, support conversation và ticket, có quyền theo resource, retry và cleanup bền vững.

**Architecture:** Module nội bộ Core; PostgreSQL lưu intent/manifest trước R2 PUT, worker DB-backed xử lý validation/scan và recovery. Bind file cùng transaction message/receipt; adapter storage riêng không thay namespace diagnosis. Không tạo file microservice hoặc broker.

**Tech Stack:** Java 21, Spring Boot 4.1.1, JDBC/PostgreSQL/Flyway, Redis guard, AWS S3 SDK/R2, PDFBox 3.0.7 đang có, JDK ImageIO, ClamAV nội bộ; Jackson 3 cho code JSON mới.

**Spec:** [Shared attachments — spec đã duyệt](../specs/2026-10-02-shared-attachments-design.md).

Trạng thái 03/10/2026: **A1–A7 source/fixture BE đã kiểm chứng; chưa activation deployment**.
Hồi quy source A/V để bàn giao: `16dd1427fb6240b0859d1a0d9197feca`,2097total/2074PASS/23opt-in skip/0failure/0error/exit0,
kết thúc13:08:58 UTC. Compose dev/prod + healthcheck PowerShell7 PASS51 mục; không bật deployment.
Full Core snapshot48h cuối `177bf069ae694ec6803edd08e30aeee4`:2019 tổng,
1996 thực thi PASS/23 opt-in skip,0 failure/0 error. Fixture/reservation sạch; không còn process test.
Evidence mới: R2/ClamAV thật7/7 PASS, gateway dev/prod2/2 PASS, final reviewer đã đóng;
sửa recovered-read có RED/GREEN29 test. Chữ ký48h được duyệt và kiểm chứng biên.
Xem [handoff](../../api/core-attachments-handoff.md) mục9 để phân biệt BE fixture với activation deployment.
Các số liệu snapshot trong những đoạn tiến độ dưới đây là lịch sử, không thay bằng chứng mới.
A5.1 hội thoại hỗ trợ và A5.2 ticket đã PASS; ticket focused29/29, toàn bộ Core
1.932 tổng/0 failure/0 error/14 opt-in skip =1.918 thực thi PASS.
Chưa bật attachment/worker deployment. Phần
[vaccination verification](2026-10-02-vaccination-verification-implementation.md) V1–V6 đã hoàn tất BE;
source A/V có liên kết migration và được bàn giao cùng nhau. Các checkpoint chưa hoàn tất bên dưới là lịch sử.

A6.1 đã có REST tenant/admin, metadata và download theo quyền message thực,
body counting, replay và rate/concurrency guard. Focused64/64 PASS; hồi quy Core
1.955 tổng/0 failure/0 error/14 opt-in skip =1.941 thực thi PASS trên snapshot A6.1.
A6.2 đã hydrate `FileSummary.downloadPath` theo tenant/admin và sửa CORS/expose filename,
kể cả lỗi503/413; focused65/65 PASS, trong đó2 test qua Core HTTP thật trên loopback.
Full Core trên snapshot này PASS:1.966 tổng/0 failure/0 error/14 opt-in skip =1.952 thực thi PASS.
Fixture attachment/reserved bytes đều0, các JVM test đã dừng; chưa coi A6 hoàn tất. Còn hard blocked-socket timeout,
timeout/limit parity direct Core–gateway và wiring private storage/scanner.
Không bật attachment hoặc worker trước các gate này và kiểm chứng provider A7.

## Global Constraints

- JPEG/PNG: 5 MiB/file, tối đa 20 triệu pixel, chỉ ảnh tĩnh; PDF: 10 MiB/file, tối đa 200 trang, không encrypted/embedded file/JavaScript/launch action.
- Attachment mỗi message/create: 5 file khác ID, tổng tối đa 20 MiB.
- Upload intent/draft chưa bind: 24 giờ; tombstone tối thiểu 30 ngày, không GC receipt trước chuỗi retry.
- Uploader chưa bind: tối đa 20 intent và 100 MiB; farm: 100 intent và 500 MiB. Tính cả reservation và object đang chờ xóa, không đếm BOUND vào hạn mức unbound.
- Rate IP + actor: intent 20/phút, upload 10/phút, download 60/phút, status 120/phút. Draft/create/cancel dùng nhóm intent; không cấp bucket actor riêng cho từng route để nhân hạn mức.
- 2 upload/actor, 4 upload/instance; 2 download/actor, 8 download/instance; 2 processing job/instance; parse 5 giây, scan 30 giây; signature database không cũ hơn 48 giờ (duyệt03/10).
- API `/api/v1`; metadata `ApiResponse`; binary download là ngoại lệ đã duyệt. Không lộ hash/key/URL R2; no-store, nosniff, download-only.
- `Instant` cho audit/lease/expiry; import đầu file, constructor injection. Không inline FQCN hoặc refactor cả auth/storage.
- Recheck live user/membership/parent trước replay và download. SUPER_ADMIN chỉ có đường support admin, không quyền chat/tiêm phòng.
- Không đổi `.env`, policy thương mại, metering AI, FE demo, hoặc hạ Spring Boot; không gọi R2/scanner trong DB transaction.
- Không commit/push tự động. Mỗi task kết thúc ở diff/test/review; nếu được yêu cầu commit sau này, chạy GitNexus detect_changes và stage đúng lát cắt.

## Review Focus

1. Lease hết nhưng PUT cũ còn unknown: không mở writer mới hoặc giải phóng reservation chỉ vì HEAD hiện absent — Task A2.
2. Content đổi kiểu/nội dung cùng key trong khi scan: không overwrite object và không replay success cho bytes khác — Task A2.
3. Parser bị kẹt/ClamAV bỏ qua do limit: timeout/skip không được coi CLEAN; child phải thực sự dừng — Task A3.
4. DTO thêm list rỗng làm hash receipt cũ đổi: text-only create/send vẫn replay, cùng key thêm file trả 409 — Tasks A4/A5.
5. Upload bị thu hồi quyền trước bind/download hoặc admin đoán ID: live resource authorization chặn, không trả signed URL — Tasks A1/A6.

---

## File map và interfaces chung

Workspace `D:/KLTN/smart-cattle`; paths dưới đây đều tương đối với root này.
Alias `J` = `services/core-service/src/main/java/com/smartcattle/core_service/`,
`T` = `services/core-service/src/test/java/com/smartcattle/core_service/`,
`M` = `services/core-service/src/main/resources/db/migration/`.
Trong Files, basename không lặp prefix thuộc cùng directory của file đứng
trước trong nhóm đó; migration mới nằm M, không tạo ở project root.
`J/domain/attachment/` sở hữu DTO, state, quyền, DB orchestration; `J/integration/attachment/`
sở hữu R2/scanner/validation. Không thêm generic object-store framework.

- `AttachmentModels.java`: `Purpose`, `State`, `AccessChannel {TENANT, ADMIN}`,
  `Caller(UUID userId, UUID farmId, AccessChannel channel)`,
  `Scope(UUID farmId, UUID uploaderId, Purpose purpose, UUID parentId, UUID draftId)`,
  `BindingTarget(UUID farmId, Purpose purpose, UUID parentId, UUID resourceId)`.
  Caller do controller/auth tạo; tenant header không phải bằng chứng quyền.
- `AttachmentDtos.java`: `DraftRequest(Purpose purpose)`, `DraftView(UUID id, Instant expiresAt)`;
  `IntentRequest(Purpose purpose, UUID parentId, UUID draftId, String fileName, String declaredMediaType, long expectedBytes)`;
  `Metadata(UUID id, State state, String fileName, String mediaType, Long sizeBytes, Instant expiresAt, String uploadPath, String statusPath, String downloadPath)`;
  `FileSummary(UUID id, String fileName, String mediaType, long sizeBytes, State state, String downloadPath)`;
  `UploadResult(Metadata attachment, boolean replay)`.
- Records nội bộ `StoredObject`, `ValidationResult`, `ScanResult` và enums phụ đặt
  trong interface storage/validation/scanner sở hữu chúng, không thêm package util chung.
- `AttachmentAuthorizer`: `Scope authorizeIntent(Caller caller, IntentRequest request)`;
  `void authorizeAccess(Caller caller, UUID attachmentId, boolean write)`.
  Implement qua domain adapter, fail closed cho purpose chưa đăng ký.
- `AttachmentIntentService`: `DraftView createDraft(Caller caller, String key, DraftRequest request)`;
  `Metadata create(Caller caller, String key, IntentRequest request)`;
  `Metadata get(Caller caller, UUID id)`; `Metadata cancel(Caller caller, UUID id)`.
- `AttachmentObjectStorage`: `void put(UUID farmId, UUID attachmentId, UUID attemptId, Path file, String sha256)`;
  `Optional<StoredObject> head(UUID farmId, UUID attachmentId, UUID attemptId)`;
  `InputStream open(UUID farmId, UUID attachmentId, UUID attemptId)`;
  `void delete(UUID farmId, UUID attachmentId, UUID attemptId)`.
  `StoredObject(long bytes, String sha256)` là nội bộ; digest metadata chưa đủ để tin client.
- `AttachmentUploadService`: `UploadResult upload(Caller caller, UUID id, String mediaType, InputStream body)`.
- `AttachmentValidation`: `Result validate(Path file, String declaredMediaType, long expectedBytes)`;
  `Result(Outcome outcome, String mediaType)`, outcome `VALID, REJECTED, UNAVAILABLE`.
  `AttachmentScanner`: `Result scan(Path file, long expectedBytes)`;
  result `CLEAN, MALWARE, UNAVAILABLE, INCOMPLETE`. Freshness/capability nằm trong adapter;
  chỉ enum và mediaType đi qua parser wire, không expose thông tin engine/hash ra API.
- `AttachmentBindingService`: `List<FileSummary> bind(Caller caller, BindingTarget target, List<UUID> ids)`
  trong transaction đang có; `Map<UUID,List<FileSummary>> listForResources(Caller caller, Purpose purpose, List<UUID> resourceIds)`
  batch theo page, không N+1. `List<FileSummary> bindDraft(Caller caller, BindingTarget target, UUID draftId, List<UUID> ids)`
  tiêu thụ draft và bind cùng transaction mở parent/message; không tách một port consume làm mất draft trước khi bind.
- `AttachmentWorker`: `int runOnce(Instant now)`; `AttachmentDownloadService`:
  `FileSummary describe(Caller caller, UUID id)` và `void transfer(Caller caller, UUID id, OutputStream output)`.
  Transfer đóng stream/permit trong finally, recheck trước mở R2.

Migrations: hiện source cao nhất V77. Khi thực thi chọn **next numeric version**
từ worktree mới nhất, không sửa migration đã áp; không cố định V78 nếu bị chiếm.
Tên suffix task A1 là `__shared_attachment_manifests.sql`, A4 là
`__farm_chat_attachment_links.sql`, A5 là `__support_attachment_links.sql`.

## Task A1: Intent/draft, reservation và quyền resource

**Files:** Create `J/domain/attachment/AttachmentModels.java`, `AttachmentDtos.java`,
`AttachmentRepository.java`, `AttachmentAuthorizer.java`, `AttachmentIntentService.java`,
`CommunicationAttachmentAuthorizer.java`, `SupportAttachmentAuthorizer.java`,
`J/config/properties/AttachmentProperties.java`, migration A1;
`services/core-service/scripts/test-attachments.ps1`;
`T/AttachmentIntentIntegrationTest.java`, `T/AttachmentMigrationIntegrationTest.java`.
Modify `services/core-service/src/test/resources/application.properties` để worker mới mặc định tắt.

**Interfaces:** Consumes CattleCommandGuard/live membership, existing conversation/ticket repositories;
produces models, authorizer, intent/get/cancel ports ở file map. Repository dùng JDBC như các miền hiện có.

- [x] **Step 1 — RED tests:** `reservesOnceBeforeAnyStorageCall`: cùng key/scope/payload tạo đúng một manifest và reservation; đổi bytes/purpose/key payload trả 409.
  `crossConversationAndAdminChatDenied`: khác participant/opener/farm, owner không participant, SUPER_ADMIN chat trả 403/404; repository không ghi.
  `capacityLastSlotHasOneWinner`: 20 intent/100 MiB actor hoặc 100 intent/500 MiB farm không vượt khi race; expectedBytes phải dương và trong trần loại file.
  `exclusiveParentOrDraft`: XOR parent/draft; create-purpose chỉ draft; replay sau revoke không trả dữ liệu.
  Viết runner test-only trước lượt RED để đưa test tới behavior cần kiểm chứng;
  không dựng production bean giả để test xanh. Thiếu type trước implementation là RED hợp lệ.

  ```java
  assertThat(replayed.id()).isEqualTo(created.id());
  assertThat(reservedIntentCount).isEqualTo(1);
  assertThat(storagePutCount).isZero();
  ```

- [x] **Step 2 — Run RED:** `pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run -Tests AttachmentIntentIntegrationTest,AttachmentMigrationIntegrationTest`.
  Failure phải do thiếu behavior/type/assertion, không tính script missing hoặc DB unavailable là RED.
- [x] **Step 3 — Implement:** schema `attachments`, `attachment_drafts`, `attachment_upload_attempts`, `attachment_capacity`, `attachment_command_receipts`;
  unique actor/scope/operation/key, tenant FK, check state/bytes/purpose. Reserve expectedBytes atomically; manifest commit trước bất kỳ network call.
  `app.attachments.enabled=false` mặc định; enabled yêu cầu ngân sách `storage-max-bytes` và `farm-storage-max-bytes` dương, không mặc định unlimited.
  Adapter quyền chỉ SELECT/lock resource, không gọi service send/create để tránh vòng dependency. ADMIN chỉ hai purpose support MESSAGE; không tạo draft thay user.
  Runner `-Run -Tests <string> [-LiveProviders]`: chỉ hai container có sẵn PostgreSQL 55432/smartcattle_test và Redis 16379/DB15;
  nạp secret trong bộ nhớ, restore env trong finally, schema fixture riêng, không reset DB/tạo container mới. PayOS/SMTP/provider mặc định tắt.
- [x] **Step 4 — GREEN/review:** cùng lệnh Step 2 PASS, tests >0 và report timestamp mới;
  migration upgrade giữ chat/ticket/diagnosis cũ. Kiểm tra diff không có secret/schema ngoài fixture; impact trước mọi symbol cũ sẽ sửa.

**A1 verification — 02/10/2026:**

- Migrations thực tế: V78 `shared_attachment_manifests` + V79 `attachment_actor_scope_integrity`.
  V78 đã chạy trên fixture nên giữ nguyên checksum, bổ sung V79 khi reviewer phát hiện thiếu FK receipt theo tenant/uploader.
- TDD RED ban đầu do thiếu type mới. Review độc lập phát hiện actor limit bị nhân theo farm và FK receipt draft thiếu scope;
  6 test tái hiện thất bại trước sửa, rồi 29/29 test A1 PASS, không skip.
- Trên snapshot cuối: 115/115 test attachment + farm chat + support conversation/ticket + profile auth/registration PASS.
  Lượt full Core trước hai sửa review: 1810 test, 0 failure/error, 13 opt-in skips; không coi đó là live-provider proof hay full-suite của snapshot cuối.
- V77 → V79 giữ nguyên nội dung chat/ticket và diagnosis đã lưu/object key. Fixture đã dọn: manifest/draft/attempt/receipt=0,
  reserved bytes=0, không còn schema upgrade tạm; hai container test và các schema test nền được giữ nguyên.
- Ngân sách actor áp dụng xuyên farm, không phải từng farm; draft rỗng có cap riêng 20/actor, 100/farm.
  Khóa global capacity hiện có serialize cả draft và intent. Không giải phóng dung lượng chỉ vì TTL/lease hết.
- A1 chỉ có port nội bộ; chưa có upload/download/API route hoạt động. Metadata chưa có media type đã xác minh,
  actual bytes hoặc đường dẫn upload/status/download (null). Module mặc định tắt; chưa sửa `.env`/OpenAPI/message contract.
- Reviewer đã đóng, Maven/Surefire đã thoát, không tạo container/worktree và không commit/push.

Lệnh kiểm chứng bản cuối:

```powershell
pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run
pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run -Tests 'Attachment*,FarmChat*,SupportConversation*,SupportTicket*,ProfileAuthorizationIntegrationTest,AuthRegistrationRouteIntegrationTest'
```

Evidence local (không đưa secret vào tài liệu): `.superpowers/attachments/b0441fc47b5043b9a3b3d44d7784e2c2`
và `.superpowers/attachments/878c611de867470f85f4c150de4fb4a1`.

## Task A2: Upload immutable, recovery và cleanup

**Files:** Create `J/domain/attachment/AttachmentUploadService.java`, `AttachmentRecoveryService.java`,
`AttachmentWorker.java`, `AttachmentConcurrencyGuard.java`,
`J/integration/attachment/AttachmentObjectStorage.java`, `R2AttachmentObjectStorage.java`,
`AttachmentStorageConfiguration.java`; tests `T/AttachmentUploadIntegrationTest.java`,
`T/AttachmentRecoveryIntegrationTest.java`, `T/integration/attachment/R2AttachmentObjectStorageTest.java`.
Modify A1 repository/properties và `J/common/exception/ErrorCode.java` theo impact.

**Điều chỉnh triển khai:** thêm `J/domain/attachment/AttachmentUploadJournal.java` cho
các transaction ngắn; không sửa lớp A1 hoặc legacy storage chỉ để mở rộng lifecycle.
Dùng ErrorCode sẵn có ở port nội bộ; lỗi/API chuyên biệt được chốt ở A6. Migration
thực tế V80 `attachment_upload_recovery`, giữ nguyên V78/V79 đã áp dụng. Thêm tests
`AttachmentConcurrencyIntegrationTest`, `AttachmentCrashRecoveryIntegrationTest` và
helper test-only `AttachmentCrashWriterMain`.

**Interfaces:** Consumes A1 Scope/reservation/authorizer; produces upload/storage/worker ports.
Attempt ID/key và digest/expectedBytes là DB manifest, không caller-supplied S3 options.

- [x] **Step 1 — RED tests:** `dbFailureMeansZeroPuts`, `changedReplayBytesCannotOverwrite`,
  `putSucceedsFinalizeAndDeleteFailStillHasManifest`, `expiredLeaseDoesNotPermitSecondWriter`,
  `latePutCannotEscapeCleanup`, `absentHeadWithUnknownWriterKeepsReservation`.
  Race `cleanupVsBindSingleWinner` kiểm ở A4 khi typed binding đã có; A2 chỉ chứng minh
  worker không cleanup manifest BOUND, không thay thế kiểm thử bind thật.
  Assert fake-storage PUT count/key, durable attempt state, bytes counters và tombstone; terminal malware/expiry khác temporary outage.

  ```java
  assertThat(storagePutCountAfterConflictingRetry).isEqualTo(1);
  assertThat(durableAttemptExistsAfterFinalizeAndDeleteFailure).isTrue();
  assertThat(reservedBytesAfterUnknownWriterAndAbsentHead).isEqualTo(expectedBytes);
  ```

- [x] **Step 2 — Run RED:** runner `-Run -Tests AttachmentUploadIntegrationTest,AttachmentRecoveryIntegrationTest,R2AttachmentObjectStorageTest`;
  use injected local fake R2 and deterministic clock/latches, expected assertion failure.
- [x] **Step 3 — Implement:** spool giới hạn bytes thực trước PUT, SHA-256 server tính, file/temp path UUID trong root riêng;
  extension/type/actualBytes phải khớp intent. Không readAllBytes hoặc log filename/body.
  Keys `farms/<farmUUID>/attachments/<attachmentUUID>/<attemptUUID>.bin`; key đã có không overwrite.
  Claim/renew/finalize bằng attempt/version fence, reserve giữ nguyên khi unknown. R2 call deadline 60s, upload request deadline 120s, lease 3m;
  recovery grace ít nhất 5m nhưng **grace/HEAD absent không đủ chứng minh writer unknown đã dừng**.
  Reconcile từng manifest/attempt; unknown phải giữ task/reservation và cảnh báo, không auto GC hoặc cấp writer mới.
  Cleanup chỉ đánh DELETED/release bytes khi writer fence đóng và object absence được xác nhận; tombstone được worker kiểm lại khi có late completion.
  Retry 30s exponential capped 1h, không drop sau max attempts; batch 20, poll 30s, lease/fence, shutdown đóng executor/stream/permits.
  Redis actor permits có renewal/expiry gắn deadline, không fail-open khi Redis lỗi; instance semaphore cho I/O. Workers DB-backed, không fire-and-forget.
- [x] **Step 4 — GREEN/review (core):** tests PASS; fixture kill writer trước ACK và tạo recovery service mới từ DB durable;
  không mở rộng adapter regex hoặc queue diagnosis. Restart toàn Core/worker và R2 thật vẫn là gate A7,
  không suy từ fixture filesystem. Unknown-write/late-PUT đã có bằng chứng giữ reservation;
  không khẳng định cleanup hoàn tất chỉ từ DELETE response.

**A2 status/evidence — 02/10/2026 (core đã kiểm chứng, chưa activation):**

- 30/30 test upload/recovery/Redis guard/R2 SDK adapter PASS sau review fixes:
  `.superpowers/attachments/a045a43ded0843c7b2237f8ded5e0786`.
  Hai test bổ sung sau đó tái hiện thiếu deadline trong spool trickle và body chưa đóng
  khi module disabled; đã sửa và pass trong full Core trên snapshot cuối bên dưới.
- Reviewer độc lập đã đóng sau khi trả 3 P2. Test RED xác nhận nhánh chưa dispatch
  bị giữ reservation và xóa spool sớm lúc timeout; test blocked read xác nhận recovery
  không đóng stream. Sửa bằng CLAIMED/WRITING handshake, FENCED chỉ cho writer chắc chắn
  chưa gọi storage; giữ ownership spool đến khi task thật sự kết thúc, abort SDK body
  và kiểm deadline trong vòng đọc. Không dùng timeout/lease/HEAD absent để chứng nhận
  writer đã dispatch kết thúc.
- ACK writer được commit riêng trước finalize. Finalize/DELETE cùng thất bại vẫn còn
  manifest/attempt và reservation để retry; retry backoff 30s đến 1h, không bỏ task
  sau max attempts. Worker lấy batch20; module/worker mặc định tắt.
- V1 một attempt/key cho mỗi intent; replay so bytes/hash server tính, không PUT lại.
  Adapter dùng [R2 conditional PUT](https://developers.cloudflare.com/r2/api/s3/api/)
  `If-None-Match: *`, không tự retry PUT ở SDK, bucket private phải cấu hình riêng,
  không fallback sang diagnosis. Chưa xác minh bucket/permission provider thực tế.
- I/O upload/recovery deadline mặc định120s, có thể cấu hình nhỏ hơn (không lớn hơn)
  qua `app.attachments.upload-deadline` / `recovery-deadline`; R2 call60s, lease3m,
  grace5m. Redis actor semaphore2/instance upload4; recovery2. Permit được giữ tới
  khi tác vụ thật sự kết thúc, kể cả sau deadline; Redis outage không fail-open.
- File kết thúc ở QUARANTINED, không READY hoặc HTTP download; A3 scanner/parser còn
  chưa có. Cleanup-vs-bind **thực tế** cần A4 typed binding, không coi test BOUND state
  hoặc row locking hiện tại là bằng chứng message bind hoàn chỉnh.
- Native fixture + upload: 14/14 PASS, không skip/failure/error,
  `.superpowers/attachments/3d5f1648ab6b4eb9a1122feb85ba34df`.
  Fixture khởi chạy/kết thúc đúng một JVM sở hữu riêng: PUT vào filesystem giả hoàn tất,
  kill trước ACK; tạo recovery service mới đọc DB durable và object giả đã lưu.
  QUARANTINED vẫn giữ bytes, writer_closed_at vẫn NULL; cancel không DELETE/release
  dựa trên timeout. Đây không phải chứng minh R2 thật hoặc restart toàn Core/worker.
- Storage private thiếu cấu hình bị từ chối trước claim; không tạo unknown writer.
  Đã tái hiện RED và pass trong 13 ca upload. DevTools chỉ tắt trong JVM fixture để
  tránh restart main với tham số Spring thay vì UUID; không đổi runtime ứng dụng.
- Full Core trên snapshot mới nhất: exit0, **1.851 test, 0 failure/error, 13 opt-in skip**;
  `.superpowers/attachments/650704410dbf43969b9709d992a21734`.
  Riêng attachment A1/A2: 63 test, không failure/error/skip.
  Skip không được tính là kiểm thử provider thật. Read-only check sau suite xác nhận
  attachment manifests/drafts/attempts/receipts/reserved bytes và upgrade schemas đều0.
  Hai JVM Maven/Surefire của lượt full đã thoát; child crash fixture kết thúc trong finally;
  reviewer đã đóng. Không tạo container/agent mới hoặc kill process dùng chung.
  A7 còn gate provider/scanner thật; chưa bật module, sửa .env/OpenAPI hay commit.

## Task A3: Parser budget và scanner fail-closed

**Files:** Create `J/integration/attachment/AttachmentValidation.java`, `AttachmentValidationMain.java`,
`BoundedProcessAttachmentValidation.java`, `AttachmentScanner.java`, `ClamAvAttachmentScanner.java`,
`AttachmentProcessingConfiguration.java`; `J/domain/attachment/AttachmentProcessingService.java`;
`T/integration/attachment/AttachmentValidationTest.java`, `AttachmentParserProcessTest.java`,
`AttachmentParserFixtureMain.java`, `ClamAvAttachmentScannerTest.java`, `AttachmentValidatorArtifactTest.java`,
`T/AttachmentProcessingIntegrationTest.java`.
Modify worker/upload journal; `services/core-service/pom.xml` cho packaging helper, không nâng library ngoài scope;
`services/core-service/Dockerfile` để đóng gói helper chạy non-root.

**Interfaces:** Consumes stored QUARANTINED attempt từ A2; produces bounded Result/Outcome ports.
Processing service `boolean process(UUID attachmentId, UUID attemptId, long leaseVersion)` chỉ READY khi cả hai thành công và lease còn hiệu lực.

- [x] **Step 1 — RED tests:** `rejectsActiveEncryptedAndOver200PagePdf`, `rejectsTruncatedAnimatedAndPixelBombImages`,
  `killsParserAfterFiveSecondsAndDeletesSpool`, `parserExitOrOomNeverReady`,
  `staleDbIncompleteScanOrTimeoutKeepsQuarantine`, `malwareRejected`, `cleanForAllThreeFormatsReadyOnce`.
  Mock parser reply chỉ tối đa 4 KiB; scanner reply malformed/too long là UNAVAILABLE/INCOMPLETE, không CLEAN.

  ```java
  assertThat(metadataAfterStaleScanner.state()).isEqualTo(State.QUARANTINED);
  assertThat(ProcessHandle.of(parserPid).map(ProcessHandle::isAlive).orElse(false)).isFalse();
  ```

- [x] **Step 2 — Run RED:** từ core-service: `mvn -q "-Dtest=AttachmentValidationTest,AttachmentParserProcessTest,ClamAvAttachmentScannerTest" test`;
  integration qua runner `-Run -Tests AttachmentProcessingIntegrationTest`; không gọi scanner/provider thật ở unit test.
- [x] **Step 3 — Implement:** ImageIO kiểm dimensions/static format trước decode; PDFBox 3 đang có, kiểm object/action graph chứ không chỉ catalog JavaScript;
  không đọc external URL, execute action hoặc tạo preview trong v1. Validate decompression/format end markers, reject cấu trúc ngoài policy.
  Parser trong child JVM ngắn hạn: helper classifier JAR + PDFBox runtime deps được Maven đóng gói;
  `ProcessBuilder` argument list, không shell, không kế thừa secret env. `-Xmx256m`, direct memory 32m, 5s wall deadline, tối đa 2 child/instance;
  destroy/force/wait ở finally, output cap 4 KiB và chỉ enum/mediaType, riêng temp quota. Đây là budget process, không sandbox OS hay chứng minh an toàn tuyệt đối.
  Helper JAR chỉ chứa AttachmentValidationMain + nested helper classes và PDFBox runtime dependencies riêng;
  không boot Spring/context hoặc đưa credentials vào process args/env. Wire result qua enum/mediaType bounded, không serializing app DTO.
  Docker COPY app JAR chính xác thay wildcard `target/*.jar` trước khi thêm helper; local Windows và Docker đều có parser-classpath config server-owned.
  ClamAV TCP INSTREAM nội bộ, socket deadline 30s, stream cap 10 MiB, bounded reply; loaded signature timestamp <=48h và capability probes;
  incomplete/skipped/limit/error không READY. Malware REJECTED; outage QUARANTINED retry, hết TTL cleanup theo A2.

  Ruling A3: giải nén PDF tối đa 64 MiB cộng dồn tại output từng filter (tính cả trung gian),
  tối đa 4 filter/stream và predictor row 1 MiB. PNG kiểm IDAT liền nhau, kết thúc zlib và
  số byte scanline chính xác, gồm Adam7. JVM vẫn là lớp containment cho parser/codec internals.
  Managed clamd cần `TZ=UTC`, bật `AlertExceedsMax`, scan PDF/archive và budget decoded-file/scan
  không quá 64 MiB để capability probe phát hiện skip. Chỉ test loopback protocol ở A3;
  A6 cấu hình container/private networking, A7 kiểm chứng engine/database thật.
- [x] **Step 4 — GREEN/review:** cùng commands PASS; `mvn -q -DskipTests package` kiểm helper artifact;
  process test xác nhận child PID đã kết thúc sau timeout/test. Không dùng Future.cancel làm bằng chứng parser dừng.

**A3 verification — 02/10/2026:**

- TDD và review độc lập đã tái hiện/sửa: PNG IDAT/zlib thừa; PDF giải nén/phình lớn ở filter trung gian;
  attachment hết TTL trong lúc finalize chờ DB lock. Parser JVM chết thật sau timeout/OOM/close;
  hai child chiếm đủ slot thì child thứ ba bị từ chối. PNG thường/Adam7, indexed/gray/16-bit/RGBA vẫn được chấp nhận.
- Snapshot Java cuối: 178 test liên quan attachment/chat/support/auth, 0 failure/error, 1 skip artifact opt-in
  → **177 test thực chạy PASS**. Evidence `.superpowers/attachments/360485e7af4a439da154831611138df8`.
  Đây là hồi quy liên quan, không phải full Core mới hay live-provider proof.
- JAR helper chạy thực cho PNG/JPEG/PDF và allowlist không có Spring/application config PASS.
  Build lặp không `clean` từng gây mất Main do tái dùng Boot JAR; bật `maven-jar-plugin.forceCreation`
  và tắt execution Shade mặc định kế thừa từ Boot parent để không đóng gói dependencies hai lần.
  **Hai lượt package + artifact layout/runtime test liên tiếp cuối PASS** (`a3-package-layout-final-{1,2}.log`,
  `a3-artifact-layout-final-{1,2}.log`). Main JAR 119,781,858 bytes; helper 3,828,084 bytes;
  không Spring/PDFBox dependency class nào bị copy vào lớp application của Boot JAR.
  Đã dọn đúng `core-service-0.0.1-SNAPSHOT-shaded.jar` và `dependency-reduced-pom.xml` do execution dư sinh ra;
  build không tạo lại hai file này. Spring Boot vẫn 4.1.1; không nâng dependency nghiệp vụ.
- Dockerfile COPY riêng app/helper chính xác, giữ image/non-root cũ. Chưa build/run image hay ClamAV container ở A3.
  Local Windows dùng classpath tuyệt đối tới helper JAR; Docker đã có `/app/attachment-validator.jar`.
- Worker DB-backed dùng V80 lease/token/version; không migration mới, không đổi checksum V78–V80.
  Processing service thuộc domain; validation/scanner thuộc integration. Không R2/parser/scanner trong DB transaction.
- Fixture cuối: manifests/drafts/attempts/receipts/reserved bytes và upgrade schemas đều 0; JVM test thoát,
  reviewer đã đóng, container/schema nền giữ nguyên. Không `.env`, OpenAPI, FE, commit/push hay provider calls.
- Để enable còn A4/A5 binding, A6 HTTP/config/private networking và A7 ClamAV/R2 thật/full regression.
  Quarantine/retry không được coi là file đã dùng được hoặc scanner CLEAN.

Nguồn kỹ thuật: [Maven classifier/filtering](https://maven.apache.org/plugins/maven-shade-plugin/examples/includes-excludes.html),
[Jar forceCreation khi có post-processing](https://maven.apache.org/plugins/maven-jar-plugin/jar-mojo.html#forceCreation),
[PDFBox 3.0.7 filter buffering](https://github.com/apache/pdfbox/blob/3.0.7/pdfbox/src/main/java/org/apache/pdfbox/filter/Filter.java).

## Task A4: Farm chat bind, file-only và replay cũ

**Files:** Create `J/domain/attachment/AttachmentBindingService.java`, migration A4;
`T/FarmChatAttachmentIntegrationTest.java`, `T/AttachmentBindingRaceIntegrationTest.java`.
Modify `J/domain/communication/FarmChatDtos.java`, `FarmChatService.java`, `FarmChatRepository.java`;
existing `T/FarmChatTransactionIntegrationTest.java` để fixture cleanup đúng các FK mới.

**Interfaces:** Consumes A1–A3 READY + binding/listForResources ports; produces message `attachments: List<FileSummary>`.
`MessageRequest(String content, List<UUID> attachmentIds)` có constructor tương thích `MessageRequest(String content)` cho callers nội bộ.

**Điều chỉnh triển khai:** migration thực tế V81. Farm chat send không có JSON receipt/hash riêng:
message bất biến + unique `(conversation_id,sender_membership_id,command_key)` là replay record.
So sánh content chuẩn hóa và ordered attachment links; không sửa hash của conversation-create.
Mapper repository và cleanup của fixture text-only cũ không cần sửa: constructor Message cũ trả `attachments=[]`;
fixture attachment mới dọn links/bindings/manifest/message đúng thứ tự trong một transaction.
Giữ insertMessage/sequence trong transaction farm+parent cũ; bind cùng transaction lấy capacity/sorted manifest locks,
không tách allocator hoặc gọi mạng. Failure sau một phần bind rollback cả sequence/message/link/state.

**Kiểm chứng A4 — 03/10/2026:** HTTP RED đã tái hiện ignored IDs, file-only, conflict order và thiếu response metadata.
17/17 test đầu (gồm ba race thật PostgreSQL) PASS; lượt bổ sung 19 test có một kỳ vọng sai trong fixture DB lỗi P0001
(phải là 500, không phải 409), đã chỉnh mà không thay handler nghiệp vụ. Full Core trên snapshot cuối:
**1.894 test, 0 failure/error, 14 opt-in skip → 1.880 test thực chạy PASS**.
Trong đó 11 test farm-chat attachment + 3 test race + 5 test transaction cũ đều PASS;
JDBC spy quan sát một batch query thực cho nhiều message, không giả lập kết quả.
Evidence `.superpowers/attachments/f27a484b8947425c9c2f59914022b00b`.
Check sau suite: manifest/draft/attempt/receipt/binding/chat-link/reserved bytes/upgrade schemas đều 0;
JVM test 30668 đã thoát, container/schema fixture nền giữ nguyên. Không live provider/Docker build hoặc commit/push.
`downloadPath` vẫn null cho đến A6; support, HTTP ingress/download, live private R2/ClamAV và handoff còn A5–A7.

- [x] **Step 1 — RED tests:** `fileOnlyReturnsEmptyStringAndFiveFilesMax`, `twentyMiBTotalAndUniqueIds`,
  `sameKeyDifferentOrderConflict`, `legacyTextReceiptStillReplays`, `rollbackKeepsReadyAndSequence`,
  `revokedParticipantCannotBindOrReplay`, `pagedMessagesBatchLoadsAttachments`.
  Replay cùng ID sau BOUND không bị lỗi vì chỉ còn READY được phép bind mới; replay kiểm quyền trước, không rebind.

  ```java
  assertThat(fileOnlyMessage.content()).isEmpty();
  assertThat(fileOnlyMessage.attachments()).hasSize(5);
  assertThat(replayedMessage.id()).isEqualTo(fileOnlyMessage.id());
  ```

- [x] **Step 2 — Run RED:** HTTP RED trước production binding; race tests bổ sung sau implementation là verification,
  không gọi là RED riêng. Lượt filtered A4/race/transaction ban đầu PASS; full Core cuối bao gồm toàn bộ 19 test này PASS.
- [x] **Step 3 — Implement:** content normalized như cũ; file-only `""`; cả content và IDs rỗng trả 400.
  `attachment_bindings` có attachment_id PRIMARY KEY + farm/purpose immutable. Typed farm-chat link table
  FK message/conversation/farm và (attachment_id,purpose) tới binding; check purpose FARM_CHAT_MESSAGE.
  A5 thêm typed support links, V4 thêm evidence links theo cùng invariant; không generic resourceId thiếu FK.
  Một attachment không thể có hai binding khác purpose/resource; position giữ thứ tự IDs.
  Farm -> parent -> attachment UUID sort -> message/receipt locks; counter unbound chuyển stored BOUND không mất tổng bytes.
  Trong cùng transaction insert sequence/message/bind/receipt; DB rollback không làm READY bị mất.
  Replay so content + ordered bound IDs; nhánh không attachment giữ receipt cũ và response defaults [];
  create conversation text/initialMessage giữ nguyên, không thêm draft hoặc message rỗng.
  Page hydrate attachments một query, không gọi GET file cho từng message.
- [x] **Step 4 — GREEN/review:** full Core và toàn bộ named tests PASS, existing create/direct/group flow unchanged;
  race bind-vs-cleanup và attempts dùng lại file ở resource khác bị chặn bởi DB + service.

## Task A5: Support reply và attachment trong message mở đầu

Tiến độ: A5.1 conversation và A5.2 ticket đều đã kiểm chứng: opening draft/reply/admin,
ordered replay, phân quyền, paging, email/notification và RESOLVED/CLOSED giữ nguyên.
A5.2 focused 29/29 PASS; full Core 1.932 tổng/0 failure/0 error/14 opt-in skip
=1.918 thực thi PASS, gồm19 test ticket attachment mới. Bằng chứng đầy đủ trong ledger.
Không có provider thật/enablement/commit; A6/A7 vẫn còn.
Preflight ticket: source hiện chưa tạo row message mở đầu, reply dùng `version+1`; cần bổ sung
resource mở đầu mà không dịch sequence/version cũ hoặc làm replay text-only mất tương thích.

Ruling A5.2: V83 chỉ bổ sung `OPENING` sequence0 cho create có attachment;
không backfill, không đổi lịch sử text-only/version/reply sequence. Uniqueness
command phân biệt OPENING/MESSAGE; Detail chứa opening files, page chứa opening
nếu có. Ticket-specific SQL nằm trong `TicketAttachmentBindings` để không sửa
hai nhánh chat/conversation dùng chung đã được kiểm chứng.

**Files:** V82/V83; `T/SupportAttachmentIntegrationTest.java`, `T/SupportAttachmentTransactionIntegrationTest.java`,
`T/TicketAttachmentFixture.java`, `T/TicketAttachmentIntegrationTest.java`,
`T/TicketAttachmentTransactionIntegrationTest.java`, `T/TicketAttachmentDisabledIntegrationTest.java`;
`J/domain/attachment/TicketAttachmentBindings.java`, `J/domain/support/SupportTicketAttachmentService.java`.
Modify `J/domain/support/SupportConversationDtos.java`, `SupportConversationService.java`, `SupportConversationAdminService.java`,
`SupportConversationRepository.java`, `SupportTicketDtos.java`, `SupportTicketService.java`, `SupportTicketRepository.java`,
`SupportTicketWorkflowDtos.java`, `SupportTicketWorkflowService.java`, `SupportTicketWorkflowRepository.java`;
binding/authorizer và các fixture support transaction liên quan.

**Interfaces:** Consumes A4 binding and ordered replay; CreateRequest/Content thêm optional draft+IDs;
send/reply nhận optional IDs, response Message thêm attachments. Thêm `SupportConversationDtos.CreateContent`
riêng nếu cần giữ create @NotBlank mà send cho file-only; controller create chuyển đúng DTO, không dùng một validator lỏng cho cả hai.

- [x] **Step 1 — RED tests:** `supportOpeningMessageConsumesDraftAtomically`, `createStillRequiresText`,
  `foreignDraftCreatorOrPurposeDenied`, `sameDraftCannotCreateTwoParents`, `resolvedOrClosedRulesNotBypassed`,
  `adminSupportCanAttachButCannotReadChat`, `legacyCreateHashesUnchanged`, `createReplayAfterDraftConsumedSucceeds`.
  Verify email/notification/sequence chỉ một lần, payload khác key cũ trả 409.

  ```java
  assertThat(openingMessage.attachments()).hasSize(1);
  assertThat(openingMessageCountAfterReplay).isEqualTo(1);
  assertThat(emailEventCountAfterReplay).isEqualTo(1);
  ```

- [x] **Step 2 — Run RED:** conversation evidence retained from A5.1; ticket RED selector
  `TicketAttachmentIntegrationTest,SupportTicketTransactionIntegrationTest,SupportTicketWorkflowTransactionIntegrationTest`.
  Final regression includes all SupportAttachment/TicketAttachment suites, existing support transaction/
  notification/email tests and chat attachment/race suites; full Core `-Run -Tests '*'` is the completion gate.
- [x] **Step 3 — Implement:** DTO constructors/receipt canonical compatibility cho empty list/draft;
  luôn cần text khi create, IDs phải cùng owned purpose draft. Bind chính opening message và consume draft cùng transaction parent+receipt.
  Replay receipt trước precondition draft còn OPEN, nhưng sau live auth; không tái tiêu thụ draft hoặc trả file chưa được phép.
  Existing member/admin support rules và state progression giữ nguyên; admin không tự gửi thay creator.
  Với ticket Detail hiện không có opening-message ID, repository resolve ID chính xác, expose opening attachments trong Detail thêm field;
  không bind file vào ticket abstract rồi bỏ qua message ACL. DB constraints content chỉ-file được điều chỉnh ở migration A4/A5, không xóa check vô điều kiện.
- [x] **Step 4 — GREEN/review:** commands PASS; regression full support notification/email fixtures không gửi SMTP thật;
  check farm locks trước parent cho cả đường admin mới, không ngầm đổi toàn bộ lock order auth.

## Task A6: REST ingress/download và vận hành private

**Files:** Create `J/domain/attachment/AttachmentController.java`, `AttachmentAdminController.java`,
`AttachmentDownloadService.java`, `AttachmentReadService.java`, `AttachmentDownloadSlots.java`,
`AttachmentHttpSupport.java`, `AttachmentHttpRateLimiter.java`, `J/config/AttachmentRequestBodyLimitFilter.java`,
`T/AttachmentHttpIntegrationTest.java`, `T/config/AttachmentRequestBodyLimitFilterTest.java`,
`T/FarmChatAttachmentHttpIntegrationTest.java`, `T/domain/attachment/AttachmentDownloadSlotsIntegrationTest.java`,
`T/AttachmentRuntimeConfigurationTest.java`;
`infrastructure/clamav/clamd.conf`, `healthcheck.sh`.
Modify `J/config/WebSecurityConfig.java` nếu matcher cần, application properties,
`.env.example`, dev/prod Compose, `infrastructure/nginx/nginx.conf`, `nginx.prod.conf`.

**Interfaces:** A1/A2 intent/upload + A6 describe/transfer. Tenant `/attachments`/`/attachment-drafts`;
ADMIN `/admin/attachments` aliases upload/get/cancel/download chỉ support MESSAGE, @PreAuthorize SUPER_ADMIN.
Không thêm admin draft; purpose quyền quyết định bởi server channel, không JSON.

- [ ] **Step 1 — RED tests:** `anonymousAndForeignDownloadDenied`, `binaryHeadersAndNoSignedUrl`,
  `chunkedOverLimitRejectedBeforeStorage`, `intentJsonOver16KiBRejected`, `disabledModuleDoesNotBreakTextChat`,
  `boundBudgetRequiredWhenEnabled`, `disconnectReleasesPermitAndClosesR2`, `directCoreAndGatewayLimitsMatch`.

  ```java
  assertThat(downloadResponse.getHeader("Cache-Control")).isEqualTo("no-store");
  assertThat(downloadResponse.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
  assertThat(oversizedChunkedResponse.getStatus()).isEqualTo(413);
  ```

- [ ] **Step 2 — Run RED:** unit filter từ core-service `mvn -q "-Dtest=AttachmentRequestBodyLimitFilterTest" test`;
  runner `-Run -Tests AttachmentHttpIntegrationTest,AttachmentRuntimeConfigurationTest`.
- [ ] **Step 3 — Implement:** POST metadata 201, new upload 202, finished replay 200, in-flight duplicate 409,
  pending metadata 200, unsupported415/oversize413/notReady409/down503/rate429; no partial binary JSON after headers sent.
  Binary body hard upper10 MiB cả declared/chunked; after authorized intent enforce JPG/PNG5 MiB và exact bytes;
  metadata JSON16 KiB. Filter byte counting không cache10MiB trong RAM; request timeout/stream spool và disconnect cleanup.
  Guard write endpoints live; GET file BOUND only, filenames strip control/path/header chars, Content-Disposition safe encoding.
  Map ATTACHMENTS_ENABLED, storage/farm budgets, private bucket override, scanner host/port và validator-classpath dev/prod;
  không in/thay `.env` hoặc copy whole env vào container. Nếu bucket cũ public, yêu cầu bucket private riêng, không sửa policy cũ.
  ClamAV official image qua `CLAMAV_IMAGE` explicit pinned tag+digest, private network, không publish3310 Internet;
  freshclam có outbound update path, clamd chỉ internal; loaded DB freshness probe và limits không silent skip;
  compose opt-in scanner, readiness attachment riêng để text chat không bị tắt do scanner outage.
  Biến mới `.env.example`: ATTACHMENTS_ENABLED=false, ATTACHMENTS_STORAGE_MAX_BYTES=0,
  ATTACHMENTS_FARM_STORAGE_MAX_BYTES=0, ATTACHMENTS_PRIVATE_BUCKET, ATTACHMENTS_SCANNER_HOST,
  ATTACHMENTS_SCANNER_PORT=3310, ATTACHMENTS_VALIDATOR_CLASSPATH, ATTACHMENTS_SPOOL_DIR;
  số0 là chưa cấu hình, chỉ hợp lệ khi disabled. Ghi mapping camelCase tương ứng dưới app.attachments.
  Runtime budgets/temp storage/PID limits phải chứa2 parser256MiB và Core headroom; đo trước activation, không hạ budget âm thầm.
- [ ] **Step 4 — GREEN/review:** commands PASS và `docker compose --env-file <local-file> -f infrastructure/docker/docker-compose.dev.yml config --quiet`
  tương tự prod, không xuất expanded config chứa secret. Không start/rebuild deployment nếu user chưa yêu cầu trong lượt triển khai.

### A6.2 bổ sung kiểm chứng browser/channel

Files bổ sung: `J/config/AttachmentCorsConfiguration.java`,
`T/AttachmentCorsIntegrationTest.java`, `T/AttachmentNativeCorsIntegrationTest.java`,
`T/AttachmentPathIntegrationTest.java`, `T/FarmChatAttachmentPathIntegrationTest.java`.
Binding FileSummary dùng channel của caller đã được xác thực; không suy quyền từ URL
hoặc principal cache. CORS dùng cùng allowlist hiện hành, chạy trước body filter cho
attachment; reset lỗi chỉ bỏ body/framing binary, không bỏ CORS/security headers.
Các assertion tenant/admin cũ được giữ nguyên toàn bộ dữ liệu, chỉ khác downloadPath.
Chưa có claim cho slow-socket deadline, gateway parity hoặc scanner/private R2 thật.

### A6.3 transport và gateway bounds

Trạng thái: lát cắt đã kiểm chứng, **không phải hoàn tất toàn bộ A6**.
Full Core `840d547e9f194ef1ac19e644a1f0056c`:1.983 tổng/0 failure/0 error/14 opt-in skip
=1.969 thực thi PASS; toàn bộ17 test mới PASS. Cleanup13 counter0, JVM test đã dừng;
không sửa `.env`, bật module, reload deployment hoặc commit/push.

Files bổ sung: `J/domain/attachment/AttachmentDownloadScope.java`,
`J/config/AttachmentTransportConfiguration.java`,
`T/AttachmentTransportIntegrationTest.java`, `T/AttachmentTransportDefaultsIntegrationTest.java`,
`T/AttachmentGatewayConfigurationTest.java`, `T/config/AttachmentTransportConfigurationTest.java`,
`T/domain/attachment/AttachmentDownloadScopeTest.java`.

- `app.attachments.download-deadline`: mặc định120s, dương và không vượt120s.
  Watchdog đóng nguồn đọc thực; late handoff bị đóng; permit giữ đến khi I/O và
  watchdog thật sự thoát. Không coi Future.cancel hoặc timeout là bằng chứng cleanup.
- Khi attachment enabled, Tomcat connector có inactivity timeout tối đa20s,
  giữ giá trị dương nhỏ hơn; không chuyển body read sang upload timeout dài hơn.
  Đây là giới hạn chung của connector, không chỉ route attachment. Disabled không
  thêm connector customization. Deadline120s không phải cam kết tổng response<=120s.
- Native loopback kiểm blocked read, blocked abort, stalled client write và TCP reset.
  PNG gần5MiB đi qua upload/processing/binding, không sửa manifest để giả trạng thái.
- Dev/prod nginx có metadata16KiB, raw binary10MiB, body/send inactivity20s,
  proxy read150s cho cleanup headroom; private binary không buffer/cache trên gateway.
  Không thêm wildcard CORS; lỗi gateway trước Core vẫn do gateway phát sinh.
- Source-policy parity dev/prod và `nginx -t` dev được kiểm chứng trên gateway hiện có,
  không reload/start/rebuild. Chưa chứng minh HTTP parity của deployment mới hoặc
  private R2/ClamAV thật; các gate đó vẫn còn trong A6/A7.

### A6.4 mapping runtime và scanner opt-in

Trạng thái: lát cắt nguồn/fixture đã kiểm chứng. **A6 chưa hoàn tất**.
Full Core `38eefa58e5774b7da4e1d271ac95e6bc`:1.987 tổng/0 failure/0 error/14 opt-in skip
=1.973 thực thi PASS, kết thúc2026-10-03T04:33:45.4867939Z;4 test YAML mới PASS.
Không sửa Java/runtime config trong hồi quy. Cleanup13 counter0, JVM test14060 đã thoát;
Compose/health49 check được chạy lại PASS sau hồi quy, container/schema nền giữ nguyên.

- `application.yaml` nhận enablement, storage/farm budgets, private bucket, scanner,
  parser classpath, spool, ba deadline và worker. Test dùng packaged YAML và biến giả,
  không đọc `.env`; enabled nhưng thiếu budget vẫn bị từ chối.
- Dev/prod Compose map các biến tường minh; cả `ATTACHMENTS_VALIDATOR_CLASSPATH` và
  biến `APP_` sẵn có của image nhận cùng đường dẫn để không che override tùy chỉnh.
  Mặc định attachment/worker tắt, budget0, bucket riêng để trống; không fallback bucket diagnosis.
- Scanner chỉ nằm trong profile `attachments`, không publish3310 và không tham gia
  default network. Core có mạng scan internal; scanner có thêm mạng egress cho freshclam.
  Không thêm scanner vào `depends_on` của Core; text chat không phải chờ scanner khởi động.
- Image chính thức `clamav/clamav:1.5.4_base-debian` pinned manifest-index digest
  `sha256:974ff8d90d274ce85a0b9bb417497a6fd5201ef30f2fc83cb073b916f97727d5`,
  xác minh read-only registry ngày03/10/2026; chưa pull/run image.
- `clamd.conf`: INSTREAM10MiB, file/scan decoded64MiB, PDF/archive bật,
  `AlertExceedsMax yes`; daemon/version UTC. Healthcheck yêu cầu PING và chữ ký
  đã nạp không quá48h, từ chối timestamp tương lai/sai. Đây chỉ là daemon/database
  health, **không thay cho probe PDF/limit của Core hoặc bằng chứng bucket private**.
- Freshclam12 checks/ngày, DB volume riêng và cấu hình read-only. Entrypoint chính thức
  bỏ TestDatabases/NotifyClamd tạm trong bootstrap đầu tiên; cấu hình steady-state bật lại.
- Budget nguồn: Core3GiB, heap768MiB/direct128MiB/metaspace256MiB, hai parser
  heap256MiB/direct32MiB mỗi JVM; tmpfs256MiB, PID256. Scanner4GiB, CPU2,
  tmpfs256MiB/PID256. Đây là containment nguồn, **chưa đo peak RSS/temp/reload hoặc
  chứng minh host đủ RAM**. Core budget áp dụng cả khi module tắt; không tự giảm cap để bật trên máy thiếu RAM.
- PowerShell verifier chạy actual Compose parser dev/prod bằng `.env.example` và
  biến fixture, giữ expanded JSON trong bộ nhớ. 49 check PASS gồm6 ca thực thi shell
  health với external daemon được stub trong gateway hiện có; không tạo container/files,
  reload deployment hoặc gọi provider. LF được giữ riêng cho shell/config bằng scoped `.gitattributes`.

Lệnh kiểm chứng (không activation):

```powershell
pwsh -NoProfile -File services/core-service/scripts/test-attachment-compose.ps1 -Run -HealthScript
pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run -Tests AttachmentRuntimeConfigurationTest
```

Focused RED `e41078b29e4e41ba950e6e340c23e183`:4 assertion failure/0 error;
GREEN `af6d3338a49647909fd27969d82f4a1e`:4/4 PASS, không skip.
Verifier cũng phát hiện resource PID không đồng bộ giữa Compose/deploy; prod đã đồng bộ.
Readiness attachment riêng của Core, engine/database/capability thật, private R2,
đo runtime và HTTP gateway deployed vẫn còn gate A6/A7. Không bật module hoặc worker.

Nguồn: [ClamAV Docker và RAM](https://docs.clamav.net/manual/Installing/Docker.html),
[entrypoint chính thức](https://raw.githubusercontent.com/Cisco-Talos/clamav-docker/main/clamav/1.5/debian/scripts/docker-entrypoint.sh),
[cấu hình ClamAV1.5.4](https://raw.githubusercontent.com/Cisco-Talos/clamav/clamav-1.5.4/etc/clamd.conf.sample).
`MaxScanTime` không được coi là hard wall deadline cho mọi định dạng; client scanner
có deadline riêng và actual engine/limit behavior còn cần kiểm chứng.

## Task A7: Live opt-in, regression và handoff

### Cụm readiness + contract — source/fixture đã kiểm chứng03/10/2026

Không mở thêm mã A6.x. Đã triển khai GET `/admin/attachments/readiness` riêng cho
SUPER_ADMIN, IP+actor6/phút, một probe đang chạy/instance, no-store. DISABLED không
gọi provider/tạo file; enabled thử HeadBucket đọc-only + PNG nhỏ qua parser JVM riêng
và scanner. UNKNOWN provider fail-closed; exact CLEAN mới đạt. Dọn exact local file
trước khi nhả slot. Không gắn vào health tổng chat text. Bucket privacy luôn yêu cầu
operator verification, không suy từ HeadBucket thành công.

Final focused run `c0156411cfd049a1a1c1bba59e2bd306`:65 test PASS/0 fail/0 error/0 skip;
có test JWT/method security, actor rate-limit khi đổi IP, enabled503 nhưng Actuator vẫn200,
parser JVM thật, cleanup giữ file không thuộc fixture, single-flight và SDK request/timeouts.
OpenAPI mới8 path/12 operation, kiểm tra với controller/DTO; root và chat/support đã cập nhật.
36 tài liệu/1847 local ref resolve được, YAML không duplicate key. Handoff tại
`docs/api/core-attachments-handoff.md`. Các bằng chứng này không phải real R2/ClamAV.

Đã triển khai live runner và `AttachmentProviderIntegrationTest`, scanner bridge loopback không
publish3310 và opt-in gateway fixture. Live provider7/7 và gateway2/2 PASS; final reviewer
đã hoàn tất/đóng, Important recovered-read đã có regression RED/GREEN.
Scanner test chỉ chạy khi RAM đủ và đã dừng sau live để trả RAM; không đổi `.env`, bật
feature/worker hoặc rebuild deployment. Full Core trên snapshot48h cuối đã PASS.
Fixture proof không thay gate budgets/private access/resource/deployed image của operator.

**Điều phối phần còn lại — cập nhật03/10/2026 theo yêu cầu chủ dự án:**

Chốt phần còn lại theo hai cụm, không mở thêm chuỗi tiểu mục A6.x:
1. Hoàn thiện readiness attachment riêng và gate vận hành còn thiếu của A6.
2. Kiểm chứng end-to-end/provider/gateway, hoàn thiện contract/handoff và một review cuối của A7.

Test focused theo thay đổi và rủi ro; full Core ở mốc chốt hoặc sau thay đổi dùng chung
rủi ro cao, không chạy lại máy móc sau mọi chỉnh sửa nhỏ. Migration, tenant/ACL,
race/idempotency và ranh giới I/O/provider vẫn có test riêng khi cần; không bỏ các
gate private bucket/scanner/resource để đổi lấy thời gian. Không chờ lời nhắn Continue
giữa các đoạn công việc nếu không có quyết định/ủy quyền mới cần chủ dự án.
Container ClamAV test riêng đã được chạy đúng phạm vi duyệt rồi dừng sau kiểm chứng;
image và signature cache giữ lại. Bucket/credential riêng chỉ nạp whitelist trong bộ nhớ.

**Files:** Create `T/AttachmentProviderIntegrationTest.java`,
`docs/api/core-attachments-handoff.md`, `docs/api/openapi-attachments-v1.yaml`.
Modify canonical `docs/api/openapi-core-v1.yaml`, `docs/api/openapi-farm-chat-v1.yaml`,
`docs/api/openapi-support-v1.yaml`, `docs/api/README.md`, runner A1.

**Interfaces:** Consumes A1–A6 runnable API; produces FE flow/example/error/runtime evidence,
và AttachmentBindingService/FileSummary port cho plan vaccination; không đợi FE mới hoàn thành test BE.

- [x] **Step 1 — RED tests:** `livePrivateUploadScanBindDownloadReplayAndCleanup`,
  `liveMalwareFixtureCannotBind`, `lostPutResponseRecoversWithoutDuplicateObject`, `revocationBlocksNextDownload`;
  opt-in default skipped với lý do rõ, không count là live PASS. Test live scan byte fixture riêng, không user file/thuốc thật.

  ```java
  assertThat(downloadedSha256).isEqualTo(originalSha256);
  assertThat(boundMessageCountAfterReplay).isEqualTo(1);
  assertThat(cleanupCompleted).isTrue(); // false/unknown phải giữ task và báo gate chưa đạt
  ```

- [x] **Step 2 — Run RED:** runner `-Run -LiveProviders -PrivateBucketConfirmed -Tests AttachmentProviderIntegrationTest` chỉ khi xác nhận private bucket/scanner/local credential;
  RED phải phân biệt unavailable/authorization và thiếu behavior; không tạo ClamAV/container mới tự ý hoặc dùng dev DB.
- [x] **Step 3 — Implement:** fixture unique farm/object namespace/schema, default R2 adapter thật + injected failpoint cho lost response;
  cleanup bind links/parent rồi exact fixture keys; cleanup unknown giữ manifest/task evidence, không delete entire bucket/schema bằng broad glob.
  OpenAPI chỉ ghi route đã thực thi, runtime path+request/response/security parity; note binary exception và admin aliases.
  Handoff gồm text-only/file-only/opening draft examples, status polling/24h expiry/stable key, revoked read, [] default,
  budgets/private scanner setup, FE/mobile acceptance và operational unknown-write procedures.
- [x] **Step 4 — GREEN/final gate (source/fixture BE):** live7/7 PASS; runner `-Run -Tests '*'` full Core snapshot48h PASS1996 thực thi/23 opt-in skip/0 lỗi,
  không chỉ test mới; `git diff --check`, scope review, verify workers/parser/test executors đã dừng.
  Cleanup13 check đều0; JVM test/parser/bridge và gateway fixture không còn, scanner fixture đã dừng.
  Attachment chưa activation production nếu storage budget/private access/scanner/late-writer gates chưa có evidence.

## Self-review và bàn giao thực thi

Spec §§1–4 → A1/A4/A5/A6; lifecycle §5 → A1/A2/A4; validation §6 → A3/A6;
operation §7 → A2/A6/A7; acceptance §§8–9 → A7 + named tests từng task.
Review Focus đã gắn vào A1/A2/A3/A4/A5/A6; không có task-only scaffolding hoặc API đã hứa nhưng không có test.

Native là cách đề xuất cho lượt này: các task dùng chung state/receipt/lock ports,
tránh nhiều worker đồng thời sửa cùng service. Impact trước mỗi symbol edit,
review giữa lát cắt; nếu dùng subagent reviewer thì một reviewer bounded scope,
đóng theo tool lifecycle, không để process ngầm. Thực thi A1 trước, không làm
vaccination trong cùng lượt khi nền attachment chưa kiểm chứng.

Nguồn kỹ thuật đối chiếu 02/10/2026: [ClamAV protocol](https://docs.clamav.net/manual/Usage/ClamdProtocol.html)
cho INSTREAM/private socket và [PDFBox 3](https://pdfbox.apache.org/3.0/migration.html)
cho loader/cache API. Quyết định helper JVM/budget/fail-closed là thiết kế dự án,
không phải chứng nhận sandbox hay bảo đảm của hai thư viện.
