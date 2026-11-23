# Phase 2A.1 — UC15: kế hoạch xuất bán và doanh thu dự kiến

Implementation: `domain/sales`; migration additive `V14__sale_plans.sql`.
Machine-readable contract: `openapi-sale-plans-v1.yaml`.

## Phạm vi và quyền

Chỉ thành viên `FARM_OWNER` đang hoạt động trong trang trại đang hoạt động được dùng tất cả endpoint bên dưới. `FIELD_WORKER` và `SUPER_ADMIN` không có owner membership không được truy cập. Không dùng `users.role` cũ.

Đây là kế hoạch, **không phải giao dịch xuất bán**: không cập nhật SOLD/EXITED, không tạo doanh thu thực tế hoặc chi phí, không giữ chỗ độc quyền cá thể. Một cá thể có thể xuất hiện trong nhiều kế hoạch nhưng chỉ một lần trong mỗi kế hoạch. Xác nhận giao dịch và cập nhật kế hoạch sau bán thuộc 2A.2.

## Endpoint

Base path `/api/v1`. Tất cả yêu cầu `Authorization: Bearer <token>` và `X-Farm-Id: <uuid>`.
Mọi lệnh ghi yêu cầu `Idempotency-Key` (1–128 ký tự).

| Method | Path | Nội dung |
|---|---|---|
| POST | `/sale-plans` | Tạo metadata và 0–200 dòng cá thể; HTTP 201 |
| GET | `/sale-plans?page=0&size=20` | Danh sách metadata; size 1–50, page >= 0; gồm cả kế hoạch hủy |
| GET | `/sale-plans/{id}` | Chi tiết + dòng đang được chọn + ước tính và lý do chưa hợp lệ |
| PUT | `/sale-plans/{id}` | Thay toàn bộ metadata có thể chỉnh sửa; không thay danh sách cá thể |
| PUT | `/sale-plans/{id}/items` | Thay toàn bộ danh sách cá thể đang chọn, tối đa 200 dòng |
| POST | `/sale-plans/{id}/cancel` | Hủy kế hoạch, lưu lý do, người hủy và thời điểm |

Tất cả response bọc `ApiResponse<T>` gồm `success`, `code`, `message`, `data`.
GET list dùng `PageResponse<Header>`: `data.items` là metadata (không chứa items/estimate); `data.page` có `page`, `size`, `totalElements`, `totalPages`. Thứ tự `createdAt DESC, id ASC`.

## Tạo kế hoạch

```json
{
  "name": "Xuất bán cuối tháng 9",
  "expectedSaleDate": "2026-09-30",
  "selectionCriteria": "Bò đủ khối lượng trong đợt nuôi hiện tại",
  "note": null,
  "items": [
    {
      "cattleId": "00000000-0000-0000-0000-000000000001",
      "expectedWeightKg": 300.125,
      "expectedPricePerKg": 85000.50,
      "preparationStatus": "PLANNED",
      "note": null
    }
  ]
}
```

UUID trên chỉ minh họa; dùng ID cá thể có thật trong cùng trang trại.

- `name` bắt buộc, không chỉ khoảng trắng, <=150 ký tự; `expectedSaleDate` bắt buộc dạng ngày ISO. Không tự dời ngày kế hoạch quá hạn.
- `selectionCriteria`, `note` tùy chọn, <=2000 ký tự. Tiêu chí chỉ là mô tả, không phải câu SQL hay bộ lọc tự chạy. Danh sách `items` quyết định cá thể được chọn.
- `items` bắt buộc nhưng được rỗng. `cattleId` bắt buộc; cá thể phải thuộc farm, ACTIVE và chưa xóa mềm tại thời điểm ghi.
- `expectedWeightKg` được null/không gửi; nếu có phải >0, tối đa 9 chữ số phần nguyên, 3 chữ số thập phân.
- `expectedPricePerKg` được null/không gửi; nếu có phải >=0, tối đa 15 chữ số phần nguyên, 2 chữ số thập phân; đơn vị VND/kg.
- `preparationStatus` bắt buộc: `PLANNED` hoặc `READY`; READY chỉ là trạng thái chuẩn bị do chủ trại ghi nhận, không tự chứng nhận bò đủ điều kiện bán.
- Trường không thuộc request (ví dụ `farmId`, `createdBy`, `status`, `expectedAmount`, `totalExpectedRevenue`) bị từ chối, không bind tự động.

## Ước tính

`expectedAmount_i = round(expectedWeightKg_i × expectedPricePerKg_i, 2, HALF_UP)`.
`totalExpectedRevenue = sum(expectedAmount_i)` khi toàn bộ danh sách đủ dữ liệu và hợp lệ.

Ví dụ: `300.125 × 85000.50 = 25510775.06`; thêm cá thể `250 × 80000` thì tổng `45510775.06`.
Hai dòng `0.125 × 1` cho `0.13 + 0.13 = 0.26`, không làm tròn một lần ở tổng cuối.
Giá 0 được nhập rõ ràng khác với giá chưa biết (`null`). Không dùng giá thị trường hay dự báo ADG để tự điền số liệu.

Trong chi tiết, mỗi item có `id`, `cattleId`, `cattleCode`, hai giá trị dự kiến, `expectedAmount`, `preparationStatus`, `note`, `cattleStatus`, `eligible`.
`expectedAmount` vẫn là phép tính theo dữ liệu dự kiến, ngay cả khi cá thể sau đó không còn đủ điều kiện; UI phải kiểm tra `eligible` và `estimate.reasons`, không cộng lại thành doanh thu hợp lệ.

```json
{
  "currency": "VND",
  "cattleCount": 1,
  "totalExpectedWeightKg": 300.125,
  "totalExpectedRevenue": 25510775.06,
  "reasons": []
}
```

`totalExpectedRevenue` trả `null` nếu có bất cứ lý do nào:

| code | Ý nghĩa | cattleId |
|---|---|---|
| NO_ITEMS | Chưa chọn cá thể | null |
| MISSING_WEIGHT | Thiếu khối lượng dự kiến | ID cá thể |
| MISSING_PRICE | Thiếu đơn giá dự kiến | ID cá thể |
| CATTLE_INELIGIBLE | Cá thể đã SOLD/EXITED hoặc bị xóa mềm sau khi lập kế hoạch | ID cá thể |
| PLAN_CANCELLED | Kế hoạch đã hủy | null |

`totalExpectedWeightKg` null nếu không có dòng hoặc thiếu khối lượng; nếu đủ thì là tổng khối lượng của **danh sách dự kiến**, không khẳng định đủ điều kiện xuất bán. `cattleCount` cũng là số cá thể đang chọn, không phải số cá thể đã bán.
Giới hạn 2 chữ số thập phân là quy ước tính/lưu số tiền nhất quán với Core hiện tại, không phải quy tắc thanh toán tiền mặt.

## Chỉnh sửa, cạnh tranh và gửi lại

Response Plan có `version` bắt đầu 0. Mỗi lệnh chỉnh sửa/hủy thành công tăng 1. Request sửa/hủy bắt buộc gửi `expectedVersion` lấy từ lần GET gần nhất.

PUT metadata:
```json
{"expectedVersion":0,"name":"Kế hoạch tháng 10","expectedSaleDate":"2026-10-01","selectionCriteria":null,"note":null}
```

PUT items:
```json
{"expectedVersion":1,"items":[]}
```

Danh sách rỗng bỏ chọn tất cả cá thể. Dòng bỏ chọn được đánh dấu nội bộ REMOVED, không xóa vật lý; thêm lại cùng cá thể giữ `sale_plan_items.id`. Response chỉ chứa dòng đang được chọn, theo thứ tự request. Có thể loại bỏ cá thể không còn hợp lệ bằng cách không gửi nó trong danh sách mới.

POST cancel:
```json
{"expectedVersion":2,"reason":"Hoãn kế hoạch do thay đổi nhu cầu"}
```

Kế hoạch CANCELLED chỉ đọc, không sửa/khôi phục trong 2A.1. Response lưu `cancelReason`, `cancelledBy`, `cancelledAt`.

- Cùng key + cùng body + cùng user/farm/method/path trả lại response gốc; không tăng version hay tạo audit lần nữa. Cùng key khác body trả 409.
- Response replay là snapshot gốc, không phải dữ liệu mới nhất. GET lại để cập nhật version và eligibility trước thao tác tiếp theo.
- Key mới + version cũ trả 409; UI tải lại rồi để người dùng đối chiếu, không tự ghi đè.
- Quyền được kiểm tra lại cả trước khi trả receipt cũ. Thu hồi membership thì replay cũng bị từ chối.
- Ghi metadata/items, audit và receipt cùng transaction. Lỗi bất cứ bước nào rollback toàn bộ.

## Lỗi và giao diện

| HTTP | code | Xử lý |
|---|---|---|
| 400 | INVALID_INPUT | Sửa dữ liệu/header; không tự retry |
| 401 | UNAUTHORIZED hoặc mã xác thực hiện có | Xác thực lại theo contract Auth |
| 403 | FORBIDDEN | Không có quyền owner hoặc farm/membership bị vô hiệu hóa |
| 404 | RESOURCE_NOT_FOUND | Kế hoạch/cá thể không tồn tại trong phạm vi cho phép |
| 409 | CONFLICT | Version cũ, kế hoạch đã hủy, cá thể không ACTIVE, key dùng sai body hoặc vi phạm ràng buộc |

Các thời điểm audit dùng Instant; ngày dự kiến dùng LocalDate. UI hiển thị “Doanh thu dự kiến”, không dùng “Doanh thu thực tế” hoặc “Lợi nhuận”. Không cộng tổng các kế hoạch thành báo cáo doanh thu: các kế hoạch có thể chọn trùng cá thể.

## CSDL và kiểm thử

V14 chỉ thêm `sale_plans` và `sale_plan_items`, khóa ngoại kép theo farm, unique cặp plan/cattle và chỉ mục. Không backfill/sửa `users.role`, không sửa V1–V13.
`SalePlanIntegrationTest` dùng schema `phase2a1_sales_verify`, Redis DB15; không chạy migration vào `public`.
2A.2 đã bổ sung trạng thái thực hiện và liên kết giao dịch bằng V15; contract tiếp nối ở `phase2a2-sale-transactions.md`.

## Bổ sung sau Phase 2A.2 — áp dụng cho API hiện tại

Phần này thay thế các giới hạn trạng thái/chỉnh sửa của mốc 2A.1 ở trên:

- Trạng thái kế hoạch: PLANNED, PARTIALLY_SOLD, COMPLETED, CANCELLED. Chỉ PLANNED/PARTIALLY_SOLD được sửa hoặc hủy. Hủy kế hoạch không hủy giao dịch đã xác nhận.
- Response dòng có thêm SOLD; request vẫn chỉ được gửi PLANNED/READY. Xác nhận bán đánh dấu SOLD trong tất cả kế hoạch đang mở chứa cá thể đó, kể cả không có liên kết tường minh từ giao dịch. Điều này không tạo thêm doanh thu.
- PUT items thay thế phần **chưa bán**, giữ nguyên các dòng SOLD. `items: []` bỏ chọn phần chưa bán; nếu chỉ còn các dòng SOLD thì kế hoạch COMPLETED. Giới hạn 200 tính cả dòng SOLD; không gửi lại dòng SOLD trong request. Không dựa vào thứ tự để phân biệt trạng thái, dùng id/preparationStatus.
- Estimate vẫn đánh giá toàn bộ các dòng đang chọn, không phải ước tính phần còn lại. Dòng SOLD làm phát sinh CATTLE_INELIGIBLE; COMPLETED thêm PLAN_COMPLETED. Tổng doanh thu dự kiến trả null khi có lý do không hợp lệ, không được dùng làm doanh thu thực tế.
- Các cập nhật do xác nhận bán tăng version kế hoạch. UI phải tải lại kế hoạch trước lệnh sửa tiếp theo.
