# Kế hoạch: Bàn giao lô

Thiết kế: `docs/superpowers/specs/2026-11-29-ban-giao-lo-design.md`. Làm theo TDD: test tích hợp đỏ trước, rồi code.

## Phân tích ảnh hưởng (GitNexus, 29/11)

- `requireCurrentTaskAccess`: CRITICAL (21 nơi: start/progress/complete/cancel/patch, đồng bộ app, cho nghỉ việc).
  Không sửa hành vi; móc "nhận lại việc" đặt trước nó ở `start` và `SyncPushWorker` (chỉ lệnh START).
- `assertAssignmentAvailable`: CRITICAL (42 nơi: trùng giờ, Trợ lý AI, lịch chăm sóc, tiêm). Chỉ tách phần kiểm tra
  thành hàm trả về kết quả; hàm cũ ném lỗi như trước.
- `setKeepers`, `PlanHandOutService.move`: UNKNOWN (chỉ một nơi gọi: `CarePlanController`), xác nhận bằng grep.

## Các bước

1. Test đỏ (`TaskAcceptanceIntegrationTest`, nhóm "handover"): chuyển/giữ/ghi nhận, bấm trùng, giữ lô khác, `basedOn`
   cũ, lô kết thúc, quá giờ giữ/chuyển, trùng giờ, nhận lại việc, `TASK_REASSIGNED`, cho nghỉ việc, phiếu nhập #38.
2. V235: `lot_handovers`, `lot_handover_items`, trigger một người một lô.
3. `ErrorCode`: `KEEPER_TAKEN`, `KEEPERS_CHANGED`, `TASK_REASSIGNED`, `KEEPER_HAS_LOT`.
4. `WorkTimeService.isAssignmentAvailable` + `takeBackWindow`; `WorkTaskLifecycleService.handoverForLot`,
   `takeBack` (SPI `HandedOverWork` do careplan cài).
5. `LotHandoverService` (preview / apply một giao dịch), `LotKeeperService` luật #1, #34; controller; bỏ
   `PlanHandOutService.move`.
6. Phiếu nhập #38; cho nghỉ việc #39 (SPI `LotKeeping`).
7. Xanh: nhóm handover + hồi quy (TaskAcceptance, HealthCase, LotBarn, CareTemplate, FeedCheck, FarmWorker*).
8. OpenAPI + kiểu web; web hộp Người phụ trách; app `TASK_REASSIGNED`.
9. Build lại core dev, dọn + seed dữ liệu UAT, chạy UAT.

## Dữ liệu UAT (seed_handover_2026-11-29.py)

| Lô | Chuồng | Bò | Người phụ trách |
|---|---|---|---|
| Brahman lai · 20/11 | Chuồng A (6) | 5 (BL-001…005) | Mai |
| Lai Sind · 22/11 | Chuồng B (4) | 4 (LS-001…004) | Hùng |
| — | Chuồng C, D (4) trống, Chuồng cách ly | — | Tư, Bảo không giữ lô |

Hôm nay của lô Brahman: một việc Mai đang làm (đã bắt đầu), một việc đã quá giờ chưa làm.

## Kịch bản UAT

| # | Thao tác | Kỳ vọng |
|---|---|---|
| U1 | Mở Người phụ trách lô Brahman | Hùng bị khoá, ghi "Lai Sind · 22/11" |
| U2 | Chọn Bảo | Tóm tắt: N việc chuyển sang Bảo · 1 việc Mai đang làm · 1 việc quá giờ (Giữ Mai) |
| U3 | Lưu | Báo "Đã bàn giao…"; Việc hôm nay: việc chưa tới giờ của lô là Bảo; việc đang làm và việc quá giờ vẫn Mai |
| U4 | Đổi Bảo → Tư → Bảo | Mỗi lần đều thành công |
| U5 | API: đặt Bảo cho lô Lai Sind | 409 `KEEPER_TAKEN` |
| U6 | API: gửi lại đúng lệnh cùng mã | Cùng mã bàn giao, không tạo lần mới |
| U7 | API: `basedOn` cũ | 409 `KEEPERS_CHANGED` |
| U8 | API (Mai): bắt đầu việc đã chuyển cho Bảo, Bảo chưa làm | 200, việc về Mai (`TAKEN_BACK`) |
| U9 | API (Mai): bắt đầu việc Bảo đã bắt đầu | 409 `TASK_REASSIGNED` |
| U10 | Cho Hùng nghỉ không chọn người nhận | 409 `KEEPER_HAS_LOT` |

## Kết quả (29/11/2026)

- TDD: 9 test tích hợp mới đỏ trước (8/8 đúng lý do), xanh sau khi làm.
- Hồi quy: 392 test, 0 lỗi (TaskAcceptance 86, WorkTime/WorkTask/SyncPush/FarmWorker, kiến trúc, LotBarn, CareTemplate,
  FeedCheck, HealthCase). 26 lớp dùng schema chung `public` của DB test (lệch checksum V132/V206–209 từ trước) chạy lại
  trên schema mới `handover_regress`: 127/127. App hiện trường 210/210, i18n dùng chung 5/5.
- UAT trên dev: web U1–U3 đạt 5/5 (sửa thêm: đếm việc quá giờ ở xem trước và kết quả); API U4–U10 đạt 10/10.
  U9 "người mới đã bắt đầu" do chủ trại mở việc thay (nhân viên chỉ mở được từ 30 phút trước giờ).
- Dữ liệu dev đã dọn và seed lại sạch theo bảng "Dữ liệu UAT" ở trên. Script: `reports/db-backups/reset_dev_farm_2026-11-29.sql`,
  `seed_handover_2026-11-29.py`, `uat_handover_api_2026-11-29.py`; backup trước khi dọn: `dev_before_handover_2026-11-29.dump`.
- Còn để sau: xin nghỉ / người làm thay (#24, #40); thông báo tóm tắt một dòng cho người nhận lô.
