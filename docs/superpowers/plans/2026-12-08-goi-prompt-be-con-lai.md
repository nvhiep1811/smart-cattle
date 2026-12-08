# Prompt gửi Codex · Backend còn lại của giai đoạn 2 gói · 2026-12-08

Chủ dự án đã duyệt giao Codex toàn bộ phần backend còn lại: #5, Task 8 lát 4, Task 11, Task 12, Task 13. Web do Claude làm sau khi BE bàn giao.

Đọc trước: `2026-12-08-goi-theo-tai-khoan-giai-doan-2.md` (Task 11–13), `goi-hop-dong-api.md`, `goi-giao-tiep.md` (#5, #9, #10–#12 và các FE review), báo cáo lát 1–3.

## Thứ tự và điểm dừng

Làm lần lượt 1 → 5. Mỗi việc xong (test xanh) thì ghi một mục bàn giao riêng trong `goi-giao-tiep.md` (#13, #14, …) và **làm tiếp việc sau**, không cần chờ FE review từng việc. Chỉ dừng hỏi chủ dự án khi gặp điểm HIGH/CRITICAL ngoài phạm vi dưới đây, hoặc một quyết định nghiệp vụ chưa ghi ở đây.

### 1. #5 · Tạo nháp gói công thức không cần giá
- `POST /admin/service-plans` bỏ đồng thời `price` và `billingPeriodMonths` → tạo nháp công thức, kỳ 12 tháng. Gửi cả hai → giữ chế độ cũ. Gửi một trong hai → 400 theo trường.
- Phát hành (ACTIVE) chỉ khi công thức hợp lệ; chưa hợp lệ → 400 theo trường của công thức. Giá catalog suy ra từ số con hợp lệ thấp nhất khi phát hành (như A ở #9).
- Test: `createsFormulaDraftWithoutPrice`, `oneOfPriceOrPeriodIsRejected`, `publishRequiresValidFormula`, `legacyCreateStillWorks`.

### 2. Task 8 lát 4 · Tự cấp Miễn phí khi đăng ký
- Chủ trại mới (đăng ký xong, có trại đầu tiên) được cấp kỳ Free theo D ở #9: gói `defaultPlan` ACTIVE, số bò `formula.freeCows`, snapshot v3 tại lúc cấp, không có ngày hết hạn, tối đa một lần mỗi chủ (`owner_free_allocations`).
- Chạy trong cùng transaction tạo trại đầu tiên / kích hoạt chủ. Lặp lại (retry, tạo trại thứ hai) không cấp thêm.
- Backfill idempotent cho chủ đang có trại mà chưa có kỳ nào (migration hoặc job một lần), không đụng chủ đã có kỳ trả phí.
- Test: `newOwnerGetsOneFreeTerm`, `secondFarmDoesNotGrantAgain`, `backfillSkipsOwnersWithTerms`, `noDefaultPlanFailsClearly`.

### 3. Task 11 · Chặn FCR và lời lỗ theo gói ở server
- Dùng `SubscriptionFeatureGuard.requireCapability` cho `FCR_REPORT` và `LOT_PROFIT` ở các endpoint báo cáo tăng trọng/FCR và lời lỗ theo lô (`FatteningSummary*`, `LotEconomics*` và các endpoint web `/app/reports`, `/app/lots/profit` đang gọi). Lỗi: `403 FEATURE_NOT_INCLUDED` (đã có trong `ErrorCode`).
- Chế độ OBSERVE chỉ đếm `would_deny`, không chặn (dev đang OBSERVE có chủ đích; prod mặc định ENFORCE).
- Kiểm cả đường MCP/trợ lý AI nếu gọi cùng dữ liệu (`fcr_summary`, `fattening_summary`): cùng quy tắc, ghi rõ trong bàn giao.
- Test: `fcrIsRefusedOnABasicPlanInEnforce`, `lotProfitIsRefusedOnABasicPlanInEnforce`, `observeModeNeverBlocks`, `paidPlanStillSeesReports`.

### 4. Task 12 · Hết hạn, ân hạn, vượt hạn mức, quay về Miễn phí
- Trạng thái theo kỳ của chủ (đã có field `plan.state` ở overview): `OK` → `NEAR_EXPIRY` (≤ 30 ngày) → `GRACE` (0–7 ngày sau hạn) → hết ân hạn.
- **Trong ân hạn**: mọi thứ chạy như cũ. Gia hạn (lát 2) phải nhận kỳ vừa hết trong ân hạn; kỳ mới bắt đầu từ ngày hết hạn cũ (không mất ngày). Hiện lát 2 từ chối kỳ đã hết hạn: sửa chỗ này.
- **Hết ân hạn mà không gia hạn**: chủ quay về gói Miễn phí (gói `defaultPlan`, `freeCows`, không hạn). Không tính là cấp Free mới (không vi phạm "một lần mỗi chủ"): ghi rõ cách làm (mở lại kỳ Free cũ hay tạo kỳ Free theo allocation cũ).
  - Lịch hạ chưa dùng (lát 3) bị bỏ khi quay về Free.
  - Nếu đang dùng vượt mức Free (bò, nhân viên, trại) → `OVER_LIMIT`: chặn thêm bò, thêm nhân viên, AI vượt quỹ, FCR/lời lỗ. **Cho phép** ăn, bệnh, bán, nhập kho, cập nhật thông số. Ảnh quét da vẫn lưu, AI không chạy. Không xoá, không ẩn dữ liệu. Trả tiền (mua mới) → thoát `OVER_LIMIT` ngay.
  - Không vượt mức Free → `OK` trên gói Free.
- Chuyển trạng thái phải tính theo thời gian, không cần job mới nếu đọc được tại thời điểm hỏi; nếu cần job thì idempotent.
- Test: `graceKeepsEverythingWorking`, `payingInGraceContinuesFromTheOldEnd`, `afterGraceReturnsToFree`, `returnToFreeDoesNotUseANewAllocation`, `overLimitBlocksOnlyNewCowsWorkersAndAi`, `noCattleDataIsHidden`, `scheduledDowngradeDroppedOnReturnToFree`, `buyingLeavesOverLimit`.

### 5. Task 13 · Nhắc hạn và sự kiện gói vào chuông (phần server)
- Theo Task 13 trong kế hoạch (đã bổ sung 2026-12-08): nhắc 30·7·1 đọc **kỳ theo chủ**, một lần mỗi mốc mỗi chủ (khoá chống trùng), chủ nhiều trại chỉ một lần. Luồng nhắc theo trại cũ không gửi trùng cho chủ đã chuyển sang kỳ theo chủ.
- Sự kiện vào chuông theo mô hình sự kiện chuẩn hiện có (server gửi mã + tham số, web/app dịch): nâng gói xong; lưu lịch hạ; huỷ lịch hạ; nhắc 30·7·1 (ghi gói, số bò, giá sẽ gia hạn khi có lịch hạ); vào ân hạn; quay về Free; vào vượt hạn mức.
- Biên lai email giữ nguyên. Email nhắc theo opt-in hiện có.
- Test: `eachMilestoneFiresOnce`, `paidOwnerGetsNoReminder` (đã trả năm sau thì không nhắc), `freeOwnerGetsNone`, `ownerWithManyFarmsGetsOneReminder`, `reminderNamesScheduledDowngrade`, `planEventsReachTheBell`, `legacyFarmReminderDoesNotDuplicate`.

## Ràng buộc chung
- Trước khi sửa mỗi việc: GitNexus impact cho các symbol sẽ đổi; báo callers/processes/risk trong bàn giao. HIGH/CRITICAL thuộc phạm vi trên coi như đã duyệt; ngoài phạm vi → dừng hỏi.
- Không commit/push/stash. Không sửa migration đã áp dụng (V260+).
- TDD trên PostgreSQL test (:55432, schema riêng mỗi lớp test). Chạy lại nhóm hồi quy gói/thanh toán/entitlement sau mỗi việc.
- Không phá luồng theo trại cũ (`/app/billing`) đang chạy.
- Dev: dựng lại core :8090 sau khi xong cả 5 việc (hoặc sau việc cần thử sớm), báo migration mới. Không sửa tay dữ liệu thanh toán trên dev.

## Bàn giao
- Một báo cáo chung `2026-12-08-goi-be-con-lai-report.md` (mỗi việc một mục: thay đổi, impact, test, điểm FE cần làm).
- Mỗi việc một mục trong `goi-giao-tiep.md` kèm hợp đồng API/sự kiện mới cho FE. Cập nhật bảng tiến độ ở đầu file.
- Cuối cùng chạy `detect_changes --scope all`, báo kết quả, rồi dừng chờ FE review.
