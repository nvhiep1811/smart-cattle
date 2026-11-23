# Một loại đo đếm: "Cập nhật thông số" + "Kiểm tra đàn" — Kế hoạch triển khai

> Chốt với chủ dự án 2026-11-14. Làm theo từng phase: test tự động xanh → build dev → bấm thử → chủ dự án duyệt → phase sau.
> Luật ở DB/server; app/web chỉ hiển thị. Dọn sạch dữ liệu và code của logic cũ, không để việc/mục lịch mồ côi.

## Đã chốt

- Nhóm **Đo đếm** chỉ còn 2 loại việc:
  - **Cập nhật thông số** (`readings`): 1 con, vài con hoặc cả lô. Mỗi con làm đủ bộ (nhiệt, cân, tình trạng, 4 ảnh mặt
    + 2 ảnh AI), mỗi con một phiếu chủ trại duyệt (luật hiện có: dấu hiệu bệnh vào sổ chờ duyệt, Xử lý = Đạt).
  - **Kiểm tra đàn** (`herdcheck`, mới): theo lô, mỗi ngày. Đi qua từng con: **Ổn** (một chạm), **Có dấu hiệu** (mở
    "Cập nhật thông số" của con đó), **Không thấy** (bò vắng mặt khi đếm, bắt buộc ghi chú, báo chủ trại).
- Bỏ hẳn: **Đo nhiệt** (`temp`), **Cân định kỳ** (`weigh`), **Quét da AI** (`skin`), **Kiểm đếm đàn** (`headcount`).
- Lịch mẫu: **Kiểm tra đàn 16:30 mỗi ngày**; **Cập nhật thông số cả lô** mỗi **14 ngày** (ngày 15, 29, …) và **ngày cuối**
  (ngày xuất); ngày 1 đã có đủ bộ từ phiếu nhập bò nên không giao.
- Phác đồ điều trị: "Đo nhiệt" theo dõi bò bệnh → **Cập nhật thông số 1 con** (con của ca); phiếu tự nối vào ca bệnh.
- Một màn giao việc (chỗ cũ: lịch mẫu, lịch lô, Việc mới); một màn làm trên app (màn chạy nhiều con đang có).

## Phase 1 — Server

1. **Danh mục** (`TaskTaxonomy`, `TaskTaxonomyEnglish`): thêm `herdcheck` (Đo đếm, đích Lô, duyệt `auto`, cảnh báo khi
   có con Không thấy); `readings` được giao theo con/vài con/lô; bỏ `temp`, `weigh`, `skin`, `headcount` và các luật đoán
   loại theo tên ("nhiệt", "cân", "quét da", "đếm") — mục lịch nói rõ `type`.
2. **Việc theo con** (`work_task_targets`): mỗi con một dòng kết quả:
   - `readings`: dòng con trỏ tới phiếu "Cập nhật thông số" của con đó (mỗi phiếu vẫn là một việc riêng chủ trại duyệt);
     việc lô tự xong khi mọi con có phiếu đã nộp (hoặc bỏ qua có lý do).
   - `herdcheck`: `OK` / `SIGNS` (+ phiếu) / `MISSING` (+ ghi chú); xong khi mọi con có kết quả.
   - CHECK ở DB: kết quả hợp lệ theo loại; `SIGNS` phải có phiếu; `MISSING` phải có ghi chú.
3. **Bỏ đường ghi thẳng**: `TaskTargetService` không còn ghi nhiệt vào hồ sơ (chỉ giữ cân xuất bán của `sell`);
   `TreatmentPlanService.accepted` bỏ nhánh `temp`; `SelfReportService` bỏ 4 loại cũ; `TaskReviewService`/
   `ReadingReviewService` bỏ nhánh `skin`.
4. **Migration V206 (dữ liệu)**, sao lưu trước, kiểm ở `audit_dev.sql`:
   - `care_templates`, `production_batch_care_plans`, phác đồ áp cho ca (`cattle_treatment_plans`): bỏ mục đo/cân/quét/
     đếm; thêm mục `herdcheck` 16:30 ngày 1→cuối (lịch vỗ béo) và `readings` ngày 15, 29, …, cuối; phác đồ: mục đo nhiệt →
     `readings` cùng giờ, cùng ngày.
   - Việc đã sinh từ các mục cũ mà **chưa làm** (PLANNED, chưa nộp): xoá cùng khe giờ/lịch sử của chúng (dev: 14 việc "Đo
     nhiệt độ" của lô Brahman lai · 14/11); việc đã làm/đã duyệt giữ nguyên làm lịch sử.
   - CHECK: `work_task_specs.task_type` không còn nhận 4 loại cũ cho việc mới (việc cũ đã xong giữ được đọc).
5. **Test**: giao `readings` cả lô → mỗi con một phiếu, lô xong khi đủ; `herdcheck` OK/SIGNS/MISSING; lịch mẫu sinh đúng
   ngày; phác đồ → phiếu 1 con nối ca; 4 loại cũ bị từ chối; migration không để mục lịch/việc mồ côi.

## Phase 2 — App nhân viên

- Trước khi code: canvas 2–3 hướng cho màn **Kiểm tra đàn** (danh sách ✓/!, lưới thẻ tai, từng con một) để chủ dự án chọn.
- Màn chạy nhiều con dùng chung cho `readings` (từng con mở form, tiến độ n/m) và `herdcheck`.
- Bỏ khỏi app: các lối tự báo Đo nhiệt/Cân/Quét da/Kiểm đếm (`features/act`), nhánh `skin` ở TaskRun.

## Phase 3 — Web chủ trại

- Việc mới / lịch mẫu / lịch lô: nhóm Đo đếm 2 lựa chọn; `readings` chọn 1 con, vài con hoặc cả lô.
- Kết quả: panel việc lô hiện n/m con, con có dấu hiệu → mở phiếu, con Không thấy nổi bật.
- Bỏ khỏi web: các nhãn/biểu tượng của 4 loại cũ.

## Dọn dữ liệu dev (cuối Phase 1)

Xoá việc chưa làm của mục cũ, viết lại lịch mẫu/lịch lô/phác đồ qua migration; kiểm tra: không mục lịch nào còn loại cũ,
không việc PLANNED nào loại cũ, `audit_dev.sql` = 0.

## Trạng thái (2026-11-14)

- Phase 1 xong, V206 đã chạy trên dev; lịch lô Brahman lai giao lại qua "giao 7 ngày".
- Phase 2 (app) xong theo canvas hướng A (https://claude.ai/artifact/6mGe7myHB7DjPNsWkDAWRC): màn `CheckRunScreen`
  (Kiểm tra đàn + Cập nhật thông số cả lô), thẻ con có bộ ảnh da lần trước (GET `/cattle/{id}/last-check`, bấm mở ảnh
  to bằng `ShotView`), chọn con khác bằng chạm danh sách hoặc quét thẻ, tấm Không thấy/Bỏ qua (lý do + ghi chú bắt
  buộc), "Có dấu hiệu" mở form Cập nhật thông số đang có với `forTaskId`. Bỏ lối tự báo "Đã đếm đàn", nhánh đo nhiệt
  từng con và nhánh `skin`.
- Phase 3 (web) xong: Việc mới giao được Cập nhật thông số / Kiểm tra đàn cho 1 con, vài con hoặc "Cả <chuồng>";
  lịch mẫu/lịch lô/phác đồ chỉ còn 2 loại đo đếm; duyệt Kiểm tra đàn hiện từng con (Không thấy lên đầu, kèm ghi chú).
- Để sau (chủ dự án chốt 2026-11-14): trạng thái "Vắng" trên hồ sơ bò, nút "Báo thất lạc".
