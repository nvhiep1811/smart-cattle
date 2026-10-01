# SmartCattle AI service — Phase 1E.2

Service nội bộ hỗ trợ chẩn đoán sơ bộ bệnh ngoài da bằng hình ảnh, giới hạn nhãn LSD và HEALTHY. Kết quả không thay thế đánh giá của bác sĩ thú y.

## Trạng thái triển khai

Entrypoint `ai_service.main:app` của Docker và `ai_service.main:start` của CLI đã tích hợp đầy đủ backend suy luận `OnnxInferenceBackend` qua `create_default_backend` nạp mô hình thật:
- Artifact: `smartcattle_skin_1.0.0.onnx` (16MB) và metadata `smartcattle_skin_1.0.0.json`.
- Tiền xử lý: Resize shorter edge 256 + Center Crop 224x224 + ImageNet normalization thuần Pillow + NumPy (siêu nhẹ, không bloat PyTorch runtime).
- Phân loại: Ngưỡng quyết định `lsd_probability_threshold = 0.47` tối ưu từ validation.
- An toàn: Khi thiếu model hoặc chưa cấu hình token, `/api/v1/ai/ready` từ chối an toàn (503). Khi cấu hình đầy đủ, trả `200 READY` và chẩn đoán trả về kết quả chuẩn schema `DiagnosisResponse`.
- Khi nạp model, tensor float32 và metadata phải khớp ba kênh, crop/size và hai nhãn `HEALTHY` (0), `LSD` (1). Metadata sai hoặc model không tương thích không được xem là sẵn sàng. Logits sai shape hoặc chứa NaN/Infinity trả `500 INFERENCE_FAILED`, không chuyển thành kết quả có confidence 100%.
- `AI_MAX_IMAGE_PIXELS` giới hạn cả ảnh nguồn và ảnh trung gian sau resize (mặc định 20 triệu pixel). Ảnh quá hẹp/dài có thể trả `413 IMAGE_TOO_LARGE` dù file nhỏ; ảnh bình thường vẫn dùng đúng transform đã huấn luyện.

Core sẽ chịu trách nhiệm xác thực người dùng, phạm vi trang trại và lưu dữ liệu. Factory AI nhận trực tiếp file, không tải URL hoặc truy cập R2, database, LLM.

## Kiểm tra cục bộ

Chạy từ thư mục `services/ai-service`, sử dụng môi trường `.venv` đã chuẩn bị:

```powershell
.venv/Scripts/python.exe -m unittest discover -s tests -v
.venv/Scripts/python.exe -m compileall -q src/ai_service tests
.venv/Scripts/python.exe tests/container_smoke.py
```

Checkpoint 2026-09-20: **44/44 tests đạt** trên Windows Python 3.12.10. Container smoke qua Uvicorn thật đạt 100% (health, readiness 200 khi có token, auth 401, live multipart diagnose 200 SUCCESS với nhãn thực tế, OpenAPI không còn demo routes).

Rà soát 2026-09-30: **51 tests đạt** với model ONNX đóng gói, fake-session fail-closed, metadata class mapping mâu thuẫn bị chặn khỏi readiness và kiểm tra tensor ảnh bình thường. Test ảnh cực hẹp dùng mock để chặn cấp phát lớn; không tạo allocation hàng GB. Test tham chiếu tensor hiện dùng ảnh đồng màu, kiểm tra shape/normalization; mở rộng gradient portrait/landscape để khóa chặt crop/interpolation là cải tiến coverage còn lại. Đây không thay thế test tải hoặc kiểm chứng qua UI/container triển khai.

## API và cấu hình

Xem [hợp đồng API và giới hạn](../../docs/api/phase1e-vision-foundation.md) để tra cứu route, `X-Service-Token`, biến môi trường, giới hạn upload/pixel/concurrency và schema kết quả.

Biến môi trường mô hình:
- `AI_MODEL_PATH`: Đường dẫn file `.onnx` (mặc định: `src/ai_service/models/smartcattle_skin_1.0.0.onnx`).
- `AI_MODEL_METADATA_PATH`: Đường dẫn file `.json` (mặc định: `src/ai_service/models/smartcattle_skin_1.0.0.json`).
- `AI_DISABLE_MODEL`: Đặt `true` nếu muốn vô hiệu hóa mô hình tạm thời (readiness sẽ trả `503 MODEL_NOT_READY`).
- `AI_ONNX_THREADS`: Số luồng CPU cho intra-op ONNX (mặc định: 1).
