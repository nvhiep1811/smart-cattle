# Nhập bò · đợt 1c: Chủ trại ghi thông số (cân, nhiệt, tình trạng — không ảnh)

> **Dành cho agent triển khai:** Làm tuần tự Task 1 → Task 5. Tuân thủ `CLAUDE.md` (GitNexus impact trước khi sửa, OWASP/BOLA, `java.time`, `ApiResponse<T>`), TDD đỏ→xanh, UI không emoji / chỉ dùng "lô" / placeholder "Nhập…" hoặc "Chọn…" / nút biểu tượng bọc `Tooltip`. Không commit hay chạm vào `apps/mobile-field`.

**Mục tiêu:** Hoàn thiện mục 5.8 (và 5.7 áp dụng cho chủ trại ghi thông số) trong [2026-12-06-nhap-bo-tu-nhap-design.md](../specs/2026-12-06-nhap-bo-tu-nhap-design.md):
- Chủ trại ghi đồng thời cân, nhiệt, tình trạng (bộ chọn `ConditionPicker` dùng chung, khoá `Khoẻ` khi nhiệt ≥ 39,5 °C) cho bất kỳ con bò ACTIVE nào, **không có ô ảnh**.
- Có hiệu lực ngay (không chờ duyệt); lịch sử sức khoẻ ghi `"Chủ trại ghi · không ảnh · {HH:mm}"`.
- Có triệu chứng hoặc sốt → mở/cập nhật hồ sơ trong Sổ bệnh như khi chủ trại duyệt Đạt số của nhân viên; triệu chứng dễ lây → hỏi chuyển sang chuồng cách ly.
- Quét da chỉ nhân viên làm: ô `Quét da bằng AI` trên trang con bò khi chưa quét hiện `"Chưa quét"` + nút `"Giao quét da"` (mở `/app/tasks?cow={id}`).
- Hành động giao việc vẫn là ưu tiên; `"Ghi thông số"` đặt trong mục `Thao tác` (không làm nút chính).

---

### Task 1 (Backend · TDD): Endpoint `POST /cattle/{id}/owner-readings`

**Files:**
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/acceptance/OwnerReadingDtos.java`
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/acceptance/OwnerReadingService.java`
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/acceptance/OwnerReadingController.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/health/HealthService.java` (nếu cần hỗ trợ truyền `separationMode` / `isolationBarnId` khi chủ trại chuyển cách ly trong `acceptedReading`, hoặc dùng `CattleIsolation.move`)
- Create: `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/acceptance/OwnerReadingIntegrationTest.java`

**Hợp đồng API:**
- `POST /cattle/{cattleId}/owner-readings` (`X-Farm-Id`, `Idempotency-Key`, chỉ `FARM_OWNER`):
  - Request `OwnerReadingRequest`:
    - `BigDecimal weightKg` (tuỳ chọn; nếu có thì 30..1500 kg)
    - `BigDecimal temperature` (tuỳ chọn; nếu có thì 30.0..45.0 °C)
    - `Boolean healthy` (tuỳ chọn; không được `FALSE` trực tiếp; không được `TRUE` khi nhiệt ≥ 39,5 °C hoặc có dấu hiệu — trả 400 về đúng trường `healthy: ...`)
    - `List<String> signs` (tuỳ chọn, mã dấu hiệu thuộc trại)
    - `List<String> otherSigns` (tuỳ chọn, tối đa 5 mục)
    - `UUID isolationBarnId` (tuỳ chọn — chỉ cho phép khi có triệu chứng/sốt, chuồng cách ly ACTIVE và còn chỗ)
    - `String note` (tuỳ chọn, tối đa 500 ký tự)
    - Yêu cầu ít nhất 1 trong `{weightKg, temperature, healthy, signs, otherSigns}` được nhập; **không có bất kỳ trường ảnh nào**.
  - Hành vi:
    - Kiểm tra quyền `FARM_OWNER` (nhân viên gọi → 403; khác trại hoặc bò không ACTIVE → 404/409).
    - Tái dùng `ReadingsTriage` + `HealthSignBook` + `CattleWeighIns.record` + `HealthService.acceptedReading` (heading `"Chủ trại ghi · không ảnh · HH:mm"`, giờ theo `OperationsClock`).
    - Khi có `isolationBarnId`: kiểm tra chuồng cách ly hợp lệ & còn chỗ, chuyển con bò sang chuồng cách ly (`CattleIsolation`) mà vẫn giữ nguyên lô.
    - Trả `201 CREATED` `OwnerReadingResult(UUID cattleId, UUID weightRecordId, UUID healthRecordId, UUID isolationBarnId, boolean caseOpened, LocalDateTime recordedAt)`.
- Test TDD (`OwnerReadingIntegrationTest`):
  1. Chủ trại ghi cân + nhiệt bình thường + Khoẻ → ghi `growth_records` và `health_records` (heading `"Chủ trại ghi · không ảnh · ..."`), không mở Sổ bệnh.
  2. Nhiệt 39,5 °C + `healthy=true` → 400 `healthy: ...`.
  3. Nhiệt 40,0 °C hoặc triệu chứng (ví dụ `COUGH` / `FEVER`) → mở hồ sơ Sổ bệnh ngay (`health_cases`).
  4. Triệu chứng dễ lây + `isolationBarnId` → mở Sổ bệnh và chuyển sang chuồng cách ly, vẫn thuộc lô cũ.
  5. Bỏ trống mọi thông số → 400.
  6. Nhân viên gọi → 403; khác trại → 404; idempotency replay trả cùng kết quả không tạo trùng bản ghi.

---

### Task 2 (Contract): OpenAPI + sinh type + API & hook web

**Files:**
- Modify: `docs/api/openapi-task-acceptance-v1.yaml`
- Regenerate: `apps/web-admin/src/api/generated/*` (`npm run gen:api`)
- Modify: `apps/web-admin/src/api/tenant/cattleTwin.ts` (thêm `recordOwnerReading`)
- Modify: `apps/web-admin/src/hooks/queries/tenant/useCattleTwin.ts` (thêm `useRecordOwnerReading`, `networkMode: 'always'`, invalidate twin + barns + health cases)

---

### Task 3 (UI): Khung `OwnerReadingDialog` + mục Thao tác & ô Quét da trên `CowTwinPage`

**Files:**
- Create: `apps/web-admin/src/modules/tenant/cattle/twin/OwnerReadingDialog.tsx`
- Modify: `apps/web-admin/src/modules/tenant/cattle/pages/CowTwinPage.tsx` (đưa nút chính là `"Giao việc"` mở `/app/tasks?cow={id}`; gom `"Ghi thông số"` vào menu `Thao tác`, giữ gọn header)
- Modify: `apps/web-admin/src/modules/tenant/cattle/twin/OverviewPanels.tsx` (`SkinScanPanel`: khi chưa quét hiện `"Chưa quét"` + nút `"Giao quét da"` dẫn tới `/app/tasks?cow={twin.id}`)

**Yêu cầu UI (mục 5.8 + 5.7):**
- `OwnerReadingDialog` dùng lại `ConditionPicker` (Task 6 đợt 1a): nhiệt ≥ 39,5 °C khoá `Khoẻ`, dưới 39,5 °C mở lại; tick dấu hiệu dễ lây thì hiện chọn chuồng cách ly còn chỗ.
- **Không có ô tải ảnh** ở bất kỳ đâu trong hộp thoại.
- Lỗi inline dưới từng ô (`aria-invalid`) + chân form `"Còn N chỗ cần sửa"` + map lỗi 400 từ server về đúng ô.
- Chuỗi hiển thị đi qua Lingui (`t\`...\``), không emoji.

---

### Task 4 & 5: Kiểm thử E2E trên dev (`1728×996`, chụp ảnh), i18n vi/en, hồi quy toàn bộ Giai đoạn 1 & GitNexus `detect_changes`

- Chụp ảnh kịch bản đợt 1c vào `docs/superpowers/plans/nhap-bo-1c-shots/`:
  1. Trang con bò: ô `Quét da bằng AI` hiện `"Chưa quét"` + `"Giao quét da"`, nút `Thao tác` có `"Ghi thông số"`.
  2. Hộp thoại `Ghi thông số` (cân, nhiệt 39,5 khoá Khoẻ, chọn dấu hiệu dễ lây → hiện chọn chuồng cách ly, không có ô ảnh).
  3. Sau khi lưu: nhiệt độ, cân nặng và lịch sử `"Chủ trại ghi · không ảnh · ..."` cập nhật ngay trên trang con bò.
- Chạy `npm run i18n` + điền đủ `en.po` + `npm run i18n:compile && npm run i18n:check`.
- Chạy `npm run typecheck && npm run lint` và toàn bộ `node --test`.
- Chạy toàn bộ test tích hợp backend cho cả **1a + 1b + 1c** + `BackendArchitectureTest`.
- Chạy GitNexus `detect_changes({scope: "all"})` và ghi báo cáo tại `docs/superpowers/plans/2026-12-08-nhap-bo-dot-1c-report.md`.
