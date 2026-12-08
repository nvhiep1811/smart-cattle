# Báo cáo triển khai — Nhập bò · Đợt 1a

Ngày: 2026-12-08  
Kế hoạch: `docs/superpowers/plans/2026-12-08-nhap-bo-dot-1a.md`  
Đặc tả: `docs/superpowers/specs/2026-12-06-nhap-bo-tu-nhap-design.md`

---

## Task 1: Tách phần mở lô ra khỏi lúc duyệt nhập

- **Kết quả impact:**
  - `IntakeAcceptance` (GitNexus MCP `impact --direction upstream`, do CLI `node .gitnexus/run.cjs` gọi trình build tương tác nên dùng trực tiếp GitNexus MCP cùng chỉ mục): `risk: UNKNOWN`, `impactedCount: 0`.
  - Xác nhận bằng `git grep`: chỉ `TaskReviewService` tiêm và gọi `IntakeAcceptance`.
- **File đã tạo / sửa:**
  - Tạo: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeLots.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeAcceptance.java`
- **Lệnh test & kết quả:**
  - Chạy trong container `maven:3-eclipse-temurin-25` (máy host chỉ có JDK 17/21 trong khi dự án biên dịch `--release 25`), dùng `--env-file .env`, trỏ Postgres test `host.docker.internal:55432/smartcattle_test`, `APP_AI_ENABLED=false`, `EMAIL_OUTBOX_DELIVERY_ENABLED=false`:
    `mvn -o test -Dtest='TaskAcceptanceIntegrationTest,LotDocumentIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`
  - Kết quả: **91/91 PASS** (`TaskAcceptanceIntegrationTest`: 90/90, `LotDocumentIntegrationTest`: 1/1; 0 failures, 0 errors, 0 skipped).
- **Khác biệt so với kế hoạch:**
  - Chạy `mvn` trong image `maven:3-eclipse-temurin-25` thay vì `./mvnw` trực tiếp trên host vì host không có JDK 25; mọi cấu hình DB test `:55432`, `APP_AI_ENABLED=false` và cờ Maven `-o -Dtest=...` giữ đúng.
  - Dùng GitNexus MCP tool thay vì `node .gitnexus/run.cjs` vì CLI wrapper bật menu tương tác chọn gói native build.

---

## Task 2: Tạo chuồng mới cùng lúc với lần nhập (dùng cho cả khung Giao)

- **Kết quả impact:**
  - `LotOpening` (GitNexus MCP `impact --direction upstream`): `risk: LOW`, `impactedCount: 2` (`CatalogService` implements, `IntakeAcceptance` imports).
  - `IntakeOrderService` (GitNexus MCP `impact --direction upstream`): `risk: UNKNOWN`, `impactedCount: 0`. Xác nhận bằng `git grep`: chỉ `IntakeOrderController` gọi.
- **File đã tạo / sửa:**
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/catalog/api/LotOpening.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/catalog/service/CatalogService.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderDtos.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderService.java`
  - Tạo: `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/intake/IntakeNewBarnIntegrationTest.java`
- **Lệnh test & kết quả:**
  - TDD RED: `mvn -o test -Dtest=IntakeNewBarnIntegrationTest` → **FAIL** (2 failures đúng kỳ vọng: `aShortIntakeOpensANewBarnInTheSameStep` nhận 409 thay vì 201; `theNewBarnMustTakeSomeCows` nhận 201 thay vì 400; 1 lỗi SQL test cột `status` của `ear_tags` đã sửa ngay).
  - TDD GREEN + Kiến trúc: `mvn -o test -Dtest='IntakeNewBarnIntegrationTest,BackendArchitectureTest'` → **13/13 PASS** (`IntakeNewBarnIntegrationTest`: 3/3, `BackendArchitectureTest`: 10/10).
  - Hồi quy Task 1: `mvn -o test -Dtest='TaskAcceptanceIntegrationTest,LotDocumentIntegrationTest'` → **91/91 PASS** (0 failures, 0 errors, 0 skipped).
- **Khác biệt so với kế hoạch:** Không có.

---

## Task 3: Endpoint Tự nhập `POST /intake-orders/self`

- **Số migration đã chọn:** `V253__intake_self_entered.sql` (số cao nhất trước đó là `V252__subscription_contracted_price.sql`).
- **Kết quả impact:**
  - `IntakeOrderRepository` (GitNexus MCP `impact --direction upstream`): `risk: UNKNOWN`, `impactedCount: 0`. Xác nhận bằng `git grep`: chỉ `IntakeAcceptance`, `IntakeLineService`, `IntakeOrderService` gọi.
  - `IntakeOrderController` (GitNexus MCP `impact --direction upstream`): `risk: UNKNOWN`, `impactedCount: 0`. Xác nhận bằng `git grep`: REST controller, không có caller Java trực tiếp.
- **File đã tạo / sửa:**
  - Tạo: `services/core-service/src/main/resources/db/migration/V253__intake_self_entered.sql`
  - Tạo: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/SelfIntakeService.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderDtos.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderRepository.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderController.java`
  - Tạo: `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/intake/SelfIntakeIntegrationTest.java`
- **Lệnh test & kết quả:**
  - TDD RED: `mvn -o test -Dtest=SelfIntakeIntegrationTest` → **14/14 FAIL** (tất cả trả 404 trước khi có endpoint).
  - TDD GREEN: `mvn -o test -Dtest=SelfIntakeIntegrationTest` → **14/14 PASS**.
  - Kiến trúc: `mvn -o test -Dtest=BackendArchitectureTest` → **10/10 PASS**.
  - Hồi quy:
    - `IntakeNewBarnIntegrationTest,CattleLifecycleIntegrationTest,EarTagIntegrationTest`: **30/30 PASS** (3 + 18 + 9; chạy sạch).
    - `TaskAcceptanceIntegrationTest,LotDocumentIntegrationTest` (sau khi xoá `target/classes` biên dịch sạch tránh bytecode tạm của IDE): **91/91 PASS** (90 + 1).
- **Khác biệt so với kế hoạch:**
  - Trong `SelfIntakeIntegrationTest`, thêm `@TestConfiguration EnforceReadiness` cấu hình `service_plans` và `LegacyEntitlementReviewService` ngay sau `flyway.migrate()` để `EntitlementStartupValidator` đạt trạng thái sẵn sàng ở chế độ `ENFORCE` trên schema riêng `self_intake_verify` mà không lệ thuộc kiểm tra hostname loopback của `AiMeteredAgentHttpTestDatabase.Readiness`.

---

## Task 4: OpenAPI và client web

- **Kết quả impact:** Sửa file hợp đồng YAML và sinh lại file generated; thêm mới `enterIntake` và `useEnterIntake` (không đổi chữ ký hàm cũ).
- **File đã tạo / sửa:**
  - Sửa: `docs/api/openapi-task-acceptance-v1.yaml`
  - Sinh lại: `apps/web-admin/src/api/generated/task-acceptance.ts` (và các file generated đồng bộ qua `npm run gen:api`)
  - Sửa: `apps/web-admin/src/api/tenant/intake.ts`
  - Sửa: `apps/web-admin/src/hooks/queries/tenant/useIntake.ts`
- **Lệnh test & kết quả:**
  - `cd apps/web-admin && npm run gen:api` → `Generated 59 API type files in src/api/generated` (exit 0).
  - `cd apps/web-admin && npm run typecheck` → **PASS** (exit 0).
- **Khác biệt so với kế hoạch:**
  - `useEnterIntake()` nhận `{ body: SelfIntakeRequest; idempotencyKey: string }` để `SelfIntakeDrawer` giữ cố định một `Idempotency-Key` trong `useRef` xuyên suốt vòng đời mở khung theo Review Focus #5.

---

## Task 5: Logic thuần của bảng Tự nhập (có test)

- **Kết quả impact:** File mới hoàn toàn, không sửa code có sẵn.
- **File đã tạo / sửa:**
  - Tạo: `apps/web-admin/src/components/domain/condition.ts`
  - Tạo: `apps/web-admin/src/components/domain/__tests__/condition.test.ts`
  - Tạo: `apps/web-admin/src/modules/tenant/barns/selfIntake/rows.ts`
  - Tạo: `apps/web-admin/src/modules/tenant/barns/selfIntake/__tests__/rows.test.ts`
- **Lệnh test & kết quả:**
  - TDD RED: `cd apps/web-admin && node --test src/modules/tenant/barns/selfIntake/__tests__/rows.test.ts src/components/domain/__tests__/condition.test.ts` → **2/2 FAIL** (`ERR_MODULE_NOT_FOUND`).
  - TDD GREEN: `cd apps/web-admin && node --test src/modules/tenant/barns/selfIntake/__tests__/rows.test.ts src/components/domain/__tests__/condition.test.ts` → **11/11 PASS**.
  - `cd apps/web-admin && npm run typecheck` → **PASS**.
- **Khác biệt so với kế hoạch:**
  - Xuất thêm helper nhỏ `rowCellId(rowKey, field)` trong `rows.ts` để tránh cảnh báo `react-refresh/only-export-components` ở `SelfIntakeTable.tsx`.

---

## Task 6: Ô chọn Tình trạng trên web

- **Kết quả impact:** File mới hoàn toàn, không sửa code có sẵn.
- **File đã tạo / sửa:**
  - Tạo: `apps/web-admin/src/components/domain/ConditionPicker.tsx`
- **Lệnh test & kết quả:**
  - `cd apps/web-admin && npm run typecheck && npx eslint src/components/domain/ConditionPicker.tsx` → **PASS** (0 errors, 0 warnings).
- **Khác biệt so với kế hoạch:** Không có.


---

## Task 7: Khung Tự nhập (`SelfIntakeDrawer`)

- **Impact (`gitnexus` MCP):**
  - `SelfIntakeDrawer` / `BarnsPage`: kiểm tra tác động ngược; `SelfIntakeDrawer` chỉ được gọi bởi `BarnsPage.tsx` (khu vực `onIntake`, không đụng phần `emptyLot / Đang gắn lô trống`).
  - `useEnterIntake`: hook mới tạo ở Task 4, chỉ được gọi bởi `SelfIntakeDrawer.tsx`; bổ sung `networkMode: 'always'` để khi mất mạng mutation báo lỗi ngay lập tức và giữ nguyên các dòng đã nhập thay vì bị TanStack Query tạm dừng ngầm.
- **File tạo mới / thay đổi:**
  - Create: `apps/web-admin/src/modules/tenant/barns/selfIntake/BarnShortage.tsx`
  - Create: `apps/web-admin/src/modules/tenant/barns/selfIntake/SelfIntakeTable.tsx`
  - Modify: `apps/web-admin/src/modules/tenant/barns/components/SelfIntakeDrawer.tsx`
  - Modify: `apps/web-admin/src/modules/tenant/barns/pages/BarnsPage.tsx` (chỉ truyền `onDone={(text) => setNotice(text)}` cho `SelfIntakeDrawer`)
  - Modify: `apps/web-admin/src/hooks/queries/tenant/useIntake.ts` (thêm `networkMode: 'always'` trên `useEnterIntake`)
- **Kiểm tra & Test:**
  - `cd apps/web-admin && npm run typecheck` → **PASS**
  - `cd apps/web-admin && npx eslint src/modules/tenant/barns/components/SelfIntakeDrawer.tsx src/modules/tenant/barns/selfIntake/BarnShortage.tsx src/modules/tenant/barns/selfIntake/SelfIntakeTable.tsx src/modules/tenant/barns/pages/BarnsPage.tsx` → **PASS** (0 errors, 0 warnings)
  - `cd apps/web-admin && node --test src/components/domain/__tests__/condition.test.ts src/modules/tenant/barns/selfIntake/__tests__/rows.test.ts` → **11/11 PASS**
  - Build lại container dev `smartcattle-core` (áp dụng migration `V253__intake_self_entered.sql`), kiểm thử E2E thực tế trên web dev (`http://localhost:5174`, cửa sổ `1728×996`) trên một trại thử cô lập tạm thời (đã xoá sạch sau khi kiểm thử, không đụng dữ liệu `Trang trại Đồng Xanh`):
    1. Kịch bản 1 (Nhập 3 con: 2 thẻ kho `VN-1A-001`, `VN-1A-002`, 1 thẻ mang sẵn `OWN-1A-01`): **PASS** — `POST /api/v1/intake-orders/self` trả `201`, hiện thông báo `"Đã nhập 3 con vào lô Brahman đỏ · 08/12"`, thẻ `Chuồng A` cập nhật 3/10 con và cân TB 405 kg.
    2. Kịch bản 2 (Nhiệt 39,5 khoá `Khoẻ`; 39,4 mở lại `Khoẻ`): **PASS**.
    3. Kịch bản 3 (Hai dòng trùng mã `dup-01` / `DUP-01`): **PASS** — dòng 2 viền đỏ (`aria-invalid="true"`), chân form hiện `"Còn 1 chỗ cần sửa: dòng 2"` với nút nhảy tới đúng ô; đóng khi đang gõ dở mở `ConfirmDialog` `"Bỏ các dòng đã nhập?"`.
    4. Kịch bản 4 (Thiếu chỗ + Tạo chuồng mới `Chuồng Mới B2` ngay trong khung): **PASS** — tạo chuồng mới và xếp đủ 3 con vào cùng lô `Charolais · 08/12` (2 con `Chuồng B`, 1 con `Chuồng Mới B2`).
    5. Kịch bản 5 (Tắt mạng → bấm Lưu → hiện lỗi mạng & giữ nguyên dòng đã nhập → bật mạng → bấm Lưu lại với cùng `Idempotency-Key`): **PASS** — chỉ tạo đúng 1 con `OWN-NET-01`.
    6. Kịch bản 6 (Mở trang con bò `VN-1A-001` và kiểm tra `/cattle/{id}/intake-record`): **PASS** — `workTaskId = null`, `recordedByName = "Nguyễn Minh An"` (chủ trại), hiển thị 412 kg, 38,6 °C, khám lúc nhập: khoẻ.
- **Ảnh chụp màn hình (`1728×996`):**
  - [01-fever-39-5-locks-well.png](./nhap-bo-1a-shots/01-fever-39-5-locks-well.png) — Nhiệt 39,5 °C khoá lựa chọn `Khoẻ`
  - [02-duplicate-tag-footer-jump.png](./nhap-bo-1a-shots/02-duplicate-tag-footer-jump.png) — Trùng mã thẻ dòng 2 & chân form nhảy tới `dòng 2`
  - [03-self-intake-3-cows-filled.png](./nhap-bo-1a-shots/03-self-intake-3-cows-filled.png) — Điền đủ 3 con (2 thẻ kho + 1 thẻ mang sẵn)
  - [04-self-intake-saved-barns.png](./nhap-bo-1a-shots/04-self-intake-saved-barns.png) — Sau khi lưu: thông báo + `Chuồng A` có lô mới 3/10 con
  - [05-shortage-new-barn.png](./nhap-bo-1a-shots/05-shortage-new-barn.png) — Thiếu chỗ + mở form `Tạo chuồng mới` (`Chuồng Mới B2`)
  - [06-shortage-new-barn-saved.png](./nhap-bo-1a-shots/06-shortage-new-barn-saved.png) — Sau khi lưu: `Chuồng Mới B2` xuất hiện cùng lô `Charolais · 08/12`
  - [07-offline-retry-kept.png](./nhap-bo-1a-shots/07-offline-retry-kept.png) — Mất mạng hiện lỗi ở chân form, giữ nguyên dòng đã gõ
  - [08-cow-intake-history.png](./nhap-bo-1a-shots/08-cow-intake-history.png) — Trang chi tiết con bò `VN-1A-001` vừa nhập
- **Khác biệt so với kế hoạch:**
  - Chuyển hàm tiện ích thuần `rowCellId` từ `SelfIntakeTable.tsx` sang `rows.ts` để tuân thủ luật `react-refresh/only-export-components` của ESLint.
  - Bổ sung `networkMode: 'always'` trong `useEnterIntake` (phát hiện qua kịch bản 5 khi tắt mạng) để báo lỗi ngay và giữ nguyên dòng thay vì bị TanStack Query tạm dừng ngầm.
  - Tăng độ rộng `<select>` chọn nguồn thẻ trong `SelfIntakeTable.tsx` từ `104px` lên `126px` sau khi rà ảnh chụp để chữ `"Thẻ mang sẵn"` không bị cắt mép.

---

## Task 8: Khung Giao có thêm "Tạo chuồng mới"

- **Impact (`gitnexus` MCP):**
  - `NewTaskSheet` (upstream): `risk: LOW`, 1 caller trực tiếp (`TodayTasksPage`).
- **File tạo mới / thay đổi:**
  - Modify: `apps/web-admin/src/modules/tenant/tasks/components/NewTaskSheet.tsx`
- **Kiểm tra & Test:**
  - `cd apps/web-admin && npm run typecheck` → **PASS**
  - `cd apps/web-admin && npx eslint src/modules/tenant/tasks/components/NewTaskSheet.tsx` → **PASS** (0 errors)
  - Kiểm thử E2E trên dev (`http://localhost:5174`, cửa sổ `1728×996`): Việc hôm nay → Giao việc → Nhập bò (4 con, chọn `Chuồng D` sức chứa 2) → khối thiếu chỗ hiện nút `Tạo chuồng mới` → nhập `Chuồng Mới D2` (sức chứa mặc định 2) → bấm `Giao việc` → `POST /api/v1/intake-orders` trả `201`, `GET /api/v1/work-tasks/{id}/intake` trả đủ 2 chuồng `["Chuồng D", "Chuồng Mới D2"]` và `work_tasks.location = "Chuồng D, Chuồng Mới D2"`.
- **Ảnh chụp màn hình (`1728×996`):**
  - [09-assign-intake-new-barn.png](./nhap-bo-1a-shots/09-assign-intake-new-barn.png) — Khung Giao việc Nhập bò thiếu chỗ + `Tạo chuồng mới` (`Chuồng Mới D2`)
  - [10-assign-intake-created.png](./nhap-bo-1a-shots/10-assign-intake-created.png) — Sau khi Giao việc thành công trên trang Việc hôm nay
- **Khác biệt so với kế hoạch:** Không có.


---

## Task 9: Bản dịch, kiểm tra cuối, phân tích thay đổi

- **Bản dịch (i18n):**
  - Chạy `cd apps/web-admin && npm run i18n` (trích xuất 4.139 chuỗi, có 86 chuỗi mới thiếu bản dịch tiếng Anh).
  - Điền đủ 86/86 bản dịch tiếng Anh trong `apps/web-admin/src/locales/en.po`.
  - Chạy `cd apps/web-admin && npm run i18n:compile && npm run i18n:check`:
    - `PASS sync: Catalogs are in sync with extract output.`
    - `PASS missing: No missing translations found before applying fallbackLocales.`
- **File tạo mới / thay đổi ở Task 9:**
  - Modify: `apps/web-admin/src/locales/{vi,en}.po`, `apps/web-admin/src/locales/{vi,en}.ts` (sinh lại từ Lingui; repo này cấu hình 2 locale `vi` và `en`)
  - Modify: `apps/web-admin/src/components/domain/__tests__/condition.test.ts` (thêm `/* eslint-disable lingui/no-unlocalized-strings */` ở đầu file test thuần để `npm run lint` sạch lỗi)
- **Kiểm tra toàn bộ Web (`apps/web-admin`):**
  - `npm run typecheck` → **PASS** (0 errors)
  - `npm run lint` → **PASS** (0 errors; các warning còn lại chỉ thuộc các file có sẵn ngoài đợt 1a, 0 warning ở mọi file tạo/sửa của đợt 1a)
  - `find src -path '*/__tests__/*.test.ts' -print0 | xargs -0 node --test` → **65/65 PASS** (0 fail)
- **Kiểm tra toàn bộ Server (`services/core-service`, trong container `maven:3-eclipse-temurin-25`, Postgres test `127.0.0.1:55432`, `APP_AI_ENABLED=false`):**
  - Lệnh: `rm -rf target/classes && mvn -o -q test -Dtest='SelfIntakeIntegrationTest,IntakeNewBarnIntegrationTest,TaskAcceptanceIntegrationTest,LotDocumentIntegrationTest,CattleLifecycleIntegrationTest,EarTagIntegrationTest,BarnSlotIntegrationTest,LotBarnIntegrationTest,BackendArchitectureTest' -Dsurefire.failIfNoSpecifiedTests=false`
  - Kết quả từ Surefire XML: **156/156 PASS** (0 failures, 0 errors, 0 skipped):
    - `SelfIntakeIntegrationTest`: 14/14 PASS
    - `IntakeNewBarnIntegrationTest`: 3/3 PASS
    - `TaskAcceptanceIntegrationTest`: 90/90 PASS
    - `LotDocumentIntegrationTest`: 1/1 PASS
    - `CattleLifecycleIntegrationTest`: 23/23 PASS
    - `EarTagIntegrationTest`: 4/4 PASS
    - `BarnSlotIntegrationTest`: 6/6 PASS
    - `LotBarnIntegrationTest`: 5/5 PASS
    - `BackendArchitectureTest`: 10/10 PASS
- **Phân tích thay đổi (`gitnexus` MCP `detect_changes({scope: "all", repo: "smart-cattle"})`, không `partial`, không `truncated`):**
  - Ghi chú công cụ: `node .gitnexus/run.cjs` bị dừng ở hộp thoại tương tác `pnpm` build native package nên chạy trực tiếp qua MCP server `gitnexus` của cùng chỉ mục `smart-cattle`.
  - Tóm tắt:
    - `changed_count`: 171 symbols
    - `changed_files`: 46 files (bao gồm cả các thay đổi chưa commit có sẵn từ trước khi bắt đầu đợt 1a trong cùng working tree)
    - `affected_count`: 27 execution processes (`partial`: none, `truncated`: none)
    - `risk_level`: `critical` (mức tổng hợp của toàn bộ 46 file chưa commit trong working tree)
  - Các execution flows chịu ảnh hưởng liên quan đến đợt 1a (đều đã có kiểm thử tích hợp/E2E đi qua và PASS):
    - `NewTaskSheet → Overlap`, `NewTaskSheet → Pad` (Task 8 — tạo chuồng mới trong `NewTaskSheet`, đã xác nhận qua E2E trên dev)
    - `CreateBarn → Require / Select / FindByFarmIdAndUserId / GetDefaultMessage / RequireWriteAdmission` (Task 2 — `CatalogService.createBarn` uỷ quyền qua `LotOpening.openBarn`, đã kiểm thử qua `IntakeNewBarnIntegrationTest` + `BarnSlotIntegrationTest`)
    - `Create → Expired / Hash / Response / RequireWriteAdmission / Select / FindByFarmIdAndUserId / GetDefaultMessage` (Task 2 & 3 — `IntakeOrderService.create` và `SelfIntakeService`, đã kiểm thử qua `IntakeNewBarnIntegrationTest` + `SelfIntakeIntegrationTest` + `TaskAcceptanceIntegrationTest`)
    - `Accepted → Head / Texts / Pending` (Task 1 — `IntakeAcceptance` tái dùng `IntakeLots`, đã kiểm thử qua `TaskAcceptanceIntegrationTest` 90/90 PASS)
    - Các luồng `Upload → ...` thuộc phần thay đổi có sẵn trước đó ngoài đợt 1a (không đụng tới trong đợt 1a).
- **Khác biệt so với kế hoạch:**
  - `pseudo.po` không được `lingui extract` tạo/cập nhật thêm vì cấu hình Lingui hiện tại của `apps/web-admin` chỉ quản lý 2 locale `vi` và `en`.

---

## Tổng hợp cuối đợt 1a

- **Migration mới:** `services/core-service/src/main/resources/db/migration/V253__intake_self_entered.sql` (số `V` tiếp theo sau `V252`).
- **Danh sách file theo từng task:**
  - **Task 1:** `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeLots.java` (create), `IntakeAcceptance.java` (modify).
  - **Task 2:** `LotOpening.java`, `CatalogService.java`, `IntakeOrderDtos.java`, `IntakeOrderService.java` (modify), `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/intake/IntakeNewBarnIntegrationTest.java` (create).
  - **Task 3:** `V253__intake_self_entered.sql`, `SelfIntakeService.java`, `SelfIntakeIntegrationTest.java` (create); `IntakeOrderDtos.java`, `IntakeOrderRepository.java`, `IntakeOrderController.java` (modify).
  - **Task 4:** `docs/api/openapi-task-acceptance-v1.yaml`, `apps/web-admin/src/api/generated/*` (sinh lại qua `npm run gen:api`), `apps/web-admin/src/api/tenant/intake.ts`, `apps/web-admin/src/hooks/queries/tenant/useIntake.ts` (modify).
  - **Task 5:** `apps/web-admin/src/components/domain/condition.ts`, `apps/web-admin/src/components/domain/__tests__/condition.test.ts`, `apps/web-admin/src/modules/tenant/barns/selfIntake/rows.ts`, `apps/web-admin/src/modules/tenant/barns/selfIntake/__tests__/rows.test.ts` (create).
  - **Task 6:** `apps/web-admin/src/components/domain/ConditionPicker.tsx` (create).
  - **Task 7:** `apps/web-admin/src/modules/tenant/barns/selfIntake/BarnShortage.tsx`, `SelfIntakeTable.tsx` (create); `SelfIntakeDrawer.tsx`, `BarnsPage.tsx`, `useIntake.ts` (modify).
  - **Task 8:** `apps/web-admin/src/modules/tenant/tasks/components/NewTaskSheet.tsx` (modify).
  - **Task 9:** `apps/web-admin/src/locales/{vi,en}.{po,ts}`, `apps/web-admin/src/components/domain/__tests__/condition.test.ts` (modify).
- **Trạng thái Git:** Chưa commit, chưa push, chưa stash/checkout/restore/reset bất kỳ file nào; giữ nguyên toàn bộ phần `emptyLot / Đang gắn lô trống` và các thay đổi sẵn có ngoài phạm vi đợt 1a.
