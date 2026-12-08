# Nhập bò · đợt 1b: dán bảng tính, CSV + file mẫu, giấy mua/bán, hỏi giao Cập nhật thông số

> **Dành cho agent triển khai:** Làm tuần tự Task 1 → Task 7. Tuân thủ `CLAUDE.md` (GitNexus impact trước khi sửa, OWASP/BOLA, `java.time`, `ApiResponse<T>`), TDD đỏ→xanh, UI không emoji / chỉ dùng "lô" / placeholder "Nhập…" hoặc "Chọn…" / nút biểu tượng bọc `Tooltip`. Không commit hay chạm vào `apps/mobile-field` hoặc phần `emptyLot` của `BarnCard`/`BarnsPage`.

**Mục tiêu:** Hoàn thiện mục 5.5 (dán từ bảng tính, nhập CSV + file mẫu, hộp xác nhận hỏi giao Cập nhật thông số sau khi lưu) và mục 5.6 (biểu tượng file giấy mua/bán trên Tự nhập, Giao nhập bò, Bán bò và nút `+ Thêm file` trong Tủ hồ sơ lô; hỗ trợ ảnh JPEG/PNG và PDF).

**Tài liệu gốc:** [2026-12-06-nhap-bo-tu-nhap-design.md](../specs/2026-12-06-nhap-bo-tu-nhap-design.md) · mục 5.5, 5.6, 6, 7.

---

### Task 1 (Backend): Migration `V254__lot_documents_owner_and_pdf.sql` + mở rộng Attachment & `LotDocumentService` cho chủ trại + PDF

**Files:**
- Create: `services/core-service/src/main/resources/db/migration/V254__lot_documents_owner_and_pdf.sql`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/api/AttachmentContext.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/internal/AttachmentAuthorizer.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/internal/AttachmentBindingService.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/internal/AttachmentReadService.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/attachment/internal/AttachmentUploadJournal.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentDtos.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentRepository.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentHandler.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentService.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/LotDocumentController.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderDtos.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderService.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/SelfIntakeService.java`
- Create: `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/intake/LotDocumentOwnerIntegrationTest.java`

**Thiết kế chi tiết:**
- Thêm purpose `LOT_DOCUMENT_CREATE` (`isCreate() == true`, cho phép `image/png`, `image/jpeg`, `application/pdf`). Mở rộng `LOT_DOCUMENT` chấp nhận `application/pdf` (các purpose ảnh hiện trường khác giữ nguyên chỉ JPEG/PNG).
- `V254__lot_documents_owner_and_pdf.sql`:
  - Cập nhật `attachments_purpose_check`, `ck_attachment_typed_parent`, `attachment_drafts_purpose_check`.
  - Trên `lot_documents`: `work_task_id` nullable, thêm `intake_order_id UUID REFERENCES intake_orders(id)`, `UNIQUE (id, farm_id)`, check `(work_task_id IS NOT NULL OR intake_order_id IS NOT NULL OR production_batch_id IS NOT NULL)`.
  - Trên `lot_document_page_sets` và `lot_document_pages`: `work_task_id` nullable, mở rộng `purpose IN ('LOT_DOCUMENT', 'LOT_DOCUMENT_CREATE')`, đổi FK liên kết theo `(document_id, farm_id)` và `(set_id, farm_id, document_id)` và `(attachment_id, farm_id, purpose)`.
- `AttachmentBindingService.bindDraft` hỗ trợ `Purpose.LOT_DOCUMENT` với draft `LOT_DOCUMENT_CREATE` (tái dùng `AttachmentAuthorizer` + `LotDocumentHandler`).
- `LotDocumentHandler` uỷ quyền tải xuống (`authorizeBound`) cho cả attachment thuộc `LOT_DOCUMENT` và `LOT_DOCUMENT_CREATE`: kiểm tra tồn tại trong `lot_document_pages` thuộc đúng `farmId`; chủ trại (`FARM_OWNER`) hoặc nhân viên đang làm phiếu nhập đó được đọc; trại khác 404.
- `LotDocumentDtos`:
  - `Page(UUID attachmentId, int position, String downloadPath, String fileName, String mediaType)`
  - `Document(..., UUID intakeOrderId, ...)` (giữ nguyên tên trường cũ để không vỡ contract!)
  - `LotCreateRequest(@NotNull UUID draftId, @NotBlank @Size(max=120) String name, @NotNull @Pattern(regexp="INVOICE|CONTRACT|QUARANTINE|OTHER") String kind, @NotNull @Size(min=1, max=20) List<@NotNull UUID> attachmentIds)`
  - `DraftPaper(@NotBlank @Size(max=120) String name, @NotNull @Pattern(regexp="INVOICE|CONTRACT|QUARANTINE|OTHER") String kind, @NotNull @Size(min=1, max=20) List<@NotNull UUID> attachmentIds)`
- Endpoint mới: `POST /production-batches/{lot}/documents` (chủ trại thêm giấy tờ vào lô hiện có — dùng cho Tủ hồ sơ lô và Khung Bán bò).
- Mở rộng `SelfIntakeRequest` và `IntakeOrderDtos.CreateRequest`: thêm trường tùy chọn `UUID documentDraftId` và `@Valid @Size(max = 20) List<LotDocumentDtos.DraftPaper> documents`. Khi có `documents`, gắn trong cùng giao dịch vào `lot_documents` (SelfIntake gắn `intake_order_id` + `production_batch_id`; Giao nhập gắn `intake_order_id` + `work_task_id`, về lô khi duyệt).
- Test TDD (`LotDocumentOwnerIntegrationTest`):
  1. Tự nhập kèm file ảnh + PDF → lưu vào `lot_documents` với `production_batch_id = lotId`, `intake_order_id = orderId`, `work_task_id = null`, đọc được ở `GET /production-batches/{lot}/documents` và tải nội dung PDF/ảnh.
  2. Giao nhập bò kèm file → hiện ở `GET /work-tasks/{task}/intake/documents`, không mất khi duyệt.
  3. Chủ trại thêm file trực tiếp vào lô qua `POST /production-batches/{lot}/documents` (ảnh + PDF); nhân viên gọi bị 403; khác trại bị 404.
  4. Hồi quy: `LotDocumentIntegrationTest`, `SelfIntakeIntegrationTest`, `TaskAcceptanceIntegrationTest`, `BackendArchitectureTest`.

---

### Task 2 (Contract): Cập nhật OpenAPI + sinh type + API/hook web

**Files:**
- Modify: `docs/api/openapi-task-acceptance-v1.yaml`
- Modify: `docs/api/openapi-attachments-v1.yaml` (nếu khai báo enum `Purpose`)
- Regenerate: `apps/web-admin/src/api/generated/*` (`npm run gen:api`)
- Modify: `apps/web-admin/src/api/tenant/taskAcceptance.ts`
- Modify: `apps/web-admin/src/api/tenant/intake.ts`
- Modify: `apps/web-admin/src/hooks/queries/tenant/useLotDocuments.ts`
- Create: `apps/web-admin/src/api/tenant/lotPaperUpload.ts` (luồng tải file draft `LOT_DOCUMENT_CREATE`: `createDraft` → `createIntent` → `PUT content` → poll `READY`)

---

### Task 3 (Pure logic · TDD): Dán từ bảng tính, nhập CSV và sinh file mẫu

**Files:**
- Create: `apps/web-admin/src/modules/tenant/barns/selfIntake/spreadsheet.ts`
- Create: `apps/web-admin/src/modules/tenant/barns/selfIntake/__tests__/spreadsheet.test.ts`

**Hàm thuần:**
- `parseClipboardGrid(text: string): string[][]` — tách dòng `\r\n|\n`, ô `\t`, bỏ dòng trống cuối.
- `parseCsv(text: string): string[][]` — bỏ UTF-8 BOM, tự nhận dấu `,` hoặc `;`, hỗ trợ dấu ngoặc kép RFC-4180, giữ nguyên số thập phân dấu phẩy.
- `applyGridToRows(rows, startIndex, startCol, grid, freeTagSet, nextKey)` — đổ ô vào bảng từ vị trí đang đứng (tự nhận dòng tiêu đề nếu có); cột Tình trạng chỉ nhận `Khoẻ`/`Khoe` hoặc trống; tự gọi `settleRow` nếu nhiệt ≥ 39,5 °C; tự phân loại `STOCK` (nếu thuộc `freeTagSet`) vs `ON_COW`; giới hạn 50 dòng và trả `{ rows, truncated, ignoredConditionCount }`.
- `buildCsvTemplate(): string` — UTF-8 BOM + dòng tiêu đề `Mã thẻ tai,Cân (kg),Nhiệt (°C),Tình trạng\r\n` (tuyệt đối không có số mẫu bịa!).
- Test TDD (`node --test`): dán TSV từ Excel/Zalo, CSV phẩy & chấm phẩy + BOM + số phẩy `"38,6"`, tự nhận header, tình trạng ngoài "Khoẻ" bỏ qua không crash, nhiệt 39,5 khoá Khoẻ, vượt 50 dòng cắt gọn kèm cờ `truncated`, file mẫu không chứa số mẫu bịa.

---

### Task 4 (UI · File giấy): Component `PaperAttachButton` (biểu tượng file + popover) + gắn vào Tự nhập, Giao nhập, Bán bò, Tủ hồ sơ lô

**Files:**
- Create: `apps/web-admin/src/components/domain/PaperAttachButton.tsx`
- Modify: `apps/web-admin/src/components/domain/PaperList.tsx` (hỗ trợ xem/tải trang PDF an toàn, không lỗi `<img>`)
- Modify: `apps/web-admin/src/modules/tenant/lots/components/LotPapers.tsx` (nút `+ Thêm file` cho chủ trại dùng `POST /production-batches/{lot}/documents`)
- Modify: `apps/web-admin/src/modules/tenant/barns/components/SelfIntakeDrawer.tsx` (biểu tượng `Paperclip` trên dải xanh, `Tooltip` "Giấy mua bò", đếm số file, gửi `documentDraftId` + `documents` khi Lưu)
- Modify: `apps/web-admin/src/modules/tenant/tasks/components/NewTaskSheet.tsx` (biểu tượng `Paperclip` trên dải xanh khi là Nhập bò, `Tooltip` "Giấy mua bò", gửi `documentDraftId` + `documents` khi Giao)
- Modify: `apps/web-admin/src/modules/tenant/tasks/components/SaleTicketSheet.tsx` (biểu tượng `Paperclip` trên dải xanh, `Tooltip` "Giấy bán bò", đính kèm vào lô qua `POST /production-batches/{lot}/documents` ngay sau khi tạo phiếu bán)

---

### Task 5 (UI · Dán, CSV, File mẫu & Hỏi giao Cập nhật thông số sau khi lưu)

**Files:**
- Modify: `apps/web-admin/src/modules/tenant/barns/selfIntake/SelfIntakeTable.tsx` (thanh nút `File mẫu`, `Hướng dẫn`, `Nhập CSV`, bắt `onPaste` trên bảng)
- Modify: `apps/web-admin/src/modules/tenant/barns/components/SelfIntakeDrawer.tsx` (kết nối nhập CSV/dán, hộp xác nhận sau khi lưu: `"Đã nhập {n} con vào lô {lotName}"`, `"Chưa đo: nhiệt {noTemp} · quét da {n}"`, nút `"Giao cập nhật thông số cho cả lô →"` và `"Để sau"`)
- Modify: `apps/web-admin/src/modules/tenant/tasks/pages/TodayTasksPage.tsx` (hỗ trợ query `?lot=<lotId>` mở sẵn `NewTaskSheet` loại `readings` cho toàn bộ bò đang nuôi của lô đó)

---

### Task 6 & 7: Kiểm thử E2E trên dev (`1728×996`, chụp ảnh), i18n vi/en, hồi quy & báo cáo

- Chụp ảnh các kịch bản đợt 1b vào `docs/superpowers/plans/nhap-bo-1b-shots/`:
  1. Dán từ bảng tính / nhập CSV điền bảng (kèm nhiệt 39,5 khoá Khoẻ & file mẫu/hướng dẫn).
  2. Gắn file giấy mua bò (ảnh + PDF) qua biểu tượng `Paperclip` trên dải xanh Tự nhập.
  3. Hộp xác nhận sau khi lưu `"Đã nhập … con vào lô …"` + bấm `"Giao cập nhật thông số cho cả lô →"` mở đúng khung giao việc cả lô.
  4. Tủ hồ sơ lô hiện file giấy vừa gắn + nút `+ Thêm file` cho chủ trại.
- Ghi báo cáo đầy đủ vào `docs/superpowers/plans/2026-12-08-nhap-bo-dot-1b-report.md`.
