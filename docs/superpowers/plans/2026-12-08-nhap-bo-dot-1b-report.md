# Báo cáo triển khai — Nhập bò · Đợt 1b

Ngày: 2026-12-08  
Kế hoạch: `docs/superpowers/plans/2026-12-08-nhap-bo-dot-1b.md`  
Đặc tả: `docs/superpowers/specs/2026-12-06-nhap-bo-tu-nhap-design.md` (mục 5.5, 5.6, 6, 7)

---

## Task 1: Migration `V254__lot_documents_owner_and_pdf.sql` + mở rộng Attachment & `LotDocumentService` cho chủ trại + PDF

- **Số migration đã chọn:** `V254__lot_documents_owner_and_pdf.sql` (kế tiếp `V253__intake_self_entered.sql` của đợt 1a; không sửa migration cũ).
- **Kết quả impact (GitNexus MCP `impact --direction upstream`):**
  - `AttachmentContext`: `risk: MEDIUM`, đã kiểm tra toàn bộ caller `Purpose` (`AttachmentAuthorizer`, `AttachmentBindingService`, `AttachmentReadService`, `AttachmentUploadJournal`, `AttachmentBindings`).
  - `LotDocumentService`, `LotDocumentRepository`, `LotDocumentHandler`, `LotDocumentController`: `risk: LOW` / `UNKNOWN` (đã xác nhận caller bằng `grep`: chỉ phục vụ luồng giấy tờ lô và duyệt nhập).
  - `IntakeOrderService`, `SelfIntakeService`: chỉ bổ sung trường tùy chọn `documentDraftId` + `documents`, giữ tương thích ngược hoàn toàn khi bỏ trống.
- **File đã tạo / sửa:**
  - Tạo: `services/core-service/src/main/resources/db/migration/V254__lot_documents_owner_and_pdf.sql`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/api/AttachmentContext.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/api/AttachmentBindings.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/internal/AttachmentAuthorizer.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/internal/AttachmentBindingService.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/internal/AttachmentReadService.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/internal/AttachmentUploadJournal.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentDtos.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentRepository.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentHandler.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentService.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentController.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderDtos.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderService.java`
  - Sửa: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/SelfIntakeService.java`
  - Tạo: `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/intake/LotDocumentOwnerIntegrationTest.java`
- **Lệnh test & kết quả:**
  - `mvn -o -q test -Dtest=LotDocumentOwnerIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false` (trong container `maven:3-eclipse-temurin-25`, Postgres test `:55432`, `APP_AI_ENABLED=false`) → **3/3 PASS**:
    1. Tự nhập kèm ảnh + PDF → lưu vào `lot_documents` (`production_batch_id = lotId`, `intake_order_id = orderId`, `work_task_id = null`), tải được ảnh/PDF, trại khác bị 403.
    2. Giao nhập bò kèm PDF → hiện ở màn duyệt phiếu nhập và giữ nguyên khi duyệt.
    3. Chủ trại tải thêm giấy tờ trực tiếp vào lô qua `POST /production-batches/{lot}/documents`; nhân viên bị 403; khác trại bị 404.
- **Khác biệt so với kế hoạch:**
  - Bổ sung `AttachmentBindings.java` (mở rộng interface nội bộ của module attachment) để nối draft `LOT_DOCUMENT_CREATE` sạch qua ranh giới module, giữ xanh `BackendArchitectureTest`.

---

## Task 2: OpenAPI, sinh type & client tải file giấy

- **File đã tạo / sửa:**
  - Sửa: `docs/api/openapi-attachments-v1.yaml`
  - Sửa: `docs/api/openapi-task-acceptance-v1.yaml`
  - Sinh lại: `apps/web-admin/src/api/generated/*` (`npm run gen:api`)
  - Tạo: `apps/web-admin/src/api/tenant/lotPaperUpload.ts`
  - Sửa: `apps/web-admin/src/api/tenant/taskAcceptance.ts`
  - Sửa: `apps/web-admin/src/api/tenant/intake.ts`
  - Sửa: `apps/web-admin/src/hooks/queries/tenant/useLotDocuments.ts`
- **Lệnh test & kết quả:**
  - `cd apps/web-admin && npm run gen:api && npm run typecheck` → **PASS** (exit 0).

---

## Task 3: Logic thuần dán từ bảng tính, nhập CSV & file mẫu (TDD)

- **File đã tạo:**
  - `apps/web-admin/src/modules/tenant/barns/selfIntake/spreadsheet.ts`
  - `apps/web-admin/src/modules/tenant/barns/selfIntake/__tests__/spreadsheet.test.ts`
- **Lệnh test & kết quả:**
  - `cd apps/web-admin && node --test src/modules/tenant/barns/selfIntake/__tests__/spreadsheet.test.ts` → **6/6 PASS**:
    - Tách lưới dán TSV từ Excel / Google Sheets / bảng trên Zalo;
    - Đọc CSV có UTF-8 BOM, dấu `,` hoặc `;`, giữ số thập phân dấu phẩy trong ngoặc kép (`"38,6"`);
    - Tự nhận dòng tiêu đề, phân loại `STOCK` vs `ON_COW`, khoá `Khoẻ` khi nhiệt ≥ 39,5 °C, bỏ qua giá trị tình trạng ngoài `Khoẻ`;
    - Hỗ trợ dán bắt đầu từ cột cân (`startCol = 1`);
    - Giới hạn 50 dòng kèm cờ `truncated`;
    - File mẫu `buildCsvTemplate()` bắt đầu bằng UTF-8 BOM, đúng 4 cột tiêu đề, **không có số mẫu bịa**.

---

## Task 4 & Task 5: Giao diện file giấy, nhập CSV/dán & hộp xác nhận giao Cập nhật thông số

- **File đã tạo / sửa:**
  - Tạo: `apps/web-admin/src/components/domain/PaperAttachButton.tsx` (biểu tượng `Paperclip` bọc `Tooltip`, popover tải nhiều file JPG/PNG/PDF, hiện số file đang gắn)
  - Sửa: `apps/web-admin/src/components/domain/PaperList.tsx` (hiển thị & mở/tải trang PDF an toàn, không lỗi `<img>`)
  - Sửa: `apps/web-admin/src/modules/tenant/lots/components/LotPapers.tsx` (nút `+ Thêm file` cho chủ trại gọi `POST /production-batches/{lot}/documents`)
  - Sửa: `apps/web-admin/src/modules/tenant/barns/selfIntake/SelfIntakeTable.tsx` (nút `Hướng dẫn CSV`, `File mẫu`, `Nhập CSV` + bắt `onPaste` trực tiếp trên bảng)
  - Sửa: `apps/web-admin/src/modules/tenant/barns/components/SelfIntakeDrawer.tsx` (biểu tượng `Giấy mua bò` trên dải xanh, gửi `documentDraftId` + `documents`, màn xác nhận sau khi lưu: `"Đã nhập {n} con vào lô {lotName}"`, `"Chưa đo: nhiệt {noTemp} · quét da {n}"`, nút `"Giao cập nhật thông số cho cả lô →"` điều hướng `/app/tasks?lot={lotId}` và `"Để sau"`)
  - Sửa: `apps/web-admin/src/modules/tenant/tasks/components/NewTaskSheet.tsx` (biểu tượng `Giấy mua bò` khi giao Nhập bò)
  - Sửa: `apps/web-admin/src/modules/tenant/tasks/components/SaleTicketSheet.tsx` (biểu tượng `Giấy bán bò`, gắn vào lô ngay sau khi lập phiếu bán)
  - Sửa: `apps/web-admin/src/modules/tenant/tasks/pages/TodayTasksPage.tsx` (đọc `?lot={lotId}` mở sẵn khung `Cập nhật thông số` cho toàn bộ bò đang nuôi của lô)
- **Quy ước giao diện đã rà soát:** Dùng "lô" (không dùng "lứa"), không emoji, nút biểu tượng bọc `Tooltip`, placeholder "Nhập…" / "Chọn…", toàn bộ chuỗi qua Lingui `vi`/`en` (0 chuỗi thiếu).

---

## Task 6 & Task 7: Kiểm thử E2E trên dev (`1728×996`), i18n, hồi quy & GitNexus

- **Ảnh chụp E2E (`1728×996`, lưu trong `docs/superpowers/plans/nhap-bo-1b-shots/`):**
  1. [01-csv-import-and-guide.png](nhap-bo-1b-shots/01-csv-import-and-guide.png) — Nhập CSV điền 3 con (`VN-1B-001` thẻ kho, `OWN-1B-02` sốt 39,5 khoá Khoẻ, `OWN-1B-03` thiếu nhiệt) + mở hộp `Hướng dẫn CSV` + kiểm tra `File mẫu` không có số mẫu bịa.
  2. [02-paper-attach-popover.png](nhap-bo-1b-shots/02-paper-attach-popover.png) — Popover biểu tượng `Giấy mua bò` trên dải xanh khung Tự nhập (0/20 file, `+ Thêm file`).
  3. [03-post-save-handout-prompt.png](nhap-bo-1b-shots/03-post-save-handout-prompt.png) — Hộp xác nhận sau khi lưu `"Đã nhập 3 con vào lô Brahman 1B · 08/12"`, `"Chưa đo: nhiệt 1 · quét da 3"`, nút `"Giao cập nhật thông số cho cả lô →"` và `"Để sau"`.
  4. [04-lot-handout-opened.png](nhap-bo-1b-shots/04-lot-handout-opened.png) — Bấm CTA chuyển sang `/app/tasks?lot=...` và tự mở khung `Cập nhật thông số` chọn sẵn cả 3 con bò của lô.
  5. [05-lot-papers-cabinet.png](nhap-bo-1b-shots/05-lot-papers-cabinet.png) — Tủ hồ sơ lô hiển thị nút `+ Thêm file` cho chủ trại.
  - Dữ liệu trại E2E tạm (`Trang trại E2E Nhập Bò`) đã được xoá sạch sau khi chụp xong (`farms` trở về đúng 3 trại ban đầu, `temp_users = 0`).
- **Kiểm tra web:**
  - `cd apps/web-admin && npm run i18n && npm run i18n:check`: **PASS sync + PASS missing** (4.186 chuỗi `vi`/`en`, **0 thiếu**).
  - `cd apps/web-admin && npm run typecheck && npm run lint`: **PASS** (0 lỗi).
  - Toàn bộ `node --test`: **71/71 PASS** (gồm 8 test `rows.test.ts` + 6 test `spreadsheet.test.ts`).
- **Kiểm tra hồi quy backend (11 lớp test Giai đoạn 1):**
  - **163/163 PASS** (0 failures, 0 errors, 0 skipped):
    - `BackendArchitectureTest`: 10/10
    - `SelfIntakeIntegrationTest`: 14/14
    - `IntakeNewBarnIntegrationTest`: 3/3
    - `LotDocumentOwnerIntegrationTest`: 3/3
    - `LotDocumentIntegrationTest`: 1/1
    - `OwnerReadingIntegrationTest`: 4/4
    - `TaskAcceptanceIntegrationTest`: 90/90
    - `CattleLifecycleIntegrationTest`: 23/23
    - `EarTagIntegrationTest`: 4/4
    - `BarnSlotIntegrationTest`: 6/6
    - `LotBarnIntegrationTest`: 5/5
- **GitNexus `detect_changes({scope: "all"})`:**
  - `changed_files`: 70 (bao gồm cả thay đổi chưa commit của các đợt trước trong workspace)
  - `changed_count`: 301 symbols · `affected_count`: 48 execution flows · `risk_level`: `critical`
  - `partial`: `null`, `truncated`: `null` (kiểm tra đầy đủ, không bị cắt).
