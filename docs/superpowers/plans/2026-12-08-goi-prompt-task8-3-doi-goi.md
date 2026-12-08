# Prompt gửi Codex · Task 8 lát 3 (nâng/hạ gói giữa kỳ) · 2026-12-08

Chủ dự án đã duyệt giao lát 3 cho Codex.

Đọc trước: `goi-hop-dong-api.md` (mục 2 và 4), `2026-12-08-goi-be-task8-1-report.md`, `2026-12-08-goi-be-task8-2-report.md`, `goi-giao-tiep.md` (#10, #11 và FE review #11).

## Phạm vi
- Chủ đang có kỳ trả phí theo chủ còn hạn (`owner_plan_terms`), đổi sang gói khác và/hoặc số bò khác.
- **Nâng gói (UPGRADE)**: giá năm mới > giá kỳ hiện tại.
  - Báo giá: `payableVnd` = phần chênh theo thời gian còn lại, dùng lại `UpgradeProration` (làm tròn nửa lên một lần tới đồng, như 725.342 ở hợp đồng). `appliesAt` = null, `endsAt` giữ nguyên.
  - Prepare: `POST /farms/{farmId}/subscription/orders` với `operation=UPGRADE` (hoặc giá trị đơn hiện có phù hợp, ghi rõ trong #12), `planId`, `expectedPlanVersion`, `herdSize`. Giá và snapshot v3 chốt lúc tạo đơn.
  - Apply (cùng transaction với settlement): đóng kỳ hiện tại tại thời điểm áp dụng, tạo kỳ mới cùng `expires_at` cũ, gói/số bò/snapshot mới, `source_order_id`. Hạn mức có hiệu lực ngay.
  - Đã trả gia hạn (lát 2) rồi mới nâng: **kỳ nối tiếp đã trả giữ nguyên** (gói, số bò, giá), không sửa, không hoàn. Quote/overview phải cho FE biết kỳ nối tiếp này (gói, số bò, `startsAt`) để web báo "Năm sau vẫn là …".
  - **Mức thu tối thiểu**: phần chênh nhỏ hơn mức tối thiểu thì thu bằng mức tối thiểu (đề xuất 10.000 VND). Kiểm giới hạn số tiền tối thiểu của PayOS rồi chốt con số, để ở cấu hình server, ghi vào #12. `payableVnd` trong quote đã là số sau khi áp mức tối thiểu. Không có nhánh đổi gói miễn phí khi số chênh nhỏ.
- **Hạ gói (DOWNGRADE)**: giá năm mới < giá kỳ hiện tại.
  - Không thu tiền, không hoàn tiền. Chỉ **lưu lịch hạ** (gói/số bò cho năm sau). Lịch hạ **không tự tạo kỳ mới** và không tự trừ tiền: hết kỳ mà chủ không gia hạn thì đi theo luồng hết hạn bình thường (Task 12–13). Lịch hạ chỉ quyết định lần gia hạn tiếp theo mua gói/số bò nào, với giá công thức lúc gia hạn.
  - Không cho hạ thấp hơn số bò, nhân viên, trại đang dùng (400 theo trường như lát 1).
  - Có API xem và huỷ lịch hạ đang chờ; overview trả lịch này (ví dụ `scheduledChange { planId, planName, cows, appliesAt }`).
  - Gia hạn (lát 2) khi đã có lịch hạ: quote RENEW và prepare RENEW dùng gói/số bò của lịch hạ (giá thấp hơn); trả xong thì lịch hạ được đánh dấu đã dùng. Ghi rõ trong #12.
- Cùng giá (đổi gói/số bò mà giá năm bằng nhau): theo nhánh báo giá đổi gói giá 0 ở kỳ tiếp theo đã có ở lát 2.
- Quyết định chủ dự án đã chốt:
  1. Nâng gói khi đang có lịch hạ chờ → 409 rõ mã, bắt huỷ lịch hạ trước (web có nút "Huỷ lịch hạ" ngay trong ngăn Đổi gói). Không tự huỷ lịch hạ trong lúc apply thanh toán.
  2. Nâng gói trong 7 ngày cuối kỳ vẫn cho phép, trả phần chênh (không thấp hơn mức thu tối thiểu).
  3. Kỳ gia hạn đã trả giữ nguyên khi nâng gói.
- Chống trùng: một đơn mở mỗi chủ, idempotency key, webhook/PayOS lặp không tạo thêm kỳ, nâng đồng thời hai lần chỉ một đơn thành công.

## Ràng buộc
- Đường thanh toán và sổ tín dụng là HIGH/CRITICAL: chạy GitNexus impact cho `PaymentSettlementService.apply`, `OwnerPurchaseService`, `SubscriptionOrderService.prepare`, `UpgradeProration`, `UpgradeExecutionService`, `SubscriptionChangeActivationService`, `UpgradeCashSettlementService` trước khi sửa; báo callers/processes/risk. Không phá luồng nâng gói theo trại cũ (legacy) đang chạy. Điểm HIGH/CRITICAL ngoài lát 3 → dừng hỏi chủ dự án.
- Không commit/push/stash. Không sửa migration đã áp dụng (V259+).
- TDD trên PostgreSQL test (:55432, schema riêng). Tối thiểu: `upgradeChargesTheDifferenceByRemainingDays`, `upgradeKeepsExpiryAndRaisesLimitsNow`, `downgradeIsAppliedAtRenewalAndNeverBelowUsage`, `cancelScheduledDowngrade`, `upgradeBlockedWhileDowngradeScheduled`, `upgradeAfterPaidRenewalKeepsSuccessor`, `upgradeChargesAtLeastMinimum`, `upgradeInLastWeekAllowed`, `renewalFollowsScheduledDowngrade`, `scheduledDowngradeNeverCreatesUnpaidTerm`, `quoteDoesNotChangeAnyData`, webhook lặp, nâng đồng thời.
- Không đụng lát 4 (Free khi đăng ký) và Task 12–13 (ân hạn, nhắc hạn). **Không làm thông báo chuông** cho nâng/hạ gói ở lát này: đã ghi vào Task 13 của kế hoạch giai đoạn 2. Biên lai email hiện có giữ nguyên.
- Dựng lại core dev :8090 sau khi test xanh; báo rõ migration mới.

## Bàn giao
- Báo cáo `2026-12-08-goi-be-task8-3-report.md`.
- Mục #12 trong `goi-giao-tiep.md`: hợp đồng nâng/hạ (request, lỗi, hình dạng overview/quote, API lịch hạ), điểm FE cần đổi; dừng chờ FE review.
- Nếu tiện, xử lý luôn hai đề nghị ở FE review #11: `renewalOpensAt` trong quote RENEW và `nextTerm` trong overview. Ghi rõ đã làm hay chưa.
- Gợi ý dữ liệu thử trên dev: `demo.standard` (Tiêu chuẩn 200 con, còn ~353 ngày).
