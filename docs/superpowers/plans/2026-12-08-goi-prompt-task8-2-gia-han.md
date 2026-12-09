# Prompt gửi Codex · Task 8 lát 2 (gia hạn thủ công) · 2026-12-08

Chủ dự án đã duyệt làm lát 2 và đã gửi prompt này cho Codex.

Đọc trước: `2026-12-08-goi-be-task8-1-report.md`, `goi-hop-dong-api.md`, `goi-giao-tiep.md` (#10 và "FE → BE · nối nút Thanh toán").

## Phạm vi
- `POST /farms/{farmId}/subscription/orders` với `operation=RENEW` cho chủ có kỳ trả phí theo chủ (`owner_plan_terms`, `source_order_id`) còn hạn.
- Gia hạn đúng gói và đúng số bò của kỳ hiện tại; giá từ công thức đã phát hành. Gửi planId/herdSize khác kỳ hiện tại thì lỗi rõ mã.
- Khi apply (`PaymentSettlementService.apply`, cùng transaction): tạo kỳ mới nối tiếp, bắt đầu đúng lúc kỳ cũ hết, dài 12 tháng, có `source_order_id`, snapshot v3 tính tại lúc tạo đơn. Không đóng/sửa kỳ cũ. Mốc hiệu lực vẫn `LEAST(expires_at, converted_at)`.
- Cửa sổ gia hạn dùng `renewalWindowDays`; quá sớm → `SUBSCRIPTION_STATE_CHANGED` kèm ngày mở.
- Chống trùng: một đơn mở mỗi chủ, idempotency key, không gia hạn hai lần cho một kỳ, PayOS/thanh toán lặp không tạo thêm kỳ.
- Gói đã hết hạn hoàn toàn: ngoài lát 2, trả lỗi rõ, ghi vào bàn giao.
- `/account/overview` và quote (RENEW) trả đúng kỳ, hạn mới, số tiền.

## Ràng buộc
- Đường thanh toán HIGH/CRITICAL: chạy impact (GitNexus) cho `PaymentSettlementService.apply`, `OwnerPurchaseService`, `SubscriptionOrderService.prepare` trước khi sửa; báo callers/processes/risk. Điểm HIGH/CRITICAL ngoài lát 2 → dừng hỏi chủ dự án.
- Không commit/push/stash. Không sửa migration đã áp dụng (thêm V258+).
- TDD trên PostgreSQL test (:55432, schema riêng): thành công, quá sớm, trùng đơn, PayOS lặp, sai gói/số bò, nối tiếp kỳ, đồng thời.
- Không tự động trừ tiền; không đụng lát 3 (nâng/hạ) và lát 4 (Free khi đăng ký).
- Dựng lại core dev :8090 chỉ sau khi test xanh; báo rõ nếu có migration mới.

## Bàn giao
- Báo cáo `2026-12-08-goi-be-task8-2-report.md`.
- Mục #11 trong `goi-giao-tiep.md`: hợp đồng RENEW (request, lỗi, overview/quote), điểm FE cần đổi; dừng chờ FE review.
- Nêu rõ đề xuất huỷ đơn `RECONCILIATION_REQUIRED` (PayOS xác nhận 0 giao dịch) còn tồn hay đã làm.
