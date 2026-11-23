# Tình trạng · Nhập bò · Tủ hồ sơ lô — Kế hoạch triển khai

> Làm theo từng phase. Hết mỗi phase: test tự động xanh → build dev → bấm thử trên app/web → chủ dự án duyệt → mới sang phase sau.
> Kỹ năng áp dụng: `writing-plans`, `test-driven-development`, `verification-before-completion` (superpowers), `owasp-api-security`, `spring-boot-best-practices`.

**Mục tiêu:** một bộ chọn Tình trạng duy nhất (Khoẻ loại trừ dấu hiệu, server giữ luật); việc Nhập bò ghi từng con bằng đúng form "Cập nhật thông số"; chứng từ mua được scan thành tài liệu và lưu vào tủ hồ sơ của lô.

**Kiến trúc:** luật nằm ở DB (CHECK) và service (400 khi vi phạm); app/web chỉ hiển thị và chặn sớm cho dễ dùng, không tự suy ra trạng thái. Ảnh tài liệu dùng hệ thống tệp sẵn có (R2 + quét virus + liên kết bất biến), không tạo kho riêng.

## Ràng buộc chung

- Không sửa migration đã chạy; mỗi phase có migration mới, sao lưu `pg_dump` vào `reports/db-backups/` trước khi chạy trên dev.
- Không commit khi chưa được cho phép. Không đụng Metro 8081, cổng 5173, 127.0.0.1:8080.
- Mobile: chỉ import qua public API của feature; chạy `typecheck`, `lint`, `test`, `expo export --platform ios`.
- Không có trạng thái trôi nổi: mỗi cột trạng thái có CHECK; mỗi bản ghi phụ có khoá ngoại hoặc được dọn cùng cha; thêm dòng vào `reports/db-backups/audit_dev.sql`.
- Không suy đoán dữ liệu: thiếu thì để trống (null), không điền mặc định.

## Luật Tình trạng (đã chốt 2026-11-13)

| Trạng thái | healthy | signs / other_signs | Ý nghĩa |
|---|---|---|---|
| Chưa đánh giá | NULL | rỗng | nhân viên chỉ đo/cân, không khẳng định gì |
| Khoẻ | TRUE | rỗng | nhân viên khẳng định khoẻ |
| Có dấu hiệu | FALSE | ≥ 1 | các dấu hiệu đã tick/gõ |

- Tick **Khoẻ** → mọi dấu hiệu đã tick bị bỏ.
- Đang có dấu hiệu → **Khoẻ mờ, không bấm được**; bỏ hết dấu hiệu thì bấm lại được.
- Đang Khoẻ mà chọn một dấu hiệu → Khoẻ tự bỏ.
- Server: `healthy` gửi lên chỉ là `true` hoặc không gửi; server suy ra FALSE khi có dấu hiệu, từ chối `true` + dấu hiệu (400). Một đường duy nhất, không có nhánh khác.

---

## Phase 1 — Bộ chọn Tình trạng dùng chung + luật ở server

> **Trạng thái 2026-11-13: xong, chờ chủ dự án duyệt.** Backend 45 + 13 + 1 + 8 + 4 + 10 test xanh; mobile 156/156, typecheck,
> lint (0 lỗi), i18n check, `expo export --platform ios` đạt; dev ở V196, audit 27/27 = 0; bấm thử 9/9 bước đạt.

### Task 1.1 · DB: CHECK ba trạng thái
**Files:** tạo `services/core-service/src/main/resources/db/migration/V196__cow_condition_khoe.sql`
- `intake_order_lines`: thêm `ck_intake_line_condition` theo bảng trên (dữ liệu dev đã kiểm: 0 dòng vi phạm).
- `work_task_readings`: thêm cột `healthy BOOLEAN`, đặt FALSE cho dòng có dấu hiệu (dev: 0 dòng), thêm `ck_readings_condition`.

### Task 1.2 · Backend "Cập nhật thông số" nhận Khoẻ
**Files:** `AcceptanceDtos.ReadingsRequest` (+`Boolean healthy`), `ReadingReviewService.submit/accepted/view`, `ReadingsRepository.put/find/Row`, `AcceptanceDtos.Readings` (+`healthy`), `HealthService.acceptedReading/intakeReading`, `IntakeAcceptance` (truyền `healthy`).
- `submit`: `healthy=true` + dấu hiệu → 400 "A healthy cow shows no signs"; chỉ tick Khoẻ cũng tính là "đã ghi".
- Lưu `healthy` = TRUE (Khoẻ) / FALSE (có dấu hiệu) / NULL.
- Khi chủ trại Đạt, sổ sức khoẻ ghi đúng điều nhân viên khẳng định: có dấu hiệu → dấu hiệu; sốt → "sốt"; Khoẻ → "khoẻ"; chỉ đo nhiệt, không khẳng định → "nhiệt độ bình thường" (bỏ việc tự ghi "khoẻ").
- Nhập bò: luật đã có ở `IntakeLineService.record` giữ nguyên, nay thêm CHECK ở DB.
**Test (TDD, `TaskAcceptanceIntegrationTest`):** Khoẻ + dấu hiệu → 400; chỉ Khoẻ → nhận, `healthy=true` trong bản duyệt; có dấu hiệu → `healthy=false`; Đạt chỉ đo nhiệt → hồ sơ "nhiệt độ bình thường"; Đạt Khoẻ → "khoẻ"; DB từ chối INSERT trực tiếp Khoẻ + dấu hiệu.
**OpenAPI:** `docs/api/openapi-task-acceptance-v1.yaml` (ReadingsRequest.healthy, Readings.healthy) → sinh lại type web.

### Task 1.3 · Mobile: logic chọn thuần + component dùng chung
**Files:** tạo `apps/mobile-field/src/features/health/utils/condition.ts`, `src/features/health/components/ConditionGroup.tsx`; sửa `features/health/index.ts`, `ReadingsScreen.tsx`, `utils/readings.ts`, `api/readings.api.ts`; `features/tasks/components/IntakeParts.tsx` (SignsPanel dùng chung `condition.ts`).
- `condition.ts`: `Condition { well; signs; extra }`, `canTickWell`, `tickWell`, `toggleSign`, `addExtra`, `removeSign`, `conditionHealthy` (true | null cho body).
- `ConditionGroup`: nhóm TÌNH TRẠNG — dòng Khoẻ có ô tick (mờ khi có dấu hiệu), các dấu hiệu đã chọn (nút bỏ), "Thêm dấu hiệu" mở `SignPicker`.
**Test:** `src/__tests__/condition.test.ts` (6 ca theo bảng luật) + cập nhật `readings.test.ts` (body gửi `healthy`).

### Task 1.4 · Web chủ trại hiển thị Khoẻ
**Files:** `apps/web-admin/src/modules/tenant/approvals/components/ReadingsReview.tsx` — hiện "Khoẻ" khi `healthy=true`, "Chưa đánh giá" khi null và không dấu hiệu.

### Kiểm chứng Phase 1
- `./mvnw test -Dtest=TaskAcceptanceIntegrationTest`; mobile `typecheck/lint/test/expo export --platform ios`; web `tsc`, i18n extract/compile.
- Sao lưu DB → build lại core dev (V196) → chạy `audit_dev.sql` (thêm 2 dòng: tình trạng mâu thuẫn ở intake/readings = 0).
- Bấm thử (Playwright, web build của app trên 8082): Cập nhật thông số → tick Khoẻ → thêm dấu hiệu (Khoẻ tự bỏ) → Khoẻ mờ → bỏ dấu hiệu → Khoẻ bấm được → gửi → web duyệt thấy "Khoẻ". Chụp màn hình gửi duyệt.


### Phase 1b — "Cập nhật thông số" là một lần khám đủ (chốt 2026-11-13, xong)
- Bắt buộc mỗi lần: Nhiệt, Cân, Da (≥ 1 ảnh AI, tổng ≤ 5 ảnh AI + thường), Tình trạng (Khoẻ hoặc dấu hiệu). Ghi chú tuỳ chọn.
- V197: cột `full_check` (dòng cũ = false, vẫn duyệt được) + CHECK đủ phần cho dòng mới; trần 5 ảnh giữ ở service lúc gửi và lúc gắn ảnh thường.
- Tab Nhận diện AI: quét xong → "Cập nhật thông số" mở form của con đó với ảnh AI trong DA; không cập nhật thì không gửi gì.
- "Kiểm tra lại" cũng đủ 4 phần; "Báo bất thường" giữ riêng.
- Màn xem lại việc đã nộp (mobile): SỐ ĐO (so cân lần trước) · DA đủ ảnh x/5 · TÌNH TRẠNG (khoá) · Ghi chú · Khẩn.
- Kiểm chứng: backend 84 test xanh (gồm kiến trúc); mobile 155 test, typecheck, lint, i18n, export iOS; dev V197, audit 29/29 = 0; bấm thử 14/14.


### Phase 1c — Hồ sơ bò đọc đúng "Cập nhật thông số" (2026-11-13, xong)
- Nhật ký (`/cattle/{id}/log`, `/production-batches/{id}/log`): loại mới READINGS = 1 dòng/lần cập nhật đã Đạt (nhiệt · cân · Khoẻ/dấu hiệu · AI · ghi chú) + `taskId` mở tệp ảnh; dòng sổ sức khoẻ và dòng cân do lần Đạt đó ghi không hiện rời nữa (hết "Báo bất thường" sai).
- Ô chuồng: `lastSkinScan.workTaskId` → dòng Da mở trọn tệp ảnh của lần cập nhật (hoặc của phiếu nhập).
- Web: panel bò chia "Thông số" (Tình trạng · Nhiệt · Cân · Da) và "Theo dõi" (Tăng trọng · Bệnh · Tiêm); `PhotoPile` chuyển về `components/domain` (+ bản gọn, + ảnh nhập bò), `WorkPhotoSet` dùng chung cho panel và nhật ký.
- Dữ liệu dev: bộ test SC-27006 xoá sạch đúng quy trình (ảnh AI qua CLEANUP_PENDING, ảnh thường qua DELETE_PENDING → đã xoá trên R2); audit 29/29 = 0.


### Phase 1d — Có tín hiệu bệnh thì khoá Khoẻ; dữ liệu đi qua nhập bò (2026-11-13, xong)
- Tín hiệu = mọi thứ server chấm: hơi sốt ≥ 39,2 · sốt ≥ 39,5 · AI nghi LSD (mọi mức) · sụt > 10 kg · dấu hiệu. Có tín hiệu → Khoẻ khoá (app tự bỏ tick, hiện "Có tín hiệu bệnh"), tình trạng = "Không khoẻ", không bắt tick thêm dấu hiệu. Server 400 nếu gửi Khoẻ kèm tín hiệu; V198 CHECK theo cột `signals`.
- Ô chuồng: bò chưa cân lại thì lần cân lúc nhập là lần cân gần nhất (giờ ghi trên phiếu nhập).
- Dữ liệu dev làm lại đúng quy trình: 10 bò cũ (không tuổi, không số đo lúc nhập) xoá; nhập lại 10 con qua API phiếu nhập (Brahman lai, 20 tháng, 16,9 tr/con, HTX Tân Lập, thẻ SC-27xxx giữ nguyên) → Quốc Bảo cân, đo nhiệt, Khoẻ, quét da AI (ảnh bò thật, AI đọc khoẻ) → Đạt. Lịch sử lượt AI (38 dòng) giữ nguyên.
- Intake: luật khoá Khoẻ theo tín hiệu (sốt, AI) áp ở Phase 2 khi form nhập bò dùng chung `ConditionGroup`.

---

## Phase 2 — Nhập bò ghi từng con bằng form "Cập nhật thông số"

> **Trạng thái 2026-11-13: xong, chờ duyệt.** Backend 48 + 13 + 8 + 4 + 2 + 10 test xanh (có test nhập bò mới); mobile 158 test,
> typecheck, lint (0 lỗi), i18n, export iOS; web tsc + i18n; dev V199, audit 29/29 = 0; bấm thử 11/11; phiếu thử đã huỷ và dọn.

### 2A · Backend: luật Tình trạng của nhập bò do server giữ (giống "Cập nhật thông số")
- **V199** `intake_order_lines.signals JSONB NOT NULL DEFAULT '[]'` + thay `ck_intake_line_condition`: Khoẻ ⇒ không dấu hiệu, không tín hiệu; Không khoẻ ⇒ có dấu hiệu hoặc tín hiệu.
- Server chấm tín hiệu cho từng con bằng chính `ReadingsTriage`: nhiệt (hơi sốt ≥ 39,2 · sốt ≥ 39,5), ảnh AI nghi LSD của con đó, dấu hiệu tick/gõ (lúc nhập chưa có lần cân trước nên không có "sụt cân").
- `POST /work-tasks/{id}/intake/lines/{pos}/triage` {temperature, signs, otherSigns} → tín hiệu, để app chấm khi đang gõ (như form Cập nhật thông số).
- `PUT …/lines/{pos}`: Khoẻ kèm tín hiệu → 400; không Khoẻ, không dấu hiệu, không tín hiệu → 400; có tín hiệu → lưu "Không khoẻ" không cần tick dấu hiệu.
- Thêm/xoá ảnh AI làm tín hiệu đổi (vd. AI nghi LSD trên con đã ghi Khoẻ) → server tính lại; tình trạng không còn hợp lệ thì **xoá tình trạng, con đó trở về "chưa ghi"** để nhân viên chọn lại — không để trạng thái mâu thuẫn.
- Line trả thêm `signals`. Duyệt Đạt: sổ sức khoẻ "Khám lúc nhập: không khoẻ" khi chỉ có tín hiệu.
- Test tích hợp + OpenAPI + sinh lại type web.

### 2B · Mobile: form từng con = form "Cập nhật thông số"
- Bỏ bàn phím số. Mỗi con là một form cuộn, các nhóm iOS: **THẺ TAI** (số thẻ, con thứ mấy, Đổi thẻ / Gắn số thẻ) · **SỐ ĐO** (Nhiệt, Cân gõ trên dòng, Sốt/Bình thường) · **DA** (x/5, ảnh mới nhất + nhận xét AI, nút camera; chạm mở tệp ảnh AI/thường như hiện có) · **TÌNH TRẠNG** (`ConditionGroup` dùng chung, khoá Khoẻ theo tín hiệu server) · **CHUỒNG** (chuồng của phiếu / cách ly).
- Tách nhóm SỐ ĐO thành component dùng chung (`MeasureGroup`, health public API); "Cập nhật thông số" dùng lại nó. Xoá `SignsPanel`, `Keypad`.
- Giữ: thanh tiến độ + danh sách con, "Lưu →" ghim đáy (lưu xong chưa có ảnh AI thì mở camera), 5 ảnh/con ≥ 1 AI, Quét thẻ, nộp xong khoá, trả lại thì sửa.
- Chân form ghi "Còn thiếu: …" như Cập nhật thông số.

### Kiểm chứng
- Backend: test nhập bò (Khoẻ + sốt / AI nghi → 400; AI nghi trên con đã Khoẻ → con về "chưa ghi"; Đạt ghi đúng sổ) + bộ liên quan + kiến trúc.
- Mobile: test logic, typecheck, lint, i18n, export iOS.
- Bấm thử: chủ trại giao phiếu 2 con → nhân viên ghi con 1 Khoẻ, con 2 nhiệt 39,6 (Khoẻ khoá, "Không khoẻ") → nộp → chủ trại Đạt → hồ sơ đúng. Dọn phiếu test sau khi xong.

## Phase 3 — Chứng từ mua → Tủ hồ sơ của lô
> **Trạng thái 2026-11-14: đã làm, chờ chủ dự án bấm thử trọn luồng.** V204 (`LOT_DOCUMENT`, `lot_documents`,
> `lot_document_pages`), V205 (đợt gắn trang: module tệp gắn mỗi đích một lần, 5 tệp một lần). Bước ảnh "Ảnh chứng từ
> mua" của mẫu việc Nhập bò đã bỏ (thay bằng tủ hồ sơ). Test: LotDocumentIntegrationTest, nhóm tệp đính kèm 69/69,
> nhận việc 51/51, kiến trúc 32/32; app 170/170, `expo export --platform ios` đạt; bấm thử app 5/5 (không lưu).
- DB: `lot_documents` (tên, loại HOA_DON/HOP_DONG/KIEM_DICH/KHAC, phiếu nhập gốc, lô — NULL đến khi Đạt, người tạo, thời gian) + `lot_document_pages` (thứ tự, ảnh qua attachment purpose `LOT_DOCUMENT`, liên kết bất biến). CHECK: tài liệu của phiếu đã Đạt phải có lô; phiếu huỷ → dọn tài liệu + ảnh qua luồng xoá tệp sẵn có.
- API: tạo tài liệu, thêm/xoá trang khi việc còn mở; liệt kê/xem/tải theo lô (chủ trại); đổi tên. Kiểm quyền theo trại (BOLA), giới hạn số trang/kích thước, idempotency.
- Mobile: bước "Chứng từ mua" → "Thêm tài liệu": tên + loại → chụp từng trang trong khung A4 (cắt theo khung, xoay, nén) → xem lại → lưu.
- Web: duyệt phiếu nhập thấy tài liệu; trang lô có khối "Hồ sơ" (danh sách, xem từng trang, tải, đổi tên).
- Kiểm chứng: test tích hợp (quyền khác trại, phiếu huỷ, Đạt gắn lô), audit dòng mồ côi = 0, bấm thử end-to-end.
