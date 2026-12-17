# SmartCattle Vision Service

Service nội bộ hỗ trợ chẩn đoán sơ bộ bệnh ngoài da bằng hình ảnh, giới hạn nhãn LSD và HEALTHY. Kết quả không thay thế đánh giá của bác sĩ thú y.

Metadata/policy JSON trong `src/vision_service/models` được ràng buộc SHA-256 theo byte.
Không format lại hoặc đổi line ending sau khi xuất artifact. `.gitattributes` giữ nguyên
byte khi checkout trên Windows/Linux; không sửa hash trong policy chỉ để bỏ qua lỗi lệch artifact.

## Trạng thái triển khai

Entrypoint `vision_service.main:app` của Docker và `vision_service.main:start` của CLI đã tích hợp đầy đủ backend suy luận `OnnxInferenceBackend` qua `create_default_backend` nạp mô hình thật:
- Khi không chỉ định phiên bản, loader dùng bộ `smartcattle_skin_1.0.0.onnx`, `smartcattle_skin_1.0.0.json` và `smartcattle_skin_1.0.0.release.json`.
- Tiền xử lý: Resize shorter edge 256 + Center Crop 224x224 + ImageNet normalization thuần Pillow + NumPy (siêu nhẹ, không bloat PyTorch runtime).
- Phân loại: đọc `lsd_probability_threshold` từ metadata của từng phiên bản (1.0.0: 0,47; 1.1.0: xấp xỉ 0,579). Không dùng ngưỡng của bản khác.
- An toàn: Khi thiếu model hoặc chưa cấu hình token, `/api/v1/ai/ready` từ chối an toàn (503). Khi cấu hình đầy đủ, trả `200 READY` và chẩn đoán trả về kết quả chuẩn schema `DiagnosisResponse`.
- Khi nạp model, tensor float32 và metadata phải khớp ba kênh, crop/size và hai nhãn `HEALTHY` (0), `LSD` (1). Metadata sai hoặc model không tương thích không được xem là sẵn sàng. Logits sai shape hoặc chứa NaN/Infinity trả `500 INFERENCE_FAILED`, không chuyển thành kết quả có confidence 100%.
- Trước khi tạo ONNX session, loader xác minh SHA-256 của **cả weights và metadata bytes** với release manifest. Thiếu/sai manifest hoặc trộn hai release làm backend unavailable; không dùng threshold cũ thay thế. Session nhận chính weights bytes đã xác minh.
- `AI_MAX_IMAGE_PIXELS` giới hạn cả ảnh nguồn và ảnh trung gian sau resize (mặc định 20 triệu pixel). Ảnh quá hẹp/dài có thể trả `413 IMAGE_TOO_LARGE` dù file nhỏ; ảnh bình thường vẫn dùng đúng transform đã huấn luyện.

Core sẽ chịu trách nhiệm xác thực người dùng, phạm vi trang trại và lưu dữ liệu. Factory AI nhận trực tiếp file, không tải URL hoặc truy cập R2, database, LLM.

### Deadline nhận ảnh nội bộ

`AI_BODY_RECEIVE_TIMEOUT_SECONDS` giới hạn tổng thời gian nhận body POST sau khi xác thực service token và cấp slot (mặc định 10 giây; phải hữu hạn, lớn hơn 0 và không quá 120 giây). Deadline không được gia hạn theo từng chunk và không bao gồm phân tích ảnh, suy luận hoặc gửi response. Body không hoàn tất đúng hạn trả `408 REQUEST_TIMEOUT`, không gọi model và giải phóng slot. Disconnect/cancellation cũng giải phóng slot; GET health/readiness không dùng slot này. Core vẫn áp dụng timeout riêng cho toàn lời gọi Vision; không tăng timeout Core hoặc thay đổi model để xử lý upload dang dở.

Đây là tăng cường giới hạn tài nguyên cho caller nội bộ đã có token, không phải bằng chứng có lỗ hổng từ Internet. Không công khai cổng Vision trong production và không chia sẻ service token cho mobile/browser. Xem [Python asyncio timeout](https://docs.python.org/3.12/library/asyncio-task.html#timeouts) về phạm vi hủy tác vụ.

## Kiểm tra cục bộ

Chạy từ thư mục `services/vision-service`. Runtime dùng FastAPI base, Uvicorn
(HTTP qua h11); watchfiles chỉ thuộc group `dev` để tăng tốc `--reload`, không thuộc
dependency production. Khi không cài group dev, Uvicorn vẫn reload file Python bằng polling.
Không dùng FastAPI CLI/cloud,
`pydantic-settings`, Torch/TorchVision hay HTTP client cho kiểm thử.
`Settings` hiện đọc biến môi trường bằng dataclass và `os.environ`.
Group `test` cài thêm httpx, ImageHash và scikit-learn cho AI tests/smoke và
offline ML tooling; NumPy/Pillow/ONNX Runtime đã thuộc runtime.

```powershell
uv sync --locked --no-dev --group test --no-editable
uv run --locked --no-dev --group test --no-editable python -m unittest discover -s tests -v
uv run --locked --no-dev --group test --no-editable python -m unittest discover -s ../../tools/ci/vision_tests -v
uv run --locked --no-dev --group test --no-editable python ../../tools/ml/run_tests.py
uv run --locked --no-dev --group test --no-editable python ../../tools/ci/vision_smoke.py
uv run --locked --no-dev --group test --no-editable python -m compileall -q src/vision_service tests ../../tools/ci/vision_tests
uv build --no-sources
```

Giữ `--no-editable` ở cả `sync` và `run` để regression gate kiểm tra wheel
đã cài, không vô tình chuyển lại sang import source checkout. Offline ML gate
chỉ audit/kiểm thử dữ liệu và notebook; không chạy training hay tải dataset/model.

Kiểm tra runtime lean (không cài group test):

```powershell
uv sync --locked --no-dev --no-editable
uv run --locked --no-dev --no-editable python tests/container_smoke.py
```

Smoke này dùng HTTP client trong Python stdlib, port loopback tạm và token giả;
luôn dừng Uvicorn con. Có thể bind-mount riêng file smoke vào image rồi chạy
`python /ci-tools/container_smoke.py` với network ngoài bị tắt, không cần cài
httpx vào image. `tools/ci/vision_smoke.py` cũng dùng stdlib và chạy được trực tiếp
qua bind mount `/ci-tools` trong image lean; Docker gate giữ nguyên smoke này.

## Wheel runtime và Compose

Image production chỉ copy `.venv` từ builder; code và cả hai model ONNX nằm
trong wheel non-editable, không có bản sao source `/app/src` thứ hai và không
đặt `PYTHONPATH`. Symlink `/app/src/vision_service/models` trỏ tới model trong
`/app/.venv/lib/python3.12/site-packages/vision_service/models` để giữ nguyên đường
dẫn mặc định của Compose và candidate override. Bind mount model-only của prod
và scope artifact `/app/scope-candidate` giữ nguyên, không đổi model/policy.

`UVICORN_APP_DIR=/app/src` giữ khả năng dùng source mount của Compose dev:
khi có package source thật ở đó, Uvicorn dùng source và `--reload`/watchfiles;
khi chỉ có thư mục model compatibility, Python dùng regular package trong wheel.
Kiểm chứng ngày 25/10/2026: Linux image build thành công; smoke ONNX thực tế
đạt với đường dẫn model mặc định và candidate mount read-only. Source bind-mount
dev cũng đã kiểm chứng WatchFiles reload thực tế trên fixture riêng. Đây là
kiểm chứng image/mount tương ứng, không phải triển khai lại toàn bộ Compose.
Xem [biên bản cleanup và kiểm chứng](../../docs/architecture/2026-10-25-codebase-cleanup.md).

Checkpoint 2026-09-20: **44/44 tests đạt** trên Windows Python 3.12.10. Container smoke qua Uvicorn thật đạt 100% (health, readiness 200 khi có token, auth 401, live multipart diagnose 200 SUCCESS với nhãn thực tế, OpenAPI không còn demo routes).

Rà soát 2026-09-30: **51 tests đạt** với model ONNX đóng gói, fake-session fail-closed, metadata class mapping mâu thuẫn bị chặn khỏi readiness và kiểm tra tensor ảnh bình thường. Test ảnh cực hẹp dùng mock để chặn cấp phát lớn; không tạo allocation hàng GB. Test tham chiếu tensor hiện dùng ảnh đồng màu, kiểm tra shape/normalization; mở rộng gradient portrait/landscape để khóa chặt crop/interpolation là cải tiến coverage còn lại. Đây không thay thế test tải hoặc kiểm chứng qua UI/container triển khai.

## API và cấu hình

Xem [hợp đồng API và giới hạn](../../docs/api/phase1e-vision-foundation.md) để tra cứu route, `X-Service-Token`, biến môi trường, giới hạn upload/pixel/concurrency và schema kết quả.

### Chọn và kiểm tra phiên bản mô hình

| Nguồn cấu hình | Phiên bản |
| --- | --- |
| Loader không có đường dẫn tùy chỉnh; Compose dev/prod không ghi đè đường dẫn | 1.0.0 |
| [Mẫu staging/prod](../../infrastructure/docker/.env.prod.example) và [Compose candidate](../../infrastructure/docker/docker-compose.ai-candidate.yml) | Chọn rõ 1.1.0 |
| [Release smoke](../../tools/ci/vision_smoke.py) | Kiểm tra 1.1.0 cùng bộ lọc phạm vi ảnh |

Mẫu cấu hình không chứng minh phiên bản đang chạy. Kiểm tra log khởi động
`Initialized ONNX inference backend` hoặc trường `model_version` trong kết quả
suy luận thành công. Endpoint readiness chỉ cho biết dịch vụ sẵn sàng.
Khi quay lại bản trước, chọn lại **cả bộ** weights, metadata và manifest cùng
phiên bản, khởi động lại dịch vụ rồi kiểm tra log và chạy lại smoke tương ứng.

Biến môi trường mô hình:
- `AI_MODEL_PATH`: Đường dẫn file `.onnx` (mặc định nằm trong package đã cài: `vision_service/models/smartcattle_skin_1.0.0.onnx`; Compose giữ `/app/src/vision_service/models/smartcattle_skin_1.0.0.onnx`).
- `AI_MODEL_METADATA_PATH`: Đường dẫn file `.json` tương ứng (mặc định nằm trong package đã cài: `vision_service/models/smartcattle_skin_1.0.0.json`; Compose giữ `/app/src/vision_service/models/smartcattle_skin_1.0.0.json`).
- Hai đường dẫn trên phải cùng được chỉ định hoặc cùng bỏ trống; không tự lấy metadata/weights v1 để bù một nửa cấu hình. Cùng bỏ trống vẫn chọn v1, không tự nâng candidate.
- `AI_MODEL_RELEASE_MANIFEST_PATH`: Tùy chọn đường dẫn release manifest riêng, chỉ dùng cùng cặp đường dẫn explicit trên. Nếu bỏ trống, loader lấy companion bằng `metadata_path.with_suffix('.release.json')`. Manifest explicit thiếu/sai không fallback sang companion khác. Compose hiện không forward biến mới này; với mount hiện có, đặt companion cạnh metadata hoặc tự cấu hình environment container qua cơ chế triển khai của bạn.
- `AI_DISABLE_MODEL`: Đặt `true` nếu muốn vô hiệu hóa mô hình tạm thời (readiness sẽ trả `503 MODEL_NOT_READY`).
- `AI_ONNX_THREADS`: Số luồng CPU cho intra-op ONNX (mặc định: 1).

Xem [bàn giao release classifier và migration](../../docs/ai/classifier-release-manifest.md)
cho schema, SHA-256 bundled, custom release và rollback. Không sửa metadata,
assessment policy hoặc weights cũ để thêm hash; manifest là artifact riêng.

Unittest tập trung cho loader, không khởi động ASGI/TestClient (từ `services/vision-service`,
dùng virtualenv đã có, không cần sync/cài thêm):

```powershell
$env:PYTHONPATH = "$PWD\src;$PWD\tests"
& .\.venv\Scripts\python.exe -B -m unittest test_model_release -v
```

Nếu đang ở linked worktree không có `.venv`, dùng interpreter của checkout chính
nhưng vẫn trỏ `PYTHONPATH` tới `src` và `tests` của worktree đang kiểm thử.
