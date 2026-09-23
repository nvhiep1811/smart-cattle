# Phase 2A.3 — Kết thúc nuôi không qua xuất bán

API thuộc `domain/sales/CattleExit*`, dùng bảng `cattle_exit_records` đã có trong V15. Không chỉnh sửa migration cũ, không tạo doanh thu hay bản ghi bán.
Contract máy đọc: `openapi-cattle-exits-v1.yaml`.

## Contract

Base `/api/v1`; Bearer token và `X-Farm-Id` bắt buộc. Chỉ FARM_OWNER có membership hoạt động trong farm hoạt động được ghi và đọc. Quyền được kiểm tra lại khi replay; không dùng role legacy trong users.

| Method | Path | Kết quả |
|---|---|---|
| POST | /cattle-exits | 201, xác nhận kết thúc một cá thể; bắt buộc Idempotency-Key 1–128 ký tự |
| GET | /cattle-exits/{id} | 200, chi tiết trong phạm vi farm |
| GET | /cattle-exits?page=0&size=20 | 200, danh sách theo exitedAt giảm dần/id; page >=0, size 1–50 |

```json
{
  "cattleId": "11111111-1111-4111-8111-111111111111",
  "exitType": "DEATH",
  "exitedAt": "2026-09-01T10:00:00",
  "reason": "Lý do kết thúc nuôi đã được ghi nhận",
  "note": null
}
```

`exitType` là nhãn nguyên nhân không rỗng, tối đa 40 ký tự, chưa áp đặt danh mục enum bệnh/nguyên nhân; DEATH chỉ là ví dụ. `reason` bắt buộc không rỗng, tối đa 2000 ký tự; `note` tùy chọn tối đa 2000. Chuỗi được trim khi lưu. Không nhận field ngoài contract (ví dụ status, confirmedBy).

Response `ApiResponse` (code/message/data). Một bản ghi có id, farmId, cattleId, exitType, exitedAt, reason, note, confirmedBy, createdAt. List trả `data.items` và `data.page` với page/size/totalElements/totalPages. UUID người xác nhận lấy từ phiên đăng nhập; createdAt là Instant UTC.

## Ngày nghiệp vụ và tính nguyên tử

- exitedAt là LocalDateTime theo múi giờ nghiệp vụ cấu hình (mặc định Asia/Ho_Chi_Minh), không UTC offset, tối đa microsecond. Cho nhập muộn nhưng không tương lai/trước ngày nhập hoặc trước khoảng đợt nuôi hiện tại đã biết.
- Dùng cùng policy chronology với xuất bán: có hoạt động cá thể đã ghi nhận sau thời điểm kết thúc thì từ chối (cân, điều chuyển, sức khỏe, chăm sóc cá thể, tiêm, thời gian dùng thuốc). Không tự xóa lịch sử hoặc dựng lịch sử trước cutover.
- Lịch dự kiến không phải hoạt động thực tế; chi phí nhập sau không tự chứng minh bò còn nuôi. Quy tắc và giới hạn giống contract UC14.
- Trong cùng transaction và khóa farm: kiểm tra ACTIVE/không xóa/đúng farm/chưa có terminal record; tạo exit; đóng khoảng đợt nuôi tại exitedAt; cập nhật EXITED; ghi cattle audit, operations audit và idempotency receipt. Lỗi bất kỳ bước nào rollback tất cả.
- Kế hoạch xuất bán giữ nguyên dòng/trạng thái/version; GET tính eligibility từ cattle hiện tại nên dòng EXITED không còn hợp lệ, tổng doanh thu dự kiến null kèm CATTLE_INELIGIBLE. Không đánh dấu SOLD hoặc tự hoàn thành kế hoạch. Owner có thể loại dòng hoặc hủy kế hoạch.
- Hồ sơ và lịch sử được giữ lại; không tự hủy các lịch chung của chuồng/đàn. Luồng ghi nhận mới cho cá thể EXITED bị kiểm tra trạng thái từ chối.

## Xác nhận và retry

UI phải cho người dùng xem thông tin, cảnh báo không hoàn tác và chủ động xác nhận trước POST. API này là lệnh xác nhận trực tiếp, **không có server preview token** như UC14; kiểm tra lại toàn bộ điều kiện tại thời điểm POST. Không xếp hàng ngoại tuyến trong lát cắt hiện tại.

Cùng key/body/user/farm/route/method trả snapshot gốc (201), không tạo bản ghi thứ hai. Cùng key với body khác trả 409; key mới cho cá thể đã kết thúc cũng trả 409. Nếu mất response, retry cùng key/body trước khi tạo thao tác mới.

400 INVALID_INPUT: input/header/page không hợp lệ; 401: xác thực theo Auth; 403 FORBIDDEN: quyền/farm không hợp lệ; 404 RESOURCE_NOT_FOUND: bản ghi/cá thể không nằm trong phạm vi; 409 CONFLICT: trạng thái terminal, lịch sử mâu thuẫn, key trùng khác nội dung hoặc vi phạm toàn vẹn. Khi xung đột, tải lại để người dùng đối chiếu, không tự sửa thời điểm.

## Ngoài phạm vi

Chưa có sửa/xóa/đảo ngược exit, xuất hàng loạt, định giá tổn thất, kế toán, chuyển quyền sở hữu liên trang trại hay quy trình thú y. Bản ghi kết thúc nuôi không phải kết luận chuyên môn về nguyên nhân bệnh.

Kiểm thử: `CattleExitIntegrationTest`, schema `phase2a3_exit_verify`, Redis DB15; không chạy migration vào public. Bằng chứng chạy test được ghi tại checkpoint 2A.3.
