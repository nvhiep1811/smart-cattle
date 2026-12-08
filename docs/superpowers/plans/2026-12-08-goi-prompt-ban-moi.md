# Prompt gửi Codex · Bản mới: chỉ gói theo tài khoản, seed mới · 2026-12-08

Chủ dự án đã chốt (2026-12-08): từ giờ chỉ có **gói công thức theo tài khoản chủ** (OWNER_BASIC / OWNER_STANDARD / OWNER_PROFESSIONAL). Không giữ tương thích với gói theo trại cũ. Dev được reset và nạp seed mới. Migration: **giữ lịch sử Flyway**, thêm migration mới để xoá phần cũ (không gộp, không sửa migration đã áp dụng).

Đọc trước: `goi-giao-tiep.md` (#13–#19), `goi-hop-dong-api.md`, `2026-12-08-goi-be-con-lai-report.md`, `docs/operations/account-farm-cutover.md`.

## Việc

### 1. Bỏ luồng gói theo trại cũ
- Xoá luồng mua/gia hạn/nâng/hạ theo trại: gói kiểu cũ (policy v1/v2, `price` + `billingPeriodMonths` không có công thức), thao tác `UPGRADE` cũ, `UpgradeCashSettlementService` và nhánh `entitlements.apply` cho đơn không phải v3, hẹn ngừng/đổi gói cuối kỳ (`/farms/{id}/subscription/lifecycle`, `/cancellation`), nhắc hạn theo trại cũ, `farm_subscriptions` làm nguồn quyền.
- `POST /admin/service-plans` chỉ còn tạo nháp công thức (`{code,name}`); bỏ chế độ gửi `price` + `billingPeriodMonths`. Bỏ `PATCH /admin/service-plans/{id}/price`.
- Catalog `GET /service-plans`: mọi gói đều có `formula`; `purchasable` chỉ theo quy tắc công thức. Bỏ `policy`/`policyState`/`policyRevision`/`limits` nếu không còn ai dùng (ghi rõ trong hợp đồng).
- Quyền và hạn mức (bò, nhân viên, trại, AI, FCR, lời lỗ) chỉ đọc từ kỳ theo chủ (Free nếu không có kỳ trả phí).
- **Giữ** (web mới đang dùng): `/farms/{farmId}/subscription/orders` (list, get, prepare với `PURCHASE`/`RENEW`/`CHANGE`, checkout, reconcile, cancel), webhook/return PayOS, `/account/overview`, `/account/quote`, `/account/capabilities`, `/account/scheduled-change`, `/farms/{id}/entitlements` (đồng hồ hạn mức), `/production-batches/{id}/herd`. Nếu thấy nên chuyển đơn sang đường `/account/orders` thì đề xuất ở #19, chưa đổi.
- `GET /farms/{id}/subscription/active`: bỏ, hoặc giữ nhưng trả từ kỳ theo chủ, ghi rõ chọn gì.

### 2. Onboarding và thêm trại theo bản mới
- Bỏ pha `LEGACY` và cơ chế cutover: đăng ký xong luôn cấp kỳ Free theo chủ (như #14 ở pha ACTIVE).
- `POST /farms` (chủ thêm trại): nếu số trại sau khi thêm ≤ `farms` của gói hiện tại → trại `ACTIVE` ngay, không chờ thanh toán. Vượt → `409` với mã riêng (đề xuất `FARM_LIMIT_REACHED`, `data`: `{ limit, planName }`) để web mời nâng gói. Bỏ `PENDING_ACTIVATION` / `activationMode` nếu không còn dùng; `GET /account/onboarding` bỏ hoặc trả `{ farms, farmLimit }`, ghi rõ.
- OVER_LIMIT (#16) vẫn chặn thêm trại.

### 3. Migration
- Thêm migration mới (V262+) xoá bảng/cột/dữ liệu chỉ dùng cho luồng cũ. Không sửa V1–V261.

### 4. Seed dev mới
- Viết lại seed cho bản mới (thay `seed-dev-plans.sql` + `seed-dev-owner-terms.sql` bằng một bộ nhất quán, chạy được trên DB trống sau Flyway):
  - Chỉ 3 gói công thức như dev hiện tại (công thức Cơ bản/Tiêu chuẩn/Chuyên nghiệp giữ nguyên số).
  - `demo.owner`: Cơ bản Free 50 bò, 1 trại (dữ liệu chuồng/bò/ca bệnh/việc như `seed-dev-barns.sql`, `seed-dev-support.sql`).
  - `demo.standard`: Tiêu chuẩn 200 bò, 2 trại, còn ~350 ngày.
  - `demo.grace`: kỳ trả phí vừa hết 2 ngày (đang ân hạn).
  - `demo.overlimit`: đã về Free, đang có > 50 bò (OVER_LIMIT).
  - Mật khẩu demo theo quy ước seed hiện có. Không in mật khẩu ra báo cáo.
- Reset DB dev (:8090) và nạp seed mới — **chủ dự án đã đồng ý xoá toàn bộ dữ liệu dev**. Ghi lại lệnh reset + thứ tự nạp seed trong báo cáo.

## Ràng buộc
- GitNexus impact trước mỗi symbol sửa/xoá; báo callers/processes/risk. HIGH/CRITICAL trong phạm vi trên coi như đã duyệt; ngoài phạm vi → dừng hỏi ở #19.
- TDD trên PostgreSQL test :55432. Test cũ chỉ kiểm luồng theo trại → xoá cùng code; test còn giá trị → chuyển sang kỳ theo chủ. Hồi quy toàn bộ nhóm gói/thanh toán/entitlement/onboarding/farm.
- Không commit/push/stash.
- Cập nhật OpenAPI + `goi-hop-dong-api.md` qua mục #19 (FE chốt hợp đồng).

## Bàn giao
- Báo cáo `2026-12-08-goi-ban-moi-report.md`: đã xoá gì, API còn/đổi/bỏ, migration mới, seed + lệnh reset, kết quả test, `detect_changes --scope all`.
- Trả lời dưới #19 trong `goi-giao-tiep.md` với danh sách API bỏ/đổi cho FE, cập nhật bảng tiến độ, rồi dừng chờ FE review.
