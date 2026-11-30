# Tiêm phòng từng con + ảnh xếp lớp + thanh đếm bước

Ngày: 30/11/2026 · Trạng thái: đã làm, đã kiểm thử trên dev (chưa commit) · Bản mẫu: canvas "App hiện trường · Nộp việc",
hàng "Tiêm phòng · từng con một" · Liên quan: `2026-11-29-nop-viec-design.md`, `2026-11-29-tu-luu-nhap-vuot-buoc-design.md`

## 1. Quyết định của người dùng

- Tiêm theo **từng con**, mỗi con có ảnh lúc tiêm, **chụp nhiều ảnh được**; một kiểu duy nhất (không có chế độ "chụp
  ngẫu nhiên" cho lô lớn).
- Việc tiêm có **2 bước**: 1/2 Nhãn lọ thuốc (bắt buộc, 1–5 ảnh, số lô nhập được nhiều số "LMLM-2611, LMLM-2614"),
  2/2 Tiêm từng con. **Thanh trên cùng đếm bước, không đếm bò**; con đang làm và "con n/N" nằm trong thẻ.
- **Mọi thứ của con đang làm nằm trong MỘT thẻ** (thẻ tai lớn + "con n/N" ở đầu thẻ, ảnh xếp lớp trong thẻ). Không đặt
  dòng dữ liệu trên và dưới ảnh. "Không tiêm được" là nút vuông ở chân màn cạnh nút quét thẻ, rồi nút Lưu.
- **Mọi bước chụp ảnh dùng ảnh xếp lớp** (phương án A): ảnh mới nhất lớn ở trước, mép các ảnh khác lộ thẳng phía trên,
  "1/n" để lật, dấu ✓ đã gửi, nút camera tròn ở góc; chưa có ảnh = một thẻ nét đứt. Áp cho Ảnh bao, Ảnh nền chuồng,
  nhãn lọ, ảnh từng con. Không dùng lưới 3 ô nữa.

## 2. Server (core-service)

| Thay đổi | Chỗ |
|---|---|
| Danh mục vacc: `cam Nhãn lọ thuốc`, `doc Số lô thuốc`, `cam Ảnh tiêm từng con` (EN: Vial label, Drug batch no., Each cow's vaccination photo) | `TaskTaxonomy`, `TaskTaxonomyEnglish` |
| `TaskTargetService.photoByCow(spec)` = Tắm/Cắt móng, hoặc vacc có **≥ 2 bước ảnh**; `byCow(spec)` = BY_COW hoặc photoByCow. Việc tiêm có mục nộp riêng (của chủ trại, hoặc kiểu cũ gõ thẻ tai) vẫn theo bước | `TaskTargetService`, dùng ở `TaskReviewService.handIn`, `TaskPhotoService.cow`, `record`, `requireOpenFor` |
| Ảnh của bò gắn vào **bước ảnh cuối** (nhãn lọ là bước ảnh đầu); một lần gửi gắn được nhiều ảnh | `TaskPhotoService.cow` |
| Danh sách bò của việc tiêm lấy từ lô, **bỏ những con đang hoãn tiêm vì ca bệnh** (`vaccine_deferrals` cùng ngày/slot) | `TaskTargetRepository.scopeCattle`, gate trong `TaskTargetService.list` |
| **Xem lại / chụp lại** (30/11, sau góp ý): con đã chụp nhận **thêm ảnh** khi việc còn mở (con bỏ qua thì không); gỡ một ảnh mà con còn ảnh khác thì con **vẫn xong**, gỡ ảnh cuối thì con về "Còn" | `TaskPhotoService.cow`/`unbind`, `AcceptanceRepository.cowPhotoCount`, `TaskTargetRepository.skipped`; test `FeedCheckIntegrationTest` (tiêm + tắm) |
| Liều tiêm và hồ sơ tiêm (`vaccinations_given`) đã sẵn: chỉ con không bỏ qua mới tính là đã tiêm | không đổi |

Không đổi API, không thêm migration.

## 3. App hiện trường

| Thay đổi | Chỗ |
|---|---|
| Màn tiêm 2 bước | `features/tasks/screens/VaccRunScreen.tsx`; `RunScreen` định tuyến bằng `utils/checkRun.vaccByCow` (cùng quy tắc với server) |
| Ảnh xếp lớp dùng chung | `features/tasks/components/StackedPhotos.tsx` (Feed, Step, Vacc) |
| Đầu thẻ con bò | `features/tasks/components/CowCardHead.tsx` (Vacc, CheckRun, CowRun) |
| Gửi nhiều ảnh một con; đọc danh sách ảnh theo con | `hooks/useTargets.ts` (`useCowPhoto` nhận `photos[]`, `useCowPhotoLists`) |
| Thanh đếm bước ở CheckRun/CowRun/IntakeRun = 1/1; "Không thấy/Bỏ qua" chuyển xuống chân màn | các màn tương ứng |
| Màn việc: "Các con n/N" cho tiêm từng con | `TaskRunScreen` |
| **Một kiểu "chụp từng con" cho Tiêm, Tắm, Cắt móng** (30/11): thẻ con bò + xấp ảnh, danh sách Còn/Xong/Bỏ qua, chân màn quét / bỏ qua / Lưu, bấm con đã xong để mở lại; Lưu gửi ngầm, con kế lên ngay (lỗi thì con quay lại thẻ). Tiêm tối đa 5 ảnh/con, **Tắm và Cắt móng 1 ảnh/con** (đã đủ thì ẩn camera; muốn đổi thì bấm ảnh → Chụp lại) | `hooks/useCowPhotoRun.tsx`; `screens/PhotoRunScreen.tsx` (Tắm/Cắt móng, `RunScreen` định tuyến bằng `PHOTO_KINDS`); `VaccRunScreen` bước 2; phần ảnh gỡ khỏi `CheckRunScreen` |
| **Tối đa 3 ảnh mỗi bước / mỗi con ở mọi nơi** (`StackedPhotos.MAX_PHOTOS`): nhãn lọ, ảnh từng con (Tiêm, Tắm, Cắt móng), ảnh bao, ảnh các việc cơ sở vật chất. Bước ảnh của việc cơ sở vật chất (Dọn chuồng, Vệ sinh, Sửa chữa, Việc khác, Cho uống) nằm trong một thẻ như thẻ con bò: `CardHead` (vị trí · "ảnh n/3") + xấp ảnh | `StepRunScreen`, `CowCardHead.CardHead` |
| **Cho uống, máng nước** = `cam Ảnh máng trước khi châm`, `trough Máng còn nước hay hết`, `cam Ảnh máng sau khi châm` (bỏ ô tick "Đã làm"). App: 2 bước — 1/2 ảnh + Còn nước/Hết nước trong cùng thẻ (`runPages` gộp lựa chọn vào bước ảnh trước nó), 2/2 chụp lại sau khi châm; việc đã giao trước đó giữ spec cũ | `TaskTaxonomy`, `TaskTaxonomyEnglish`; test `FeedCheckIntegrationTest#aWaterCheck…` |
| **Dọn chuồng** = ảnh nền chuồng trước / sau khi dọn; **Vệ sinh, khử trùng** = ảnh trước / sau khi phun (chỉ chụp ảnh, 2 bước). **Sửa chữa bỏ khỏi danh mục** (còn 19 loại): là **Việc khác** với các bước chủ trại đặt ("Các bước" trên form Giao việc mới). Migration V236 chuyển việc/lịch/mẫu Sửa chữa cũ sang Việc khác, mục lịch chưa có bước riêng nhận 2 bước cũ của Sửa chữa | `TaskTaxonomy`, `TaskTaxonomyEnglish`, `SelfReportService`, `V236__repair_into_other.sql`; web `careCalendar`, `NewTaskSheet` (mặc định Việc khác), `taskLabels`; app `act/actions`, `PickWorkScreen`, `taskSteps` |
| Việc **chưa nộp** còn mang bước mặc định cũ (Cho uống chỉ tick, Dọn chuồng 1 ảnh, Vệ sinh 1 ảnh) nhận bước mới; Cho uống bỏ giá trị tick đã gửi, Dọn chuồng/Vệ sinh giữ ảnh đã chụp làm ảnh "trước". Màn việc đếm "Các bước" theo màn làm (`pageCount`) | `V237__open_site_work_new_steps.sql`; app `taskSteps.pageCount`, `TaskRunScreen` |
| Vuốt qua lại 2 bước (khung `SwipeSteps` như Cho ăn/Bước); chuyển bước không chờ mạng, số lô gửi nền, Nộp gửi lại nếu lỗi | `VaccRunScreen` |
| **Xem lại / chụp lại:** bấm con đã xong (hoặc quét thẻ) → con mở lại trong thẻ, xấp gồm ảnh đã gửi + ảnh mới; bấm ảnh → Xoá / Chụp lại; ảnh mới → Lưu, không thêm → Xong. Ảnh đã gửi của nhãn lọ, ảnh bao, ảnh bước cũng mở to được để Xoá / Chụp lại | `VaccRunScreen`, `StackedPhotos` (`merge`, mở cả ảnh server), `PhotoSheet` (`path`), `FeedRunScreen`, `StepRunScreen` |

## 4. Giới hạn đã biết

- Con bỏ qua vì **không thấy / lý do khác** không tự vào danh sách tiêm bù: `vaccine_deferrals.case_id` bắt buộc (chỉ
  bò có ca bệnh). Cần migration riêng nếu muốn.
- Ảnh của con đang làm giữ trong bộ nhớ đến khi bấm **Lưu**; thoát app trước đó thì mất ảnh chưa lưu.
- Danh sách bò hiện xấp ảnh dạng biểu tượng + số (bấm vào để xem ảnh thật), chưa hiện ảnh thu nhỏ ngay trên dòng.

## 5. Kiểm thử

- Server: `FeedCheckIntegrationTest#aVaccinationTakesTheVialsLabelOnceThenEachCowWithItsOwnPhotos` (đỏ → xanh);
  `TaskTaxonomyTest`; `TaskAcceptanceIntegrationTest` 90/90 (4 test tiêm tự đặt mục nộp vẫn đi đường cũ);
  `FeedCheckIntegrationTest` 9/9; `CattleTwinIntegrationTest` 14/14 (mũi tiêm đã duyệt).
- App: `vaccByCow.test.ts`; typecheck, lint, 231/231 test, `expo export --platform ios`.
- UAT dev (Playwright 390×844 + 360×740 + 430×932): việc "Tiêm LMLM" của Bảo, 5 con — 2 ảnh nhãn lọ, số lô, BL-001 hai ảnh,
  BL-003 không tiêm (Đang ốm), Nộp → SUBMITTED; owner thấy ảnh theo từng con (BL-001: 2).
