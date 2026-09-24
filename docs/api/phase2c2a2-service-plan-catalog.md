# Phase 2C.2a.2 — Danh mục gói dịch vụ công khai

`GET /api/v1/service-plans` phục vụ Khách và người dùng xem danh mục gói (UC34).
Không cần đăng nhập; chỉ GET tại đúng đường dẫn này được mở công khai.
Response dùng `ApiResponse`, `data` là danh sách; không có gói phù hợp trả `[]`.

## Dữ liệu và hiển thị

- Mỗi gói có `id`, `code`, `name`, `price`, `currency`, `billingPeriodMonths`, `defaultPlan`, `features`, `limits`.
- `price` là số tiền nguyên theo đồng; `currency` luôn `VND`. FE định dạng theo locale Việt/Anh, không quy đổi tiền khi đổi ngôn ngữ. Không hardcode giá mẫu trong UI.
- `billingPeriodMonths` là số tháng lịch dương cho gói trả phí, hoặc null cho gói mặc định miễn phí không hết hạn. Endpoint này không tính ngày hết hạn.
- `name` hiện là nội dung lưu trong DB dùng làm fallback. Endpoint chưa dịch nội dung tên/tính năng gói theo Accept-Language; khả năng dịch marketing content cần bổ sung riêng, không được hiểu là đã hoàn tất i18n toàn ứng dụng.
- `features` và `limits` là metadata mô tả. Giá trị rỗng thể hiện chưa cấu hình; không đồng nghĩa không giới hạn. Việc kiểm tra entitlement/hạn mức trên backend là công việc tiếp theo.
- Sắp xếp gói mặc định trước, các gói khác theo `code`.

## Điều kiện công khai và nâng cấp dữ liệu

Gói phải ACTIVE, currency VND, giá nguyên đồng. Gói mặc định phải miễn phí và không có kỳ hạn; gói trả phí không phải mặc định, có giá dương và kỳ hạn tháng dương.

V19 thêm currency, billing_period_months, features (JSONB array), limits (JSONB object).
Chỉ gói mặc định miễn phí được backfill VND. Gói trả phí cũ chưa có đủ metadata được giữ nguyên nhưng chưa công khai; không tự suy ra đơn vị tiền tệ hay kỳ hạn của giá cũ.
Migration không cập nhật farm_subscriptions. Subscription hiện có vẫn được tra cứu kể cả khi catalog plan bị vô hiệu hóa.

## Ranh giới bàn giao

Đây là API đọc danh mục và nền tảng metadata. Chưa có UI quản trị gói UC38, API chỉnh sửa giá/hạn mức, checkout, tự động gia hạn hay tính tiền nâng cấp. Không seed gói trả phí hoặc giá thương mại giả định. Quy tắc xử lý thời gian còn lại và thời điểm hạ cấp/hủy phải được chốt trước các luồng thay đổi subscription.
