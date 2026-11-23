# Kế hoạch: Giao việc lặp lại · Lịch lô · Tách phương pháp

> Spec: `docs/superpowers/specs/2026-11-14-giao-viec-lap-lai-design.md` · Canvas: https://claude.ai/artifact/L73D2kNupE8Tq12WoS9JtP
> Làm từng bước; mỗi bước: test đỏ → code → test xanh → áp dev (sao lưu trước) → báo chủ dự án bấm thử. Không commit khi chưa được bảo.

## Lối vào tấm giao việc (chốt 2026-11-15)

| Mở từ | Ngày | Lặp |
|---|---|---|
| **Việc hôm nay** (nút + / Giao việc) | khoá đúng ngày đang xem | không có |
| **Lịch lô**: kéo chọn ngày, hoặc "Thêm việc cho ngày này" ở bảng ngày | Từ – Đến điền sẵn (một ngày khi bấm một ô), −/+ được, không lùi trước hôm nay | mỗi N ngày |
| **Lịch lô**: "Sửa lặp lại" / bấm dòng ↻ | khoảng của dòng đó, từ hôm nay | mỗi N ngày |
| **Phương pháp** | Ngày 1…N, tự do | mỗi N ngày |

Một tấm duy nhất (`NewTaskSheet` mở rộng), chỉ khác giá trị điền sẵn.

## Bước 0 — Dọn dữ liệu logic cũ trên dev

- Sao lưu `reports/db-backups/dev_before_clear_old_plans_2026-11-15.dump`.
- Script `reports/db-backups/clear_old_plan_logic.sql` (`-v apply=0` chạy thử, `apply=1` làm thật):
  - việc do lịch lô sinh ra (`plan_slot` có), chưa làm (`PLANNED`, `OPEN`), chưa tính điểm → xoá cùng khung giờ, thông báo, nhật ký;
  - bản lịch của lô (`production_batch_care_plans`) và phương pháp LOT cũ (`care_templates` scope LOT: kg/con, WATER/CLEAN kiểu cũ);
  - `intake_orders.care_template_id` trỏ tới phương pháp bị xoá → NULL (đơn nhập giữ, chỉ mất tên phương pháp).
- Giữ: lô, bò, việc đã làm / đang làm / đã tính điểm (lịch sử), phác đồ điều trị (CATTLE).

## Phase 1 — Server

1. **Mục lịch mới** (`CarePlanDtos.Task`): `everyDays` (≥1), `group` theo loại (Bò / Cơ sở vật chất, server suy ra từ `type`),
   cho ăn = `quantity` bao/con/bữa (bao nguyên), thuốc = ml/con, `cows` (vài con) cho việc Bò, `steps` cho việc Cơ sở vật chất,
   `perCowPhoto` cho Tắm / Cắt móng. Server làm tròn `toDay` về lần cuối. Loại mới `bath`, `hoof` thay `groom`;
   `water`, `clean`, `sanit`, `repair`, `other` thuộc Cơ sở vật chất. Kiểm: việc CSVC không có bò, việc Bò không có bước.
2. **Sửa lịch lô theo khoảng**: `PUT /production-batches/{id}/care-plan/items` (thêm / sửa / bỏ một dòng trong khoảng ngày).
   Không lùi trước hôm nay. Sửa một khoảng giữa dòng lặp = **tách dòng** (trước · đoạn sửa · sau) — không cần bảng ngoại lệ riêng.
3. **Tách phương pháp một lần**: server tự nhận sửa lệch (vượt số ngày, đổi khẩu phần/giờ/liều/số lượng, thêm việc Bò mới).
   Lô chưa tách + sửa lệch mà thiếu `newMethodName` → 409 `CARE_PLAN_FORK_NAME_REQUIRED` kèm tên gợi ý; có tên → tạo
   `care_templates` mới (`forked_from`), lô trỏ sang, dài ra nếu cần. Đã tách → ghi thẳng. Việc CSVC và Bán bò không tính.
4. **Đồng bộ việc đã giao**: lịch đổi → việc chưa làm của 7 ngày tới ở các dòng bị đổi được thay (xoá + giao lại); bỏ lịch lô
   cũng bỏ việc chưa làm của nó (sửa lỗi bỏ sót hiện tại). Không để việc mồ côi.
5. **Đồng bộ số bò**: việc chưa nộp của lô → `work_task_targets` theo bò đang ở lô (thêm con mới, bỏ con rời lô trừ con đã ghi).
6. **Nhập bò chỉ vào chuồng trống** (`IntakeOrderService`): chuồng đang có bò / có lô đang nuôi → 409.
7. **Bán cả lô** (`SalePlanService`): phiếu gồm mọi con của lô, không chọn con, bỏ `PARTIALLY_SOLD` cho phiếu mới;
   con còn hạn ngưng thuốc (`withdrawal_until`) hoặc ca bệnh mở → 409 kèm mã con.
8. **Cho ăn 3 bước**: bằng chứng ảnh máng + Còn/Hết, số bao (khác gợi ý → bắt buộc ghi chú, chờ duyệt), ảnh các bao;
   đúng gợi ý → tự xong + trừ kho.
9. **Tắm / Cắt móng**: một ảnh mỗi con (dùng lại targets như Kiểm tra đàn).
10. **Migration** (V209…): taxonomy mới, chuyển mục lịch dạng cũ của DB khác (không xoá lịch đang chạy), ràng buộc mới.
    OpenAPI `docs/api/openapi-task-acceptance-v1.yaml` + care-plan cập nhật theo.

**Tiến độ (2026-11-15):** Bước 0 ✓ · 1a mỗi N ngày ✓ · 1b Bò/CSVC + Tắm/Cắt móng (V209) ✓ · 1c khẩu phần bao/con ✓ ·
biên nhận ma (V210, V211) ✓ · 2 sửa lịch lô theo khoảng (`POST …/care-plan/edits`, `PlanEdits`) ✓ · 3 tách phương pháp một lần (V212, 409
`CARE_PLAN_NEW_METHOD_NAME_REQUIRED`, `ownMethod`/`newMethodName`) ✓ · 4 đồng bộ việc đã giao (huỷ "Lịch lô đã đổi" /
"Lịch lô đã bỏ" + giao lại) ✓ · 6 nhập bò chỉ chuồng trống (server + web) ✓ — chưa commit; dev V212.
Web lịch lô ✓: bấm ngày → "Thêm việc cho ngày này" / sửa / bỏ (từ hôm nay), kéo nhiều ngày → form; form có Từ/Đến −/+,
mỗi N ngày, ô ngày · lần · bữa · bao; menu Loại việc chia Bò / Cơ sở vật chất; 409 → hộp "Phương pháp mới cho lô".
Đã chạy e2e trên dev (lô Lứa vỗ béo tháng này — đã lên phương pháp riêng "Vỗ béo 40 ngày · Lứa vỗ béo tháng này").
5 đồng bộ số bò (việc của lô chưa nộp theo bò đang ở lô) ✓.
Tấm giao việc lịch lô theo mẫu SheetFeed (`PlanTaskSheet`, hộp thoại 640px: Loại việc Bò/CSVC, Lô, Cám + kho, Khẩu phần,
Giờ ăn nhiều bữa, Tên/Giờ/Các bước cho CSVC, Thuốc + Liều, Từ/Đến/Lặp, ô tổng kết + thanh chấm) ✓ — e2e 31 + 9 bước PASS.
Sửa thêm khi test: giao lại cùng giờ/tên sau khi huỷ phát lại biên nhận cũ (`callOffPlanItem` xoá biên nhận nội bộ),
sửa/bỏ từ ngày đang chọn, khung áp dụng mặc định phương pháp chung.
Trang Phương pháp chăm sóc dùng cùng tấm (chế độ phương pháp: Ngày 1…N, không ngày thật/lô, không vượt số ngày,
tổng bao/con); phác đồ điều trị giữ CareTaskForm (liều theo cân nặng) ✓ — e2e 11 bước PASS.
**Còn lại:** 7 bán cả lô — chưa làm: đổi mô hình phiếu xuất bán của đồng đội (chọn từng con, PARTIALLY_SOLD, 13 test);
cần thống nhất trước (đề xuất: phiếu theo lô `productionBatchId`, server tự lấy mọi con đang ở lô, chặn con còn hạn ngưng
thuốc).
8 cho ăn 3 bước ✓ (V213: `lot_feed_troughs`, `lot_feed_appetite`; bằng chứng ảnh máng · Còn/Hết · số bao · ảnh bao; đúng gợi ý →
tự duyệt + sổ cho ăn; khác gợi ý → bắt ghi lý do, chờ duyệt, kiểm tra RATION "Đổ X bao, gợi ý Y bao. Lý do: …"; 3 ngày liền
máng hết → +1 bao/bữa, 3 ngày liền máng còn → −1 (không dưới 1), báo chủ qua chuông). 9 tắm/cắt móng ✓ (V214
`work_task_evidence_files.cattle_id`; `POST /work-tasks/{id}/targets/{cattleId}/photos`; mỗi con 1 ảnh chụp tại chỗ, "Ổn" không
ảnh bị từ chối, con không thấy → cảnh báo MISSING; danh sách ảnh trả `cows` = ảnh → mã tai, web duyệt ghi mã con dưới ảnh).
App: FeedRunScreen 3 bước, CheckRunScreen chế độ ảnh (Tắm bò / Cắt móng) ✓.
E2E API trên dev: cho ăn đúng gợi ý → ACCEPTED + sổ 10 bao + dòng máng; khác gợi ý không lý do → 400, có lý do → chờ duyệt,
chủ Đạt → sổ 8 bao; gợi ý theo khẩu phần điều chỉnh 10 → 11; tắm 10 con: 9 ảnh + 1 không thấy → SUBMITTED + MISSING, ảnh gắn đúng
con. Dữ liệu thử đã dọn (ảnh R2 qua DELETE_PENDING).
Việc hôm nay ✓: "Giao việc mới" chọn việc chăm lô (cho ăn, nước, tắm, cắt móng, kiểm tra đàn, dọn chuồng, vệ sinh) → mở
`PlanTaskSheet` chế độ ngày (`DayPlanSheet`: chọn lô, người trông chuồng, ngày khoá, không Lặp, giờ đã qua bị chặn) → ghi
1 dòng 1 ngày vào lịch lô (việc Bò lần đầu → đặt tên phương pháp mới); việc riêng (nhập, chuyển, bán, sửa chữa…) giữ
"Việc mới", đổi sang cùng kiểu (640px, nhãn trái ô phải, chip ngày, chân Huỷ + Giao việc). E2E: 11 + 2 + 3 bước PASS.

## Phase 2 — Web
Tấm giao việc chung (Bò / CSVC, Từ–Đến −/+, mỗi N ngày, ô tổng kết + thanh chấm), lịch lô kéo chọn từ hôm nay,
bảng ngày ("Thêm việc cho ngày này", "Sửa lặp lại" mở cùng tấm), hộp đặt tên phương pháp mới, giao nhập bò (chuồng trống),
bán cả lô.

## Phase 3 — App
Cho ăn hướng C, Tắm / Cắt móng ảnh từng con (bố cục Kiểm tra đàn), việc CSVC theo bước.
