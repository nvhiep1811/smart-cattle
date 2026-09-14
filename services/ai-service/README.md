# SmartCattle AI service — Phase 1E.1

Service nội bộ hỗ trợ chẩn đoán sơ bộ bệnh ngoài da bằng hình ảnh, giới hạn nhãn LSD và HEALTHY. Kết quả không thay thế đánh giá của bác sĩ thú y.

## Trạng thái triển khai

Entrypoint `ai_service.main:app` của Docker và `ai_service.main:start` của CLI đã sử dụng factory `ai_service.application:create_app`. Các demo nhận dạng mõm bò và phân tích hành vi đã được bỏ. Chưa tích hợp artifact mô hình thật; ảnh hợp lệ không nhận kết quả giả mà trả `503 MODEL_NOT_READY`.

Core sẽ chịu trách nhiệm xác thực người dùng, phạm vi trang trại và lưu dữ liệu. Factory AI nhận trực tiếp file, không tải URL hoặc truy cập R2, database, LLM. Chưa hoàn thành tích hợp UC10 end-to-end.

## Kiểm tra cục bộ

Chạy từ thư mục `services/ai-service`, sử dụng môi trường `.venv` đã chuẩn bị:

```powershell
.venv/Scripts/python.exe -m unittest discover -s tests -v
.venv/Scripts/python.exe -m compileall -q src/ai_service tests
```

Checkpoint 2026-09-11: 36/36 tests đạt trên Windows Python3.12.10 và trong image Linux Python3.12.14. Build image và smoke qua Uvicorn thật đạt (hai health aliases, readiness503, auth401, upload PNG hợp lệ503 khi thiếu model, OpenAPI không còn demo). Test inference dùng backend tiêm từ test, không gọi mô hình hay dịch vụ ngoài. Cảnh báo Starlette về HTTPX vẫn còn; dependency không thay đổi.

Script `tests/container_smoke.py` chạy riêng, không nằm trong 36 unittest. Image kiểm chứng: `smartcattle-ai:phase1e1-verify-20260911`. Container kiểm thử dùng network none, chỉ mount thư mục tests read-only và tự xóa sau khi kết thúc; không thay thế container dev hiện tại.

## API và cấu hình

Xem [hợp đồng API và giới hạn](../../docs/api/phase1e-vision-foundation.md) để tra cứu route, `X-Service-Token`, biến môi trường, giới hạn upload/pixel/concurrency và schema kết quả. Token không có giá trị mặc định dùng được và phải quản lý ngoài repository.

Mặc định chỉ cho một POST đang xử lý trong mỗi process. Chưa triển khai hard timeout cho backend suy luận hoặc đánh giá tải. Không tăng concurrency trước khi kiểm chứng thread safety và bộ nhớ của adapter thật.

## Phần còn lại

- Review trực tiếp Task3 và chuyển entrypoint đã hoàn tất theo chấp thuận của người dùng; không có kết luận review độc lập từ subagent.
- Hard timeout, cancellation/shutdown khi backend đang treo và kiểm thử tải vẫn cần kiểm chứng trước sử dụng production.
- Tích hợp mô hình khi có artifact, thứ tự nhãn và preprocessing đã xác định; đánh giá chất lượng ở bước tiếp theo.
