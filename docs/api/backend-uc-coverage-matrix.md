# Backend coverage matrix — UC01–UC41

Snapshot date: 2026-10-01 (auth/email and subscription-policy rows updated).
Current backend source/regression baseline: [module handoff 2026-10-23](backend-module-boundaries-handoff.md).
Cross-domain lifecycle evidence: [business lifecycle matrix](backend-business-lifecycle-evidence.md);
consumer acceptance: [Web/Mobile checklist](frontend-integration-acceptance.md).
Earlier supplemental checkpoint: [2026-10-08](backend-handoff-2026-10-08.md).
This newer checkpoint does not convert pending FE/mobile/production gates into completed UCs.
Baseline UC reference: [BCKL.pdf](../../BCKL.pdf), Table 3.10; subsequent approved
decisions and current contracts extend this baseline. API surface: the OpenAPI
documents linked from [API index](README.md).

This is a work tracker, not a declaration that every listed UC is complete. A
controller, route, or test class proves that a surface exists; it does not prove
all business rules in the report. The 2026-09-29 backend review mapped all 41 UC
to their implemented route, domain policy and relevant tests. “Backend reviewed”
means that bounded contract/policy/persistence evidence was inspected; it does
not prove browser/device, real provider or production acceptance. Test results
are historical unless a dated checkpoint is cited.

| UC | BCKL goal | Backend surface / evidence | Current assessment |
|---|---|---|---|
| 01 | Đăng nhập | `/auth/login`, password and Passkey flows; `AuthServiceTest`, `PasskeyServiceTest`, `FoundationIntegrationTest` | Backend reviewed: login, throttle, account state and session issuance tested; real browser/Passkey acceptance pending |
| 02 | Quản lý thông tin, cấu hình trang trại | `GET/PATCH /farms/{farmId}`, `PATCH /farms/{farmId}/location`; `FarmLocationIntegrationTest` | Backend integration and full Core regression verified 2026-09-29 for persisted farm profile/location fields (name, address, country, province), partial updates, address clearing, validation and owner-only writes; FE acceptance pending |
| 03 | Quản lý tài khoản, trạng thái và vai trò nhân viên | `/farms/{farmId}/workers`, `/auth/worker-invitations/accept`; `FarmWorkerManagementIntegrationTest`, invitation and `WorkerEntitlementIntegrationTest` suites | Email invitation replaces owner-assigned temporary passwords. Pending valid invitations reserve a worker seat; acceptance does not consume another seat. Positive seat changes are guarded under ENFORCE; FE/mobile acceptance pending. See [email handoff](core-email-module-handoff.md) and [policy handoff](subscription-entitlements-handoff.md) |
| 04 | Tiếp nhận, cập nhật và tra cứu hồ sơ bò | `/cattle`, `/cattle/{cattleId}`, `/cattle/{cattleId}/intake`; `CattleLifecycleIntegrationTest`, `CattleEntitlementIntegrationTest` | Backend reviewed: intake atomicity/replay, profile fields, history, search, tenant/role guards and terminal-state restrictions covered; ENFORCE guards new ACTIVE capacity atomically, without blocking existing care/history or deleting over-quota data |
| 05 | Phân bổ, điều chuyển bò giữa chuồng | `/cattle/{cattleId}/movements`; `CattleLifecycleIntegrationTest` | Backend reviewed: movement history, barn capacity, cross-farm references and concurrent allocation covered |
| 06 | Lập lịch, ghi nhận và theo dõi cho ăn | `/feed-types`, `/feeding-schedules`, `/daily-feed-logs`; `FeedingCareIntegrationTest` | Backend reviewed: assignment, occurrence, actual/void, frozen cost, materialization, scope and replay covered; mobile acceptance pending |
| 07 | Chăm sóc, sức khỏe và thuốc | `/care-*`, `/health-records`, `/medications`, `/treatment-records`; `FeedingCareIntegrationTest`, `HealthVaccinationIntegrationTest` | Backend reviewed: care tasks, health history, medicine and treatment snapshots, validation and tenant guards covered |
| 08 | Tăng trưởng, ADG và FCR | cattle growth records, correction detail/PATCH/journal, `/reports/growth`, batch FCR; `GrowthCorrection*`, `CattleLifecycleIntegrationTest`, `GrowthReportIntegrationTest`, `ExpenseFcrIntegrationTest` | Sửa cân online có version/reason/audit/sync: 18 feature tests và 109 hồi quy liên quan PASS (05/10/2026). ADG/FCR/history/export, migration/replay cũ, review fixes và package đã kiểm chứng. Full Core + rerun đúng fixture schema: latest 320 suite/2157 test, 2134 PASS/23 opt-in skip/0 failure/error; lượt full ban đầu exit1 do 67 cleanup-schema failures, xem growth-record-corrections-handoff.md. FE chưa nghiệm thu correction UI |
| 09 | Lịch và kết quả tiêm phòng | `/vaccination-schedules`, targets and `/vaccination-records`; `HealthVaccinationIntegrationTest` | Backend reviewed: target snapshots, worker scope, completion, rescheduling, replay and cross-farm constraints covered |
| 10 | Chẩn đoán sơ bộ bệnh ngoài da bằng ảnh | `/diagnoses/preview`, save/history, `/{id}/image`; DiagnosisAssessment/DiagnosisImage/DiagnosisDownload suites, native ONNX assessment and selector tests | Snapshot warnings (still savable), legacy migration and authenticated private image read implemented; ENFORCE applies to new inference, not history/save/image. Policy evidence uses reused weak-label validation, not clinical validation. FE/mobile and live Core→AI/R2 acceptance remain separate; see diagnosis-assessment-image-access-handoff.md |
| 11 | AI Agent: tra cứu, tư vấn, đề xuất tác vụ | `/agent/*`; agent and `AiEntitlementIntegrationTest` suites; new `AgentGroundedAdviceIntegrationTest` | Bounded catalog/report reads and generated/fallback advice use existing domain policies. Structured ADVICE rechecks source visibility on save/replay; all new advice in a history response shares one authorization transaction, with denied snapshots returning 403. Review fixes and full Core/package verified 05/10/2026: 2206 PASS/23 opt-in skip/0 failure/error (338 suites). Existing capability/admission/action rules remain; live provider/FE gates are in uc11-grounded-advice-handoff.md |
| 12 | Báo cáo, thống kê theo quyền | `/reports/*`, farm finance and platform regional stats | Farm-owner backend scope verified 2026-09-29: herd, growth, health, feeding, FCR, finance/sales and PDF/XLSX exports; focused regression 84/84 and full Core 1,197 tests (10 skipped) passed. SUPER_ADMIN scope is limited to regional aggregates. FE/dashboard acceptance remains pending. |
| 13 | Làm việc ngoại tuyến, đồng bộ hai chiều | `/sync/bootstrap`, changes, push, ack, devices; Sync integration tests | Backend sync surfaces and tests present; real device/offline acceptance pending |
| 14 | Ghi nhận giao dịch xuất bán | `/sale-transactions/*`; `SaleTransactionIntegrationTest` | Backend reviewed: preview/confirm, amount snapshots, partial sale, replay, concurrent terminal events and audit rollback covered |
| 15 | Kế hoạch xuất bán, doanh thu dự kiến | `/sale-plans/*`; `SalePlanIntegrationTest` | Backend reviewed: explicit estimates, per-line rounding, incomplete-plan null revenue, non-reservation, versioning and tenant scope covered |
| 16 | Chuồng nuôi, sức chứa và trạng thái | `/barns`, cattle/barn relations; `CattleLifecycleIntegrationTest` | Backend reviewed: catalog status/read/patch, capacity under concurrency and movement references covered in shared lifecycle suite |
| 17 | Chi phí chăn nuôi | `/expense-records/*`, report expense/financial routes; `ExpenseFcrIntegrationTest` | Backend reviewed: source snapshots, manual corrections, deduplication, role/task scope and rollback covered |
| 18 | Kết thúc nuôi không qua xuất bán | `/cattle-exits`; `CattleExitIntegrationTest` | Backend reviewed: terminal history, replay, post-exit writes, sale/exit race and audit rollback covered |
| 19 | Đăng ký trang trại | `/onboarding/farms`, `/auth/email/verification/*`; registration/verification tests | Registration returns 202 without session; single-use email verification creates owner/farm/default plan and session atomically. Old public `/auth/register` stays removed; see [current handoff](core-email-module-handoff.md) |
| 20 | Đăng xuất | `/auth/logout`, `/auth/logout-all`; `AuthHardeningTest`, `FoundationIntegrationTest` | Backend reviewed: refresh-session revocation and logout-all token version tested; client-side session clearing remains FE acceptance |
| 21 | Khôi phục mật khẩu | `/auth/forgot-password`, `/auth/reset-password`; password delivery/service tests | Reset/security notices covered by backend tests. Shared SMTP renderer/sender provider acceptance verified 2026-09-30; actual inbox and FE link acceptance remain pending |
| 22 | Đổi mật khẩu | `/auth/change-password`; `AuthHardeningTest`, `AuthServiceTest` | Backend reviewed: credential validation and old-session invalidation tested |
| 23 | Quản lý Passkey | `/auth/passkey/*`; Passkey service tests | Surface and tests present; browser/device acceptance remains separate |
| 24 | Cập nhật hồ sơ cá nhân | `/auth/me`; profile integration/authorization tests | Backend verified; FE acceptance pending |
| 25 | Quản lý trạng thái tài khoản nền tảng | `/admin/users*`; account guard/concurrency/audit and worker entitlement tests | Backend verified; enabling an account checks any positive worker-seat changes across its farms under ordered locks in ENFORCE. Existing revocation/audit and role checks remain independent; FE acceptance pending |
| 26 | Quản lý đợt nuôi | `/production-batches*`, batch report/FCR flows; `CattleLifecycleIntegrationTest`, `ExpenseFcrIntegrationTest` | Backend reviewed: batch completion/reassignment, membership history, FCR eligibility and cross-farm/overlap constraints covered in shared suites |
| 27 | Tạo, giao và theo dõi công việc | `/work-tasks*`; work lifecycle/concurrency tests | Backend verified; FE/device acceptance pending |
| 28 | Nhân viên cập nhật, hoàn thành công việc | `/work-tasks/{id}/start`, progress, complete; work tests | Backend verified; FE/device acceptance pending |
| 29 | Xem, đánh dấu và quản lý thông báo | `/notifications*`, preferences and event producers | Backend inbox/preferences and all currently approved event sources reconciled; FE acceptance pending. No platform-wide producer is specified |
| 30 | Chat trực tiếp hoặc nhóm trong trang trại | `/farm-chat/conversations*`; chat authorization, transaction and migration tests | REST meets the stated goal; realtime, receipts, attachments and search are not BCKL requirements |
| 31 | Thành viên trao đổi trực tiếp với hỗ trợ | `/support-conversations*`; support conversation tests | REST exchange meets the stated goal; realtime/presence/attachments are not BCKL requirements |
| 32 | Tạo ticket, bổ sung thông tin, theo dõi trạng thái | `/support-tickets*`; ticket workflow and notification tests | Backend outcome coverage reconciled against BCKL; FE acceptance pending |
| 33 | Admin tiếp nhận, phân loại, xử lý, phản hồi, đóng ticket | `/admin/support-tickets*`; classification/workflow/audit tests | Backend outcome coverage reconciled against BCKL; FE acceptance pending |
| 34 | Xem gói dịch vụ và hạn mức | `/service-plans`, `/farms/{farmId}/subscription/entitlements`; catalog and `EntitlementReadIntegrationTest` suites | Catalog/VND terms and aggregate effective policy/usage API verified. `features`/`limits` remain display metadata; a separate typed policy supplies capabilities/quotas and purchasability. Enforcement implemented but not activated in the real environment; commercial quotas and FE acceptance pending |
| 35 | Đăng ký/nâng cấp gói trả phí | subscription order/lifecycle APIs; order, settlement and entitlement suites | Backend reviewed: payment-verified entitlement, immutable purchased policy snapshots, sequential paid changes and expired-term purchase gap covered. New offers require explicit policy even in OFF/OBSERVE; FE/provider acceptance pending |
| 36 | Thanh toán gói dịch vụ | order checkout, PayOS webhook/reconciliation; payment tests | Backend integration tests exist; live financial settlement should be validated in provider sandbox, not inferred from unit tests |
| 37 | Xem, gia hạn, hạ cấp, hủy đăng ký | active/lifecycle/cancellation APIs; subscription and entitlement timeline tests | Backend reviewed: renewal, queued change, cancellation/readback, late payment recovery, V66 guard and bounded activation lock wait; paid policy resolves by half-open term boundaries independently of scheduler delay. Downgrade preserves data; FE/provider acceptance pending |
| 38 | Quản trị gói dịch vụ | `/admin/service-plans*`, GET/PUT `/admin/service-plans/{id}/policy`; plan admin and policy tests | Version/audit and publish/disable guards verified. Marketing/price history restrictions remain; separate typed policy can be updated for default/subscribed plans without rewriting paid snapshots. Default-policy changes affect default rights immediately; quota values require operator/product approval |
| 39 | Xuất PDF/Excel | farm report export and platform regional export; rendering/limits tests | Regional platform export and backend regression verified; FE acceptance pending |
| 40 | Quản trị danh sách/thông tin/trạng thái trang trại | `/admin/farms*`, status history; platform farm read/status/audit tests | Backend reviewed: admin-only metadata, bounded filtering, versioned status changes and atomic audit; no tenant operational-data bypass |
| 41 | Tra cứu nhật ký và kiểm toán | `/admin/audit-logs`; audit and platform support audit tests | Approved platform-event sources reconciled; backend metadata/filter/access tests verified. FE acceptance pending; farm registration is not separately audited; not immutable or farm-detail audit |

## Review outcome and acceptance boundary

- UC04–09, 14–20, 22, 26, 34–35, 37–38 and 40 received a bounded semantic
  source/test review on 2026-09-29. The earlier completion slices already covered
  the other rows. Test names alone are not a substitute for live acceptance.
- During UC35–38 review, regression tests exposed three server-side defects:
  purchase after an un-cancelled expired paid term failed at settlement; purchase
  in the expiry-to-queued-change gap could collide with already-paid rights; and
  an offer with a pending order could be disabled and then edited. The entitlement,
  preparation and plan-history guards now address these cases. Full regression
  result for this checkpoint is recorded in the backend completion plan.
- `features` and `limits` remain catalog metadata. The metadata-only scope from
  2026-09-29 was extended by the approved separate typed-policy design on
  2026-09-30; capability/quota enforcement is now implemented, not inferred from
  catalog text. See the [completed implementation plan](../superpowers/plans/2026-09-30-subscription-entitlement-enforcement.md)
  and [rollout/FE handoff](subscription-entitlements-handoff.md). Runtime defaults
  remain OFF/NONE; real activation and commercial quota values are not approved
  by passing tests.
- Still requires actual FE/device/provider acceptance: Passkey/browser and email
  delivery (UC01/21/23); mobile/offline sync (UC13); live Core-to-Vision HTTP/R2
  integration (UC10); live Gemini conversation (UC11); live PayOS settlement
  (UC36); and FE flows for account/farm/operations, reports, notifications,
  subscriptions and admin. Production deployment/migrations are not proven by
  the test database.
- UC41's 12 approved sources are metadata events, not an immutable audit trail or
  exhaustive log of all 41 UC. New audit sources are a separate scope decision.

## Backend checkpoint — 2026-10-01

The final Core regression for the entitlement slice passed: **214 suites / 1,440
tests, 0 failures/errors, 10 conditional skips**. Clean package passed with Spring
Boot 4.1.1. ENFORCE, concurrency, downgrade/replay and rollout readiness were
tested on isolated test schemas, not the real environment. Dev/prod Compose
configuration and 35 API documents with 1,655 internal references were checked.
See the [handoff](subscription-entitlements-handoff.md) for skip details and
acceptance gates. This extends existing UCs; the crosswalk still contains 41 UCs.

Before real enforcement: approve explicit default/paid policies and commercial
quota values, reconcile legacy purchased rights in a controlled rollout, then
complete FE/mobile integration acceptance. Do not use synthetic test quotas as
commercial configuration or treat this checkpoint as live-provider acceptance.

This living crosswalk combines repository OpenAPI/source/test inventories with
recorded test checkpoints. The backend review does not certify production
readiness or all external integrations; acceptance evidence must be recorded
separately before final handoff.

### Monthly AI checkpoint — 2026-10-02

UC10/UC11 now join durable farm-wide monthly Agent/Vision pools and safe retry
identity; UC34/UC38 expose schema-2 policy and additive aggregate usage. The UC
crosswalk remains 41, with no new UC invented for metering. Owner/worker share
each farm pool; worker-specific commercial ceilings are not implemented.

Fresh full Core regression after technical wiring and the reviewed admission-clock
fix: **243 suites / 1,753 tests, zero failures/errors, ten opt-in skips**. Expanded
rollout/status/config/readiness focused run passed 78 cases; post-fix focused run
passed 132 cases. Four dummy Compose renders cover dev/prod defaults and overrides.
Fresh Boot 4.1.1 package and final independent review/fix verification are complete;
owned reviewer, verification workers and test schemas are no longer active/present.
See [monthly AI handoff](ai-monthly-usage-handoff.md) for actual evidence and
separate quota approval, live provider, Gateway and FE/mobile acceptance gates.

## Follow-up 06/10/2026 — UC03/08 và vận hành DB

Owner có PATCH alias membership; không sửa tài khoản dùng chung/role/email/password,
không thay invitation/scope/seat. Worker có HTTP/Agent READ/grounded ADVICE FCR trong trại;
confirmation, finance và export PDF/XLSX vẫn owner-only. Focused/linked regression 204 cases
PASS; migration V92, multi-farm, strict JSON/version/no-op, audit/concurrency/revocation và
Agent downgrade/replay/history được kiểm chứng. Full Core/package/review cuối ghi riêng,
không cộng các historical gates thành một command PASS. Xem [handoff](worker-profile-fcr-handoff.md).

Database backup/restore là tooling operator, không UC FE mới. [Runbook](../operations/postgresql-backup-restore-runbook.md)
và [bằng chứng](../operations/postgresql-restore-verification.md) phân biệt mock, real fixture drill,
cleanup và production rollout. Không đồng nhất SQL restore với phục hồi R2/Redis/provider/FE/PITR.
