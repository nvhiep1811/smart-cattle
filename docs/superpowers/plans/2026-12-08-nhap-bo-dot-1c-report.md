# Báo cáo triển khai — Nhập bò · Đợt 1c

Ngày: 2026-12-08  
Kế hoạch: `docs/superpowers/plans/2026-12-08-nhap-bo-dot-1c.md`  
Đặc tả: `docs/superpowers/specs/2026-12-06-nhap-bo-tu-nhap-design.md` (mục 5.7, 5.8)

---

## Task 1: Endpoint `POST /cattle/{cattleId}/owner-readings` (TDD)

- **Kết quả impact (GitNexus MCP `impact --direction upstream`):**
  - `ReadingsRepository`: `risk: LOW`, `impactedCount: 1` (`ReadingReviewService.java`). Chỉ bổ sung hàm đọc `cattleStatus(UUID farm, UUID cattle)` (không đổi hàm cũ).
  - Các class mới (`OwnerReadingDtos`, `OwnerReadingService`, `OwnerReadingController`) không sửa hành vi endpoint cũ.
- **File đã tạo / sửa:**
  - Tạo: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/acceptance/OwnerReadingDtos.java`
  - Tạo: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/acceptance/OwnerReadingService.java`
  - Tạo: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/acceptance/OwnerReadingController.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/acceptance/ReadingsRepository.java` (thêm `cattleStatus`, bỏ hoàn toàn `JdbcTemplate` khỏi `OwnerReadingService` để tuân thủ `BackendArchitectureTest`)
  - Tạo: `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/acceptance/OwnerReadingIntegrationTest.java`
- **Hành vi đã xác minh (TDD):**
  - `mvn -o -q test -Dtest='OwnerReadingIntegrationTest,BackendArchitectureTest' -Dsurefire.failIfNoSpecifiedTests=false` → **14/14 PASS** (`OwnerReadingIntegrationTest`: 4/4, `BackendArchitectureTest`: 10/10):
    1. Chủ trại ghi cân + nhiệt bình thường + `Khoẻ` → ghi ngay vào `growth_records` và `health_records` với tiêu đề `"Chủ trại ghi · không ảnh · HH:mm"`, không mở Sổ bệnh; gọi lại cùng `Idempotency-Key` trả cùng kết quả, không nhân đôi bản ghi.
    2. Nhiệt 39,5 °C + `healthy=true` → 400 với lỗi trường `healthy: ...`.
    3. Sốt cao hoặc có triệu chứng (ví dụ `SKIN_NODULES`) + `isolationBarnId` → mở ngay hồ sơ Sổ bệnh (`health_cases`) và chuyển con bò sang chuồng cách ly nhưng giữ nguyên lô cũ.
    4. Bỏ trống mọi thông số → 400; nhân viên gọi → 403; khác trại → 404.
- **Khác biệt so với kế hoạch:**
  - Không cần sửa `HealthService.java` vì `HealthService.acceptedReading(...)` và `CattleIsolation.isolate(...)` đã hỗ trợ đủ tham số heading và chuyển cách ly giữ nguyên lô.

---

## Task 2: OpenAPI, sinh type & client web

- **File đã tạo / sửa:**
  - Sửa: `docs/api/openapi-task-acceptance-v1.yaml` (khai báo `POST /cattle/{cattleId}/owner-readings`, `OwnerReadingRequest`, `OwnerReadingResult` — tuyệt đối không có trường ảnh)
  - Sinh lại: `apps/web-admin/src/api/generated/*` (`npm run gen:api`)
  - Sửa: `apps/web-admin/src/api/tenant/cattleTwin.ts` (thêm `recordOwnerReading`)
  - Sửa: `apps/web-admin/src/hooks/queries/tenant/useCattleTwin.ts` (thêm `useRecordOwnerReading`, `networkMode: 'always'`, invalidate twin + barns + health cases)
- **Lệnh test & kết quả:**
  - `cd apps/web-admin && npm run gen:api && npm run typecheck` → **PASS** (exit 0).

---

## Task 3: Giao diện `OwnerReadingDialog`, mục `Thao tác` & ô Quét da trên `CowTwinPage`

- **Kết quả impact:**
  - `ConditionPicker`: mới tạo ở đợt 1a (`grep` xác nhận chỉ 2 chỗ gọi: `SelfIntakeTable.tsx` và `OwnerReadingDialog.tsx`).
- **File đã tạo / sửa:**
  - Tạo: `apps/web-admin/src/modules/tenant/cattle/twin/OwnerReadingDialog.tsx`
    - Dùng `ConditionPicker` dùng chung (nhiệt ≥ 39,5 °C tự khoá `Khoẻ`, dưới 39,5 °C mở lại).
    - Khi tick triệu chứng dễ lây → hiện ô chọn chuồng cách ly đang hoạt động và còn chỗ (`b.layout?.purpose === 'ISOLATION'`).
    - **Không có bất kỳ `input[type="file"]` hay ô tải ảnh nào** (chân hộp thoại ghi `"Có hiệu lực ngay · không ảnh"`).
    - Lỗi inline dưới từng ô (`aria-invalid`) + chân form `"Còn N chỗ cần sửa"` + map lỗi 400 từ server (`healthy:`, `isolationBarnId:`) về đúng ô.
  - Sửa: `apps/web-admin/src/components/domain/ConditionPicker.tsx`
    - Sửa lỗi phát hiện khi E2E trong `<dialog showModal()>`: portal panel vào `buttonRef.current?.closest('dialog') ?? document.body` với `boxesFixed(dialog)` (đồng bộ mẫu `Select.tsx`) để panel nổi trong Top Layer và chặn `Escape` ở capture phase (`e.preventDefault()`) để không đóng nhầm hộp thoại cha.
  - Sửa: `apps/web-admin/src/modules/tenant/cattle/pages/CowTwinPage.tsx`
    - Nút chính là `"Giao việc"` mở `/app/tasks?cow={id}`; `"Ghi thông số"` đặt trong menu `Thao tác` (chỉ hiện với `FARM_OWNER` theo `useFarmSession().role`, không làm nút chính).
  - Sửa: `apps/web-admin/src/modules/tenant/cattle/twin/OverviewPanels.tsx`
    - `SkinScanPanel`: khi chưa quét hiện `"Chưa quét"` + nút `"Giao quét da"` mở `/app/tasks?cow={twin.id}` (quét da chỉ nhân viên làm).

---

## Task 4 & Task 5: Kiểm thử E2E trên dev (`1728×996`), i18n, hồi quy toàn bộ Giai đoạn 1 & GitNexus

- **Ảnh chụp E2E (`1728×996`, lưu trong `docs/superpowers/plans/nhap-bo-1c-shots/`):**
  1. [01-cow-twin-actions-and-skin.png](nhap-bo-1c-shots/01-cow-twin-actions-and-skin.png) — Trang con bò `VN-1B-001`: nút chính `Giao việc`, menu `Thao tác` có `Ghi thông số`, ô `Quét da bằng AI` hiện `Chưa quét` + nút `Giao quét da`.
  2. [02-owner-reading-dialog-fever-contagious.png](nhap-bo-1c-shots/02-owner-reading-dialog-fever-contagious.png) — Hộp thoại `Ghi thông số · VN-1B-001` (0 ô ảnh, nhiệt `39,8` khoá `Khoẻ`, tick `Nốt, cục trên da` bật hộp chọn chuồng cách ly).
  3. [03-cow-twin-after-owner-reading.png](nhap-bo-1c-shots/03-cow-twin-after-owner-reading.png) — Sau khi lưu: có hiệu lực ngay, cập nhật `39,8 °C`, `430 kg`, chuyển sang `Chuồng Cách Ly 1C`, mở ca khẩn Sổ bệnh với dòng `"Chủ trại ghi · không ảnh · 14:12: Nốt, cục trên da"`, trạng thái `Đang cách ly` và `Quét da bằng AI` vẫn hiện `Chưa quét` + `Giao quét da`.
  - Dữ liệu trại E2E tạm (`Trang trại E2E Nhập Bò`) đã được xoá sạch sau khi chụp xong (`farms` = 3 trại ban đầu, `temp_users = 0`).
- **Kiểm tra web sau chỉnh sửa cuối:**
  - `cd apps/web-admin && npm run i18n && npm run i18n:check`: **PASS sync + PASS missing** (4.186 chuỗi `vi`/`en`, **0 thiếu**).
  - `cd apps/web-admin && npm run typecheck && npm run lint`: **PASS** (0 lỗi).
  - Toàn bộ `node --test`: **71/71 PASS**.
- **Kiểm tra hồi quy backend toàn bộ Giai đoạn 1 (11 lớp test):**
  - **163/163 PASS** (0 failures, 0 errors, 0 skipped):
    - `BackendArchitectureTest`: 10/10
    - `BarnSlotIntegrationTest`: 6/6
    - `LotBarnIntegrationTest`: 5/5
    - `CattleLifecycleIntegrationTest`: 23/23
    - `EarTagIntegrationTest`: 4/4
    - `OwnerReadingIntegrationTest`: 4/4
    - `TaskAcceptanceIntegrationTest`: 90/90
    - `IntakeNewBarnIntegrationTest`: 3/3
    - `LotDocumentIntegrationTest`: 1/1
    - `LotDocumentOwnerIntegrationTest`: 3/3
    - `SelfIntakeIntegrationTest`: 14/14
- **GitNexus `detect_changes({scope: "all"})`:**
  - `changed_files`: 70 (bao gồm thay đổi chưa commit sẵn có của workspace và toàn bộ Giai đoạn 1)
  - `changed_count`: 301 symbols · `affected_count`: 48 execution flows · `risk_level`: `critical`
  - `partial`: `null`, `truncated`: `null` (không bị cắt).
