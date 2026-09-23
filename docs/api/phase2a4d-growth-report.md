# Phase 2A.4d — Báo cáo tăng trưởng

`GET /api/v1/reports/growth`

Quyền: FARM_OWNER có membership đang hoạt động trong farm được chọn; farm và user phải đang hoạt động. SUPER_ADMIN không mặc nhiên có quyền đọc dữ liệu farm.

| Tham số | Yêu cầu |
|---|---|
| X-Farm-Id | Header UUID bắt buộc |
| from, to | Ngày ISO bắt buộc; kỳ `[from,to)` tối đa 366 ngày |
| cattleId | UUID tùy chọn, giới hạn về một cá thể trong farm |
| page, size | Mặc định 0, 20; page >= 0, size 1–50 |

Response `ApiResponse<GrowthReportDto>`: `farmId`, `from`, `to`, `cattleId` (nullable), `measurements` là `PageResponse<GrowthResponse>`. Mỗi dòng có `id`, `cattleId`, `measuredAt`, `weightKg`, `adgKgPerDay`, `note`, `createdAt`, giống API lịch sử cân. `totalElements` đếm lần cân, không phải số cá thể. Sắp xếp measuredAt rồi id tăng dần; trang vượt cuối trả items rỗng và giữ tổng số dòng.

## Ý nghĩa số liệu

- Chỉ chọn lần cân có measuredAt từ đầu ngày `from` đến trước đầu ngày `to` theo thời gian nghiệp vụ.
- ADG từng lần cân = chênh lệch khối lượng / số ngày lịch so với mốc gần nhất trước đó của cùng cá thể. Sử dụng lại query ADG của CattleRepository; không tạo công thức thứ hai.
- Mốc trước đó có thể nằm ngoài kỳ báo cáo; khối lượng nhập là mốc đầu. Hai mốc cùng ngày trả null, không trả 0. Tăng trọng âm giữ nguyên để phản ánh dữ liệu.
- Kỳ lọc không biến ADG của một lần cân thành ADG toàn kỳ. Không tổng hợp ADG trung bình toàn đàn, không suy luận FCR theo chuồng.
- Lịch sử của cá thể SOLD/EXITED vẫn xuất hiện. Cá thể soft-deleted bị loại. Khi cattleId được chỉ định nhưng không tồn tại trong farm hoặc đã xóa, trả 404.
- Count và danh sách dùng cùng transaction REPEATABLE_READ. Các request phân trang riêng biệt không được bảo đảm cùng một snapshot.

Lỗi: 400 tham số/header không hợp lệ, 401 thiếu hoặc hết hiệu lực xác thực, 403 sai quyền/farm hoặc truy cập bị thu hồi, 404 cattleId không khả dụng trong farm. Dùng payload lỗi hiện hành của Core API.

API đồng bộ chỉ đọc; không migration, không thay đổi schema hay công thức FCR. PDF/XLSX sẽ tái sử dụng cùng quyền, bộ lọc và dữ liệu báo cáo trong slice export tiếp theo.
