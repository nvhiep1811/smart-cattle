# Vaccination Verification Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Đợt tiêm có đối soát vật tư từng lô, kiểm tra ngẫu nhiên/độc lập và evidence, không đánh đồng báo đã tiêm với đã kiểm chứng.

**Architecture:** Extension domain vaccination trong Core với session, append-only ledger/review và projection riêng. Giữ createRecord và medical progression cũ; dùng attachment authorizer/binding đã kiểm chứng, DB locks/receipt cho command, không thêm inventory microservice hoặc fraud-AI.

**Tech Stack:** Java 21, Spring Boot 4.1.1, PostgreSQL/JDBC/Flyway, Redis existing guards, BigDecimal/java.time, module attachment + notifications/email hiện có; Jackson 3 cho JSON mới.

**Spec:** [Vaccination verification — spec đã duyệt](../specs/2026-10-02-vaccination-verification-design.md).

Trạng thái 03/10/2026: **Native; V1–V6 hoàn tất BE theo phạm vi đã duyệt, review findings đã sửa và full Core cuối PASS; chưa deploy/kiểm chứng FE hoặc thực địa**.
Rerun chuẩn bị bàn giao `16dd1427fb6240b0859d1a0d9197feca`:2097total/2074PASS/23opt-in skip/0failure/error/exit0,
FinishedUtc2026-10-03T13:08:58.2115854Z; không sửa production/test source trong lượt chạy này.
Gate cuối059910d55bbc4f3395d546e5433d1184:2097total/2074executed PASS/23opt-in skip/0failure/0error/exit0, FinishedUtc2026-10-03T12:35:45.1668478Z. Production/test code không đổi trong lượt này. Gate liên quan253/253 và contract23API đã PASS trước full.
Checkpoint V5:117/117 PASS,0skip, bao gồm replay sau thay đổi quyền, rollback thông báo, PHOTO/DUAL, amendment và các luồng clinical/Sync/Agent liên quan. Full snapshot2080total/2057PASS/23skip có trước bản sửa replay cuối; không thay thế full gate V6.
Checkpoint V1–V3: focused85/85; toàn Core2021 test chạy đạt,23opt-in skip,0failure/0error (2044total).
Checkpoint V4 mới nhất:163/163 PASS,0skip; gồm tất cả V1–V4, attachment/medical/Sync/Agent liên quan.
Full snapshot V4:2060total,23skip,1assertion cũ về purpose chưa triển khai; đã sửa và rerun nhóm liên quan PASS.
Hai test áp lực quyền bổ sung đã tái hiện và sửa lỗi snapshot role/admin membership; toàn bộ nhóm163 PASS sau sửa.
Không gắn nhãn snapshot V4 cũ là exit0; gate V6 hiện hành phía trên mới là bằng chứng chốt toàn Core.
BE PHOTO/DUAL đã có contract và test; không coi BE gate là bằng chứng đã tiêm thật, deployment activation hoặc FE/field acceptance.
Evidence và các quyết định triển khai ở `.superpowers/sdd/2026-10-02-vaccination-verification-implementation/ledger.md`.
Dependency: hoàn thành [attachments A1–A7](2026-10-02-shared-attachments-implementation.md)
trước V4/evidence rollout. V1–V3 có thể kiểm thử bằng fixture sau khi plan được duyệt,
nhưng không bàn giao PHOTO/DUAL khi upload/scan vẫn chưa được chứng minh.

## Global Constraints

- Record giữ clinical completion hiện tại; `LEGACY_UNVERIFIED`, `NOT_REQUIRED`, `PENDING_REVIEW`, `VERIFIED`, `DISPUTED` là verification projection riêng.
- Session: `DRAFT`, `OPEN`, `SUBMITTED`, `UNDER_REVIEW`, `ACCEPTED`, `DISPUTED`, `CANCELLED`; policy khóa khi OPEN.
- BASIC mặc định; PHOTO thêm ảnh nhãn/vỏ lọ và ảnh thẻ tai/dấu nhận diện; DUAL_CONFIRMATION thêm review độc lập từng record. Owner chọn trước OPEN, không AI suy vaccine quan trọng.
- Tỷ lệ mặc định 10%, ceil(n * rate), min1 khi n>0, owner chọn1..100% trước OPEN. Mẫu không lặp/persist, retry không reroll; zero-record session không ACCEPTED.
- BigDecimal từng lot/unit DOSE hoặc ML, cân bằng chính xác; không parse dosage text, suy số liều từ ảnh hoặc tự quy đổi ML thành con.
- Reviewer ACTIVE được owner chỉ định đúng session, khác người thực hiện từng record; SUPER_ADMIN không có quyền chăn nuôi mới.
- Command receipt/key/version, live tenant checks; audit Instant, occurredAt/vaccinatedAt LocalDateTime, expiry LocalDate; import đầu file.
- Append-only compensation/amendment/dispute; không xóa chứng cứ, tự reset COMPLETED, tự tái tiêm hoặc dùng sốt làm bằng chứng.
- Evidence JPEG/PNG READY đúng scope, original private. GPS/time/cameraSource client là claim; không camera-only/geofence/video/pHash hoặc cứng18con/2phút trong v1.
- Giữ ad-hoc/legacy và SyncPush medical record. Không sửa model/AI inference, policy thương mại, FE demo, `.env`, auth roles, DB dev.
- Không tự commit/push. Gate cuối gồm regression/runtime evidence và note FE/mobile/field acceptance chưa kiểm chứng.

## Review Focus

1. JSON optional sessionId làm đổi hash receipt cũ hoặc AI typed constructor: record cũ replay, REST/SyncPush/Agent không regression — V1/V6.
2. Record offline tới sau submission: không xóa medical actual và không tự nhét vào cohort cũ; amendment versioned — V1/V3/V5.
3. Worker/owner tự review hoặc reviewer đã nghỉ: designation không bypass independence/live auth — V3/V5.
4. Sửa allocations/lot metadata giữa read và acceptance: không ACCEPTED snapshot lỗi/thay phẩm loại giữa kỳ — V2/V5.
5. Các record ngoài sample hoặc session CANCELLED bị gắn VERIFIED sai: clinical history giữ nguyên, projection phân biệt rõ — V3/V5.

---

## File map và interfaces chung

Workspace `D:/KLTN/smart-cattle`; `J`, `T`, `M` là các alias giống plan attachment.
Code mới đặt `J/domain/operations/vaccination/verification/`, alias `V`.
Không gom vào `VaccinationService` thêm hàng trăm dòng hoặc refactor các UC khác.
Basename không lặp prefix trong Files thuộc cùng directory của file đứng trước
trong nhóm; migration ở M. Các interface dưới đây là file trong V trừ port attachment đã có.

- `V/VerificationDtos.java`: enums `SessionStatus`, `VerificationStatus`, `EvidenceMode`,
  `Unit {ML, DOSE}`, `MovementKind {ISSUE, RETURN_USABLE, DISCARD, WASTE, COMPENSATION}`,
  `ReviewOutcome {CONFIRMED, INCONCLUSIVE, DISPUTED}`, `ResolutionKind {ACCEPT, DISPUTE, CANCEL}; AMEND có endpoint riêng`.
  `Policy(EvidenceMode mode, int samplePercent)`; reviewer designation lưu riêng có audit, replacement không đổi policy/mẫu.
  `CreateSession(UUID scheduleId, UUID assignedMembershipId, String productCode, String vaccineName, String doseDefinition, Policy policy)`;
  `SessionView(UUID id, UUID farmId, UUID scheduleId, UUID assignedMembershipId, Policy policy, SessionStatus status, long version, Instant createdAt)`;
  `OpenSession(long expectedVersion)`, `Submit(long expectedVersion)`, `Resolve(long expectedVersion, ResolutionKind kind, String reason)`;
  `CreateLot(String productCode, String lotNumber, LocalDate expiryDate, Unit unit, String labelDoseReference)`;
  `LotView(UUID id, UUID farmId, String productCode, String lotNumber, LocalDate expiryDate, Unit unit)`;
  `Movement(UUID lotId, MovementKind kind, BigDecimal quantity, LocalDateTime occurredAt, String reason, UUID compensatesId, long expectedVersion)`;
  `Allocation(UUID lotId, BigDecimal quantity)`; `Allocate(UUID recordId, List<Allocation> allocations, long expectedVersion, String reason)`;
  `ReconciliationLine(UUID lotId, Unit unit, BigDecimal issued, BigDecimal used, BigDecimal returned, BigDecimal discarded, BigDecimal waste, BigDecimal difference)`;
  `SampleView(UUID id, UUID recordId, UUID cattleId)`;
  `Review(UUID recordId, ReviewOutcome outcome, LocalDateTime observedAt, String method, String note, long expectedVersion)`;
  `DesignateReviewer(UUID membershipId, long expectedVersion, String reason)`;
  `ConfirmMovement(long expectedVersion, String reason)`;
  `Amendment(long expectedVersion, String reason, List<UUID> lateRecordIds, List<Allocate> allocationChanges, List<UUID> extendedReviewRecordIds, List<Movement> movementChanges)`; movementChanges tùy chọn, nested version bằng outer.
  `VaccinationEvidenceDtos.Declare(long expectedVersion, UUID recordId, Kind kind, String clientCaptureId, CaptureSource captureSource, LocalDateTime claimedCapturedAt, Double latitude, Double longitude, Double accuracyMeters, String note, List<UUID> attachmentIds)`;
  `RecordVerification(UUID recordId, UUID sessionId, VerificationStatus status)`.
- `VaccinationExecutionService`: `SessionView create(UUID farm, String key, CreateSession request)`;
  `SessionView open(UUID farm, UUID session, String key, OpenSession request)`;
  `SessionView get(UUID farm, UUID session)`; `PageResponse<SessionView> list(UUID farm, int page, int size)`;
  `void recordCreated(UUID farm, UUID actor, UUID record, UUID session)` trong existing createRecord transaction.
- `VaccineLotService`: `LotView create(UUID farm, String key, CreateLot request)` và `PageResponse<LotView> list(UUID farm, int page, int size)`.
- `VaccineReconciliationService`: `SessionView move(UUID farm, UUID session, String key, Movement request)`;
  `SessionView allocate(UUID farm, UUID session, String key, Allocate request)`;
  `SessionView confirm(UUID farm, UUID session, UUID movementId, String key, ConfirmMovement request)`;
  `List<ReconciliationLine> reconcile(UUID farm, UUID session)`.
- `VaccinationSubmissionService`: `SessionView submit(UUID farm, UUID session, String key, Submit request)`;
  `List<SampleView> samples(UUID farm, UUID session)`.
  `VaccinationSamplingPolicy`: `List<UUID> select(List<UUID> recordIds, int percent, RandomGenerator random)`.
- `VaccinationEvidenceService`: `EvidenceView declare(UUID farm, UUID session, String key, Declare request)`;
  `PageResponse<EvidenceView> list(UUID farm, UUID session, int page, int size)`;
  `VaccinationAttachmentAuthorizer` implements attachment domain authorization port, không mở rộng storage regex.
- `VaccinationReviewService`: `SessionView designate(UUID farm, UUID session, String key, DesignateReviewer request)`;
  `SessionView review(UUID farm, UUID session, String key, Review request)`;
  `SessionView resolve(UUID farm, UUID session, String key, Resolve request)`;
- `VaccinationAmendmentService`: `SessionView amend(UUID farm, UUID session, String key, Amendment request)`.
- `VaccinationVerificationReadService`: `Map<UUID,RecordVerification> forRecords(UUID farm, List<UUID> recordIds)`;
  `VaccinationVerificationNotificationPublisher`: `void publish(UUID farm, UUID session, long version, String eventType)` transaction-local enqueue.

Migrations chọn next numeric version trên head thực thi, không sửa V đã áp.
Suffix V1 `__vaccination_execution_sessions.sql`, V2 `__vaccination_lot_ledger.sql`,
V3 `__vaccination_review_cohorts.sql`, V4 `__vaccination_evidence_links.sql`.
Tất cả test runner dùng script attachment `-Run -Tests ...` với fake file ports;
không mở thêm test container hoặc dùng database dev.

## Task V1: Session, legacy projection và nối medical record

**Files:** Create `V/VerificationDtos.java`, `VaccinationExecutionRepository.java`,
`VaccinationExecutionService.java`, `VaccinationExecutionController.java`,
`VaccinationVerificationReadService.java`, migration V1;
`T/VaccinationExecutionIntegrationTest.java`, `T/VaccinationVerificationMigrationIntegrationTest.java`.
Modify `J/domain/operations/vaccination/VaccinationDtos.java`, `VaccinationService.java`;
`J/domain/agent/AgentActualRecordTools.java` chỉ nếu typed constructor yêu cầu.

**Interfaces:** Produces DTO/ExecutionService/read projection; consumes guard/OperationsPolicy, existing createRecord.
Add optional `executionSessionId` trong RecordRequest, constructor cũ preserved; clinical response cũ không rename fields.

- [x] **Step 1 — RED tests:** `legacyNotAutoVerified`, `multipleSessionsOneScheduleOneProductEach`,
  `openLocksPolicy`, `sessionFarmScheduleAssigneeMustMatch`, `optionalSessionOldReceiptReplayUnchanged`,
  `sessionLinkAndActualRollbackTogether`, `submittedSessionDoesNotLoseDelayedActual`.
  Clinical target/work progression vẫn đúng khi chưa có evidence hoặc session chưa được nghiệm thu.

  ```java
  assertThat(legacyProjection.status()).isEqualTo(VerificationStatus.LEGACY_UNVERIFIED);
  assertThat(replayedActual.id()).isEqualTo(originalActual.id());
  assertThat(completedTarget.status()).isEqualTo(TargetStatus.COMPLETED);
  ```

- [x] **Step 2 — Run RED:** runner `-Run -Tests VaccinationExecutionIntegrationTest,VaccinationVerificationMigrationIntegrationTest,HealthVaccinationIntegrationTest`.
  Giữ fixture schema mới/Redis15 và provider off; failure DB unavailable không thay thế RED.
- [x] **Step 3 — Implement:** session/record link + UTC activation marker; migration không fabricate lot/verified values.
  READ projection legacy theo cutoff/link state, new actual ngoài session NOT_REQUIRED (không được policy kiểm chứng), linked OPEN PENDING_REVIEW.
  Routes create/list/detail và `POST /vaccination-execution-sessions/{id}/open`; owner tạo/mở, assignee ghi actual,
  viewer chỉ đúng session/cần việc, reviewer designation chưa cho quyền sửa medical.
  RecordRequest không session phải dùng canonical DTO shape/hash trước đây; không đổi guard global hash serializer.
  VaccinationRecord thêm executionSessionId optional/constructor cũ; receipt trước migration deserialize null hợp lệ,
  verification vẫn đọc qua projection riêng, không sửa nội dung receipt đã lưu.
  createRecord gọi recordCreated trong transaction sau clinical guards, trước receipt final; lock farm->schedule/session->target/record.
  Với đúng session đã SUBMITTED/UNDER_REVIEW/ACCEPTED/DISPUTED/CANCELLED, lưu actual +
  late association pending owner amendment, không mutate frozen cohort hoặc tự reopen CANCELLED.
  Medical guard hiện hành (kể cả schedule đã hủy) vẫn áp dụng; session chưa OPEN,
  foreign/mismatched session vẫn lỗi, không drop scope validation để giữ offline flow.
- [x] **Step 4 — GREEN/review:** commands PASS; kiểm impact REST/SyncPush/Agent typed constructors;
  schema cascade/fixture cleanup không xóa medical actual khi session cancel.

## Task V2: Lot metadata, allocation và đối soát định lượng

**Files:** Create `V/VaccineLotRepository.java`, `VaccineLotService.java`, `VaccineLotController.java`,
`VaccineReconciliationRepository.java`, `VaccineReconciliationService.java`, `VaccineReconciliationController.java`,
migration V2; `T/VaccineReconciliationIntegrationTest.java`, `T/VaccineReconciliationRaceIntegrationTest.java`.

**Interfaces:** Consumes V1 session/policy; produces lot/move/allocate/reconcile ports.
Routes `/vaccine-lots`, `/vaccination-execution-sessions/{id}/movements`, `/{id}/allocations`, `/{id}/reconciliation`.

- [x] **Step 1 — RED tests:** `thirtyDosesEighteenUsedTwelveReturnedBalances`, `decimalMlExactNotFloat`,
  `crossLotUnitProductDenied`, `usedDerivedFromAllocations`, `concurrentLastDoseOneWinner`,
  `workerCannotSelfConfirmWaste`, `compensationIsAppendOnlyAndCannotDoubleReverse`, `snapshotCannotBeChangedByLotEdit`.
  Missing dose structure chặn acceptance, không chặn lưu clinical actual có dosage text cũ.

  ```java
  assertThat(line.issued()).isEqualByComparingTo("30");
  assertThat(line.used()).isEqualByComparingTo("18");
  assertThat(line.returned()).isEqualByComparingTo("12");
  assertThat(line.difference()).isZero();
  ```

- [x] **Step 2 — Run RED:** runner `-Run -Tests VaccineReconciliationIntegrationTest,VaccineReconciliationRaceIntegrationTest`.
- [x] **Step 3 — Implement:** JDBC numeric(18,6), quantity dương <=999999999999.999999 và scale<=6 (reject, không làm tròn silently);
  DOSE allocation theo unit dose definition đã owner chốt, không conversion ML. Snapshot product/unit/label/expiry/opened-mixed metadata per issued lot.
  Owner ISSUE/RETURN_USABLE; assignee declare WASTE/DISCARD và allocations; confirmation event do actor khác,
  owner hoặc reviewer được chỉ định có quyền xác nhận vật tư trong đúng session. Owner không tự duyệt declaration mình tạo.
  `POST /{id}/movements/{movementId}/confirm` nhận expectedVersion, reason, same command key rules;
  `MovementKind.COMPENSATION` phải refer cùng session/lot và event gốc, amount không vượt phần chưa compensate.
  Used = sum live allocation events; allocation correction là append-only reverse/add theo version, không UPDATE lịch sử đã chốt;
  compare từnglot BigDecimal equality/qty positive, sum used+return+discard+waste <=issued; loss riêng có reason+confirmation.
  Qty ledger chứng minh đối soát khai báo, không chứng minh injection hoặc tự đưa leftover vào kho.
- [x] **Step 4 — GREEN/review:** commands PASS; test owner tự tiêm cần người khác xác nhận phần mình kê khai;
  lot/unit immutable sau ISSUE, correction snapshot bằng event owner/reviewer, không sửa catalog giữa acceptance.

## Task V3: Frozen cohort, sample và quyền reviewer

**Files:** Create `V/VaccinationSamplingPolicy.java`, `VaccinationSubmissionService.java`,
`VaccinationReviewRepository.java`, `VaccinationSubmissionController.java`, migration V3;
`T/domain/operations/vaccination/verification/VaccinationSamplingPolicyTest.java`,
`T/VaccinationSubmissionIntegrationTest.java`.

**Interfaces:** Consumes V1/V2, produces submit/samples and persisted cohort/reviewer data.
Runtime RandomGenerator là SecureRandom; tests inject deterministic generator, không seed public/client-supplied.

- [x] **Step 1 — RED tests:** `sampleSizesForOneTenTwentySevenAndHundred` assert1/1/3/10 ở10%;
  `ceilAndHundredPercentNoDuplicates`, `zeroActualCannotSubmitOrAccept`, `retryReturnsSameSampleIds`,
  `cohortCannotBeMutatedByNewActual`, `workerCannotReadSamples`, `unsampledRecordsNotVerified`.
  Submission lỗi missing allocation/evidence giữ OPEN, không ghi sample/receipt nửa chừng.

  ```java
  assertThat(policy.select(recordIds27, 10, new Random(42))).hasSize(3).doesNotHaveDuplicates();
  assertThat(replayedSamples).containsExactlyElementsOf(originalSamples);
  assertThat(unsampledRecord.status()).isEqualTo(VerificationStatus.NOT_REQUIRED);
  ```

- [x] **Step 2 — Run RED:** từ core-service `mvn -q "-Dtest=VaccinationSamplingPolicyTest" test`;
  runner `-Run -Tests VaccinationSubmissionIntegrationTest`.
- [x] **Step 3 — Implement:** rate validation1..100, integer `(n * percent + 99) / 100` với long arithmetic,
  partial Fisher–Yates hoặc equivalent unbiased sampling trên deterministic ordered record IDs;
  persist UUID/sample/cohort/policy/version trong cùng farm/session transaction, unique session+record.
  SUBMITTED freeze record quantities/product/reviewer requirements; verify reconcile/evidence prerequisites;
  BASIC có thể đi trước V4, PHOTO/DUAL từ chối activation khi evidence module chưa có.
  GET samples chỉ owner/designated reviewer live, performer không tự có quyền samples từ assignment.
  Projection ngoài mẫu NOT_REQUIRED; sampled PENDING_REVIEW; DUAL tất cả PENDING_REVIEW tới xác nhận độc lập.
- [x] **Step 4 — GREEN/review:** commands PASS; retry không reroll/duplicate notification, sample immutable;
  nếu owner/worker trùng reviewer role vẫn không tự xác nhận record mình thực hiện.

## Task V4: Evidence, PHOTO/DUAL và privacy

Source/fixture gate03/10:163/163 PASS (`4b2aa339997047a2b584e3ed5088340f`).
Migration87 và purpose registry/typed parent/bind/private read đã có; dữ liệu/reservation test sạch0,
không còn JVM test. Reviewer designation write API/acceptance/amendment còn V5; final whole-V review/contract V6.

**Files:** Create `V/VaccinationEvidenceRepository.java`, `VaccinationEvidenceService.java`,
`VaccinationEvidenceController.java`, `VaccinationAttachmentAuthorizer.java`, migration V4;
`T/VaccinationEvidenceIntegrationTest.java`, `T/VaccinationEvidencePrivacyIntegrationTest.java`.
Modify attachment purpose registry, không R2 adapter; ảnh evidence cần A1–A7.

**Interfaces:** Consumes attachment Caller/Scope/BindingTarget/bind, produces add evidence port.
Route `POST /vaccination-execution-sessions/{id}/evidence`; optional recordId = session-level evidence,
record ID supplied phải linked same session/farm; file-only byte nằm attachment API.

- [x] **Step 1 — RED tests:** `foreignChatSupportPdfOrUnreadyEvidenceDenied`, `photoModeRequiresSessionAndRecordEvidence`,
  `duplicateHashSameFarmWarningOnly`, `gpsClaimNotInAuditLogOrAdminResponse`,
  `workerOfflineActualSurvivesMissingPhoto`, `boundEvidenceCannotBeReplacedOrDeleted`, `reviewerCanReadOnlyDesignatedEvidence`.

  ```java
  assertThat(medicalActualStillExistsWithoutPhoto).isTrue();
  assertThat(adminEvidenceResponse.getStatus()).isIn(403, 404);
  assertThat(duplicateEvidenceWarningCount).isEqualTo(1);
  ```

- [x] **Step 2 — Run RED:** runner `-Run -Tests VaccinationEvidenceIntegrationTest,VaccinationEvidencePrivacyIntegrationTest,AttachmentBindingRaceIntegrationTest`.
- [x] **Step 3 — Implement:** evidenceKind allowlist `VIAL_LABEL_BEFORE`, `VIAL_LABEL_AFTER`, `EMPTY_VIAL`, `CATTLE_IDENTIFICATION`, `REVIEW_OBSERVATION`;
  BASIC optional; PHOTO needs BEFORE+AFTER/EMPTY at session and CATTLE_IDENTIFICATION each record;
  không đòi EMPTY cho lọ vẫn còn dùng được, không suy dose từ ảnh. DUAL kế thừa PHOTO.
  Purpose VACCINATION_EVIDENCE chỉ bật khi authorizer registered, parent xác định session, bind evidence UUID đúng record;
  reviewer observation do designated reviewer, worker không viết thay reviewer; owner/resource auth rechecked tại GET download.
  clientCaptureId <=128, note/captureSource allowlist, coordinates paired finite latitude[-90,90]/longitude[-180,180], accuracy>=0 finite;
  capturedAt client claim + serverReceivedAt Instant, không dùng GPS/time để chặn clinical record.
  Add immutable evidence events; same-key samepayload replay trước READY-only new-bind checks, no duplicate files.
  Hash original comparison chỉ cùngfarm, exactduplicate tạo warning nội bộ chứ không reject record; metadata riêng không public sync payload.
- [x] **Step 4 — GREEN/self-review:** focused commands PASS; whole-V independent review deferred to V6. Capture/gallery/GPS claims không bị trình bày là proof camera;
  TEST FE/mobile thực tế được note chưa chạy, không đổi SyncPush byte-size boundary để gửi ảnh.

## Task V5: Review độc lập, dispute, amendment và thông báo

**Files:** Create `V/VaccinationReviewService.java`, `VaccinationReviewController.java`,
`VaccinationVerificationNotificationPublisher.java`; `T/VaccinationReviewIntegrationTest.java`,
`T/VaccinationReviewRaceIntegrationTest.java`, `T/VaccinationAmendmentIntegrationTest.java`.
Modify V1–V4 repositories; `J/domain/notifications/NotificationInboxRepository.java` và email publisher wiring
chỉ khi cần adapter event mới, không nới permission/platform roles.

**Interfaces:** Consumes frozen cohort/ledger/evidence; produces designate/review/resolve ports,
append-only decision history và RecordVerification. Routes `/{id}/reviewers`, `/{id}/reviews`, `/{id}/resolutions`,
`/{id}/amendments`; command expectedVersion + stable key.

- [x] **Step 1 — RED tests:** `ownerPerformerNeedsIndependentReviewer`, `revokedReviewerCannotConfirm`,
  `oneDisputedSampleBlocksSessionNotClinicalProgress`, `inconclusiveNotAccepted`,
  `acceptDoesNotVerifyUnsampledRecords`, `allocationChangeVsAcceptSingleWinner`,
  `lateActualNeedsVersionedAmendment`, `repeatReviewDoesNotDuplicateMailOrNotifications`.
  Session ACCEPTED sau resolution không tự overwrite DISPUTED review; lưu superseding independent resolution có reason.

  ```java
  assertThat(sessionAfterDisputedReview.status()).isEqualTo(SessionStatus.DISPUTED);
  assertThat(clinicalTargetAfterDisputedReview.status()).isEqualTo(TargetStatus.COMPLETED);
  assertThat(unsampledAfterAcceptance.status()).isEqualTo(VerificationStatus.NOT_REQUIRED);
  ```

- [x] **Step 2 — Run RED:** runner `-Run -Tests VaccinationReviewIntegrationTest,VaccinationReviewRaceIntegrationTest,VaccinationAmendmentIntegrationTest,OwnerNotificationIntegrationTest`.
- [x] **Step 3 — Implement:** designation ACTIVE trong farm, purpose-limited quyền xem session/evidence;
  CONFIRMED/INCONCLUSIVE/DISPUTED lưu observation+actor+time+reason, check reviewer != record.createdBy.
  Replacing reviewer là audit event, không reroll/reset kết quả. Resolution ACCEPT check persisted currentversion, full ledger/evidence/review;
  only CONFIRMED independent records VERIFIED, remaining unsampled NOT_REQUIRED. Owner không bypass failed review bằng ACCEPT.
  Amendment endpoint nhận Amendment đã định nghĩa, append frozen cohort version;
  giữ sample gốc, chỉ append sample bổ sung cho phần mới (same rate policy); re-review phần bị thay đổi, không unverify records độc lập không bị ảnh hưởng.
  CANCEL phải đối soát vật tư, preserve actual/history. Đợt rỗng cancel có đối soát, không ACCEPT.
  Notify owner khi submit/review needed/dispute/missing material; enqueue atomic event key session+version+type;
  email bằng preference hiện có, không gửi private file/position/allegation broadcast.
- [x] **Step 4 — GREEN/review:** commands PASS, latches chứng minh review/allocation/amendment-vs-accept staleversion409;
  ledger/vaccination medical rows không bị chỉnh/xóa khi dispute; cleanup executor và fixture.

## Task V6: Contract, Sync/Agent regression và bàn giao

**Files:** Create `docs/api/core-vaccination-verification-handoff.md`, `docs/api/openapi-vaccination-verification-v1.yaml`,
`T/VaccinationVerificationEndToEndIntegrationTest.java`, `T/VaccinationVerificationSyncIntegrationTest.java`.
Modify canonical `docs/api/openapi-core-v1.yaml`, actual vaccination schema `docs/api/openapi-health-v1.json`,
`docs/api/openapi-sync-push-v1.yaml`, `docs/api/phase1d-operations-contract.md`, `docs/api/README.md`;
`J/domain/sync/SyncOperationProjections.java`, `SyncOperationProjectionMapper.java`; existing `SyncCoreChangePublisher`/snapshot reader consume the shared record without edits
chỉ phần executionSessionId additive, không đưa evidence/sample/GPS vào feed toàn farm.

**Interfaces:** Consumes V1–V5, produces FE integration examples/typed contract/runtime coverage;
AgentActualRecordTools/SyncPush continue createRecord path, no new review/accept write capability for AI Agent.

- [x] **Step 1 — RED tests:** `restSyncAndAgentOldRequestStillCreateActual`, `fullBasicPhotoDualHappyPaths`,
  `offlineActualThenUploadThenReview`, `sameKeyNoDuplicateRecordDoseOrMail`,
  `syncPrivacyDoesNotExposeSamplesOrPosition`, `runtimeOpenApiMatchesImplementedRoutes`.

  ```java
  assertThat(actualIdsAfterRetry).hasSize(1);
  assertThat(syncRecordJson).doesNotContain("latitude", "longitude", "samples", "downloadPath");
  assertThat(runtimeOperationKeys).containsAll(verificationContractOperationKeys);
  ```

- [x] **Step 2 — Run RED:** runner `-Run -Tests VaccinationVerificationEndToEndIntegrationTest,VaccinationVerificationSyncIntegrationTest,HealthVaccinationIntegrationTest,SyncPushIntegrationTest`;
  opt-in evidence live chỉ fixture module attachment, không tiêm hoặc thanh toán thật.
- [x] **Step 3 — Implement:** handoff ghi rõ clinical COMPLETED ≠ VERIFIED; sample3/27 không bảo đảm bắt fraud;
  states, independent reviewer, material units/scale, dose snapshot, error/version/key, PHOTO required evidence và late sync amendment.
  API DTO+read projections/openapi parity, default empty optionalfields giữoldconsumers;
  nếu replay response cũ thiếu verification field thì dùng projection mới riêng, không invent trạng thái cũ trong receipt.
  Sync chỉ fields assignee được phép biết, samples/evidence qua authorized online APIs, không mở thêm SyncPush command review.
  FE/mobile pending: camera/picker, label/ear photos, upload scanpoll, offline queue, reviewer UI, physical vial/random visit process.
  Không claim anti-fraud thực địa hoàn tất bằng BE tests.
- [x] **Step 4 — GREEN/final gate:** runner `-Run -Tests '*'` toàn Core; attachment live fixture evidence nếu chưa có;
  schema-upgrade/Agent typed constructors/Work/health/report/sync regression, `git diff --check`, OpenAPI/runtime parity,
  service/worker/parser cleanup. Note blocked FE/field/provider riêng; không commit/push khi chưa được yêu cầu.

## Self-review và trình tự

Spec §§1–2 → V1/V5/V6; session/material §3 → V1/V2; evidence/offline §4 → V1/V4/V6;
sampling/reviewer §5 → V3/V5; API/events §6 → V1–V6; warning giới hạn §7 → V4/V5/V6;
acceptance §8 → named tests + V6. Cả 5 Review Focus có task/test sở hữu.

Trình tự **V1 → V2 → V3 → V4 → V5 → V6** sau attachment; không mở PHOTO/DUAL trước evidence,
không bàn giao session review rời rạc như đã hoàn chỉnh. Native execution giữ state/lock/receipt nhất quán;
review mỗi lát cắt và reviewer cuối nếu tools phù hợp, không spawn agent hàng loạt.
Plan này không bổ sung UC inventory/geofence/video/pHash. Những tính năng đó cần spec riêng,
không trở thành lý do làm kéo dài việc bàn giao attachment và kiểm chứng cơ bản.
