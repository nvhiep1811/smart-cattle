# Backend coverage matrix — UC01–UC41

Snapshot date: 2026-09-29. Primary functional reference: [BCKL.pdf](../../BCKL.pdf),
Table 3.10. API surface: the OpenAPI documents linked from [API index](README.md).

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
| 03 | Quản lý tài khoản, trạng thái và vai trò nhân viên | `/farms/{farmId}/workers`; `FarmWorkerManagementIntegrationTest` | Backend behavior and regression verified; FE/offline acceptance pending; see completion plan |
| 04 | Tiếp nhận, cập nhật và tra cứu hồ sơ bò | `/cattle`, `/cattle/{cattleId}`, `/cattle/{cattleId}/intake`; `CattleLifecycleIntegrationTest` | Backend reviewed: intake atomicity/replay, profile fields, history, search, tenant/role guards and terminal-state restrictions covered |
| 05 | Phân bổ, điều chuyển bò giữa chuồng | `/cattle/{cattleId}/movements`; `CattleLifecycleIntegrationTest` | Backend reviewed: movement history, barn capacity, cross-farm references and concurrent allocation covered |
| 06 | Lập lịch, ghi nhận và theo dõi cho ăn | `/feed-types`, `/feeding-schedules`, `/daily-feed-logs`; `FeedingCareIntegrationTest` | Backend reviewed: assignment, occurrence, actual/void, frozen cost, materialization, scope and replay covered; mobile acceptance pending |
| 07 | Chăm sóc, sức khỏe và thuốc | `/care-*`, `/health-records`, `/medications`, `/treatment-records`; `FeedingCareIntegrationTest`, `HealthVaccinationIntegrationTest` | Backend reviewed: care tasks, health history, medicine and treatment snapshots, validation and tenant guards covered |
| 08 | Tăng trưởng, ADG và FCR | cattle growth records, `/reports/growth`, batch FCR; `CattleLifecycleIntegrationTest`, `GrowthReportIntegrationTest`, `ExpenseFcrIntegrationTest` | Backend reviewed: historical ADG/recalculation, bounded growth report and FCR eligibility/evidence/concurrency covered |
| 09 | Lịch và kết quả tiêm phòng | `/vaccination-schedules`, targets and `/vaccination-records`; `HealthVaccinationIntegrationTest` | Backend reviewed: target snapshots, worker scope, completion, rescheduling, replay and cross-farm constraints covered |
| 10 | Chẩn đoán sơ bộ bệnh ngoài da bằng ảnh | `/diagnoses/preview`, save/history; Core diagnosis tests and AI Service `OnnxEndToEndInferenceTest` | Core contract/storage and real ONNX inference test coverage exist; live Core-to-Vision HTTP/R2 integration remains separate |
| 11 | AI Agent: tra cứu, tư vấn, đề xuất tác vụ | `/agent/*`; agent tests and full Core regression | Bounded reads now include UC12 herd/health/feeding reports through owner-authorized services; guarded actions, history and planner failure verified. Live provider and FE/mobile acceptance pending. |
| 12 | Báo cáo, thống kê theo quyền | `/reports/*`, farm finance and platform regional stats | Farm-owner backend scope verified 2026-09-29: herd, growth, health, feeding, FCR, finance/sales and PDF/XLSX exports; focused regression 84/84 and full Core 1,197 tests (10 skipped) passed. SUPER_ADMIN scope is limited to regional aggregates. FE/dashboard acceptance remains pending. |
| 13 | Làm việc ngoại tuyến, đồng bộ hai chiều | `/sync/bootstrap`, changes, push, ack, devices; Sync integration tests | Backend sync surfaces and tests present; real device/offline acceptance pending |
| 14 | Ghi nhận giao dịch xuất bán | `/sale-transactions/*`; `SaleTransactionIntegrationTest` | Backend reviewed: preview/confirm, amount snapshots, partial sale, replay, concurrent terminal events and audit rollback covered |
| 15 | Kế hoạch xuất bán, doanh thu dự kiến | `/sale-plans/*`; `SalePlanIntegrationTest` | Backend reviewed: explicit estimates, per-line rounding, incomplete-plan null revenue, non-reservation, versioning and tenant scope covered |
| 16 | Chuồng nuôi, sức chứa và trạng thái | `/barns`, cattle/barn relations; `CattleLifecycleIntegrationTest` | Backend reviewed: catalog status/read/patch, capacity under concurrency and movement references covered in shared lifecycle suite |
| 17 | Chi phí chăn nuôi | `/expense-records/*`, report expense/financial routes; `ExpenseFcrIntegrationTest` | Backend reviewed: source snapshots, manual corrections, deduplication, role/task scope and rollback covered |
| 18 | Kết thúc nuôi không qua xuất bán | `/cattle-exits`; `CattleExitIntegrationTest` | Backend reviewed: terminal history, replay, post-exit writes, sale/exit race and audit rollback covered |
| 19 | Đăng ký trang trại | `/onboarding/farms`; `FoundationIntegrationTest`, `AuthRegistrationRouteIntegrationTest` | Backend reviewed: atomic owner/farm/default-plan registration and duplicate/invalid input; old public `/auth/register` stays removed |
| 20 | Đăng xuất | `/auth/logout`, `/auth/logout-all`; `AuthHardeningTest`, `FoundationIntegrationTest` | Backend reviewed: refresh-session revocation and logout-all token version tested; client-side session clearing remains FE acceptance |
| 21 | Khôi phục mật khẩu | `/auth/forgot-password`, `/auth/reset-password`; password delivery/service tests | Surface and tests present; email-provider acceptance is environment-dependent |
| 22 | Đổi mật khẩu | `/auth/change-password`; `AuthHardeningTest`, `AuthServiceTest` | Backend reviewed: credential validation and old-session invalidation tested |
| 23 | Quản lý Passkey | `/auth/passkey/*`; Passkey service tests | Surface and tests present; browser/device acceptance remains separate |
| 24 | Cập nhật hồ sơ cá nhân | `/auth/me`; profile integration/authorization tests | Backend verified; FE acceptance pending |
| 25 | Quản lý trạng thái tài khoản nền tảng | `/admin/users*`; account guard/concurrency/audit tests | Backend verified; FE acceptance pending |
| 26 | Quản lý đợt nuôi | `/production-batches*`, batch report/FCR flows; `CattleLifecycleIntegrationTest`, `ExpenseFcrIntegrationTest` | Backend reviewed: batch completion/reassignment, membership history, FCR eligibility and cross-farm/overlap constraints covered in shared suites |
| 27 | Tạo, giao và theo dõi công việc | `/work-tasks*`; work lifecycle/concurrency tests | Backend verified; FE/device acceptance pending |
| 28 | Nhân viên cập nhật, hoàn thành công việc | `/work-tasks/{id}/start`, progress, complete; work tests | Backend verified; FE/device acceptance pending |
| 29 | Xem, đánh dấu và quản lý thông báo | `/notifications*`, preferences and event producers | Backend inbox/preferences and all currently approved event sources reconciled; FE acceptance pending. No platform-wide producer is specified |
| 30 | Chat trực tiếp hoặc nhóm trong trang trại | `/farm-chat/conversations*`; chat authorization, transaction and migration tests | REST meets the stated goal; realtime, receipts, attachments and search are not BCKL requirements |
| 31 | Thành viên trao đổi trực tiếp với hỗ trợ | `/support-conversations*`; support conversation tests | REST exchange meets the stated goal; realtime/presence/attachments are not BCKL requirements |
| 32 | Tạo ticket, bổ sung thông tin, theo dõi trạng thái | `/support-tickets*`; ticket workflow and notification tests | Backend outcome coverage reconciled against BCKL; FE acceptance pending |
| 33 | Admin tiếp nhận, phân loại, xử lý, phản hồi, đóng ticket | `/admin/support-tickets*`; classification/workflow/audit tests | Backend outcome coverage reconciled against BCKL; FE acceptance pending |
| 34 | Xem gói dịch vụ và hạn mức | `/service-plans`; `ServicePlanCatalogIntegrationTest` | Backend reviewed: public active/default catalog and VND terms covered; `features`/`limits` intentionally remain display metadata, not runtime enforcement (approved 2026-09-29) |
| 35 | Đăng ký/nâng cấp gói trả phí | subscription order/lifecycle APIs; order and settlement tests | Backend reviewed: payment-verified entitlement, sequential paid changes and expired-term purchase gap covered; FE/provider acceptance pending |
| 36 | Thanh toán gói dịch vụ | order checkout, PayOS webhook/reconciliation; payment tests | Backend integration tests exist; live financial settlement should be validated in provider sandbox, not inferred from unit tests |
| 37 | Xem, gia hạn, hạ cấp, hủy đăng ký | active/lifecycle/cancellation APIs; subscription tests | Backend reviewed: renewal, queued change, cancellation/readback, late payment recovery, V66 guard and bounded activation lock wait; FE/provider acceptance pending |
| 38 | Quản trị gói dịch vụ | `/admin/service-plans*`; plan admin/lifecycle tests | Backend reviewed: admin/version/audit guards, publish/disable, configuration lock once subscription or order history exists; `features`/`limits` remain metadata |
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
- Keep `features` and `limits` as catalog metadata under the approved current
  contract. This is **not** plan-based feature gating or quota enforcement; such
  enforcement needs a separate policy and implementation if later required.
- Still requires actual FE/device/provider acceptance: Passkey/browser and email
  delivery (UC01/21/23); mobile/offline sync (UC13); live Core-to-Vision HTTP/R2
  integration (UC10); live Gemini conversation (UC11); live PayOS settlement
  (UC36); and FE flows for account/farm/operations, reports, notifications,
  subscriptions and admin. Production deployment/migrations are not proven by
  the test database.
- UC41's 12 approved sources are metadata events, not an immutable audit trail or
  exhaustive log of all 41 UC. New audit sources are a separate scope decision.

This living crosswalk combines repository OpenAPI/source/test inventories with
recorded test checkpoints. The backend review does not certify production
readiness or all external integrations; acceptance evidence must be recorded
separately before final handoff.
