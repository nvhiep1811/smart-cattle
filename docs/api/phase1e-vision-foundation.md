# Phase 1E.1 — Vision foundation checkpoint

> **Cập nhật 06/10/2026:** Contract runtime thêm `inputAssessment` (ACCEPTED hoặc NOT_CHECKED) bên cạnh assessment chất lượng. [Gate đối tượng](vision-input-scope-gate-handoff.md) là pipeline ONNX riêng, mặc định OFF; chưa có model gate nghiệm thu. Các mô tả foundation bên dưới không phải bằng chứng ENFORCE đang hoạt động.

> **Cập nhật 2026-09-23:** Vision Service hiện có backend ONNX `smartcattle_skin_1.0.0.onnx` và metadata đi kèm; `vision_service.main:app` nạp model qua `create_default_backend`. Các mô tả “chưa có backend/model” bên dưới là checkpoint lịch sử của giai đoạn foundation và được thay thế bởi trạng thái hiện tại này. Việc gọi xuyên suốt Core → Vision Service → lưu lịch sử → giao diện vẫn cần smoke test tích hợp.

Entrypoint `vision_service.main:app` đã sử dụng `vision_service.application:create_app`; các demo ngoài phạm vi đã bị loại bỏ. Bản source này đã qua build image và smoke Uvicorn trong container kiểm thử riêng. Không suy ra container triển khai hiện có đã được thay image hoặc cập nhật cấu hình tương ứng.

## Đã triển khai trong factory

| Route | Hành vi |
| --- | --- |
| GET /health, /api/v1/ai/health | 200, status UP: process phục vụ được request, không tuyên bố model sẵn sàng |
| GET /api/v1/ai/ready | 200 khi model đã nạp và service token được cấu hình; nếu không, trả 503 `MODEL_NOT_READY` hoặc `SERVICE_NOT_CONFIGURED` |
| POST /api/v1/ai/diagnose | Yêu cầu service token và một ảnh hợp lệ; khi model sẵn sàng, trả kết quả theo schema `DiagnosisResponse` |

Core là bên gọi route nội bộ này; browser/mobile không gọi trực tiếp. AI không lấy URL ngoài, không truy cập R2, CSDL hoặc LLM. Core xác thực người dùng, kiểm tra quyền/farm/cattle và quản lý lưu trữ/lịch sử chẩn đoán.

## Cấu hình máy chủ

| Biến | Mặc định | Ý nghĩa |
| --- | --- | --- |
| AI_SERVICE_TOKEN | Rỗng | Rỗng thì đóng endpoint POST với 503 SERVICE_NOT_CONFIGURED; không in giá trị token vào tài liệu/log |
| AI_MAX_FILE_BYTES | 10485760 | 10 MiB/file, inclusive |
| AI_MAX_REQUEST_BYTES | 11534336 | 11 MiB/toàn multipart request, inclusive |
| AI_MAX_IMAGE_PIXELS | 20000000 | Giới hạn width × height trước full decode |
| AI_MAX_INFLIGHT_REQUESTS | 1 (Compose đặt 2) | Số POST đang xử lý tối đa trong mỗi process; hợp lệ từ 1 đến 16. Đặt bằng số vCPU và không thấp hơn `app.ai.max-concurrent-calls` của Core (mặc định 2) |
| AI_BODY_RECEIVE_TIMEOUT_SECONDS | 10 | Deadline tổng nhận body POST; hữu hạn, lớn hơn 0 và không quá 120 giây; không tính suy luận/gửi response |
| AI_MODEL_PATH | `src/vision_service/models/smartcattle_skin_1.0.0.onnx` | Đường dẫn artifact ONNX; có thể ghi đè theo môi trường |
| AI_MODEL_METADATA_PATH | `src/vision_service/models/smartcattle_skin_1.0.0.json` | Metadata lớp, tiền xử lý và ngưỡng quyết định |
| AI_DISABLE_MODEL | `false` | Đặt `true` để tắt backend; readiness khi đó trả 503 |
| AI_ONNX_THREADS | `1` | Số luồng intra-op của ONNX Runtime |

Token là chuỗi ASCII không có whitespace đầu/cuối, so sánh constant-time. Mọi POST trong sub-app AI yêu cầu duy nhất một header `X-Service-Token`; thiếu/sai/lặp header trả401 trước khi đọc body. Quy tắc không phụ thuộc path hoặc mount prefix/root_path; GET health/readiness không yêu cầu token. Các giới hạn phải dương, file limit không vượt request limit. Secret phải được quản lý ngoài repo; chưa có tính năng rotation hoặc mTLS trong foundation này.

Body cap đếm từng ASGI chunk, không tin riêng Content-Length. Content-Length sai cú pháp trả400, khai vượt giới hạn trả413 ngay; khai thấp hoặc bỏ header vẫn không vượt được bộ đếm byte. Sau xác thực, admission guard giới hạn số POST đang xử lý từ lúc đọc body đến khi trả kết quả; hết slot trả503 SERVICE_BUSY, không tạo hàng đợi chờ. Giới hạn áp dụng riêng từng process, không phải quota phân tán hoặc bằng chứng về mức RAM tối đa. Chưa kiểm thử tải hoặc triển khai hard timeout cho inference. Giữ mặc định một request cho đến khi adapter mô hình được kiểm chứng về thread safety và tài nguyên.

## Ảnh và lỗi

Body POST đã xác thực không hoàn tất trong deadline trả `408 REQUEST_TIMEOUT` với `data: null`, không chạy model và giải phóng admission slot. Deadline không reset theo từng chunk. Core gửi body hoàn chỉnh và giữ timeout riêng; `408` là phản hồi của service nội bộ, không thêm yêu cầu mobile/browser gọi trực tiếp Vision.

Chỉ một field file tên `file`; trường thừa hoặc file thứ hai bị từ chối422. Chấp nhận JPEG/PNG một frame, nội dung giải mã khớp MIME. Reject ảnh rỗng/hỏng400, loại không hỗ trợ hoặc MIME mismatch415, quá byte/pixel413, alpha/transparency hoặc nhiều frame400. EXIF orientation được áp dụng, chuyển RGB và bỏ metadata. ONNX backend hiện resize cạnh ngắn lên 256, center-crop 224×224 và chuẩn hóa ImageNet theo metadata model.

Lỗi có envelope `code`, `message`, `data: null`. Không trả nhãn/confidence giả cho ảnh hợp lệ; không suy diễn ảnh là da bò chỉ vì decode được. Metadata ảnh, filename và token không được đưa vào nội dung lỗi đầu vào.

## Hợp đồng inference trong factory

Backend được tạo một lần khi app bắt đầu lifespan và được đóng khi lifespan kết thúc. Khởi tạo, suy luận và đóng backend chạy qua thread pool. Ảnh RGB truyền vào backend được đóng sau suy luận kể cả khi lỗi; backend không được giữ ảnh này để sử dụng sau khi trả về. Entrypoint hiện nạp ONNX backend mặc định; nếu thiếu artifact hoặc khởi tạo thất bại, readiness vẫn không sẵn sàng. Test double chỉ được truyền qua `backend_factory`, không có biến môi trường bật kết quả giả.

Backend trả `predicted_label`, `confidence`, `model_version`, cùng optional internal `quality_metrics`; runtime kiểm tra schema nghiêm ngặt, không đưa internal field ra public ngoài `assessment.quality_metrics`. Nhãn ngoài LSD/HEALTHY, confidence ngoài 0–100 hoặc không hữu hạn, phiên bản rỗng, trường thiếu/thừa đều bị từ chối với500 INFERENCE_FAILED. Lỗi backend cũng trả mã này, không đưa exception hoặc đường dẫn nội bộ ra response.

Response thành công có `code: SUCCESS`, `message` và `data` gồm:

| Trường trong data | Ý nghĩa |
| --- | --- |
| predicted_label | LSD hoặc HEALTHY |
| confidence | Điểm tin cậy 0–100 do backend cung cấp; không mặc nhiên là xác suất lâm sàng đã hiệu chuẩn |
| model_version | Phiên bản backend/mô hình, bắt buộc không rỗng |
| disease_name | Tên diễn giải nhãn; HEALTHY được ghi là Healthy image label |
| description | Diễn giải cố định theo nhãn, không tự tạo mô tả tổn thương |
| is_healthy | true khi nhãn là HEALTHY; không khẳng định cá thể hoàn toàn khỏe mạnh |
| processing_time_ms | Thời gian decode, suy luận và xử lý kết quả nội bộ; không bao gồm upload hoặc toàn bộ độ trễ Core/mobile |
| disclaimer | Giới hạn hỗ trợ sơ bộ, không phải chẩn đoán lâm sàng hoặc khuyến nghị điều trị |
| assessment | Operational warning snapshot; public field thứ chín. NEEDS_REVIEW không đổi label/confidence. Policy thiếu/sai identity không trả NO_WARNING. |

Ngày 05/10/2026: xem [bàn giao UC10](diagnosis-assessment-image-access-handoff.md) và [policy candidate](../ai/diagnosis-assessment-policy-v1.md). Dùng Pillow/NumPy đo crop hiện có, không thêm OpenCV/OOD detector hay thay pipeline/model. Triển khai Core tương thích trước AI.

Readiness trả503 MODEL_NOT_READY khi chưa có backend hoặc khởi tạo thất bại. Khi có backend nhưng chưa cấu hình token, readiness trả503 SERVICE_NOT_CONFIGURED; chỉ khi cả hai sẵn sàng mới trả200. Khởi tạo thất bại không làm liveness tự chuyển thành thất bại.

## Kiểm thử hiện tại và phần còn lại

Chạy tại `services/vision-service`: `.venv/Scripts/python.exe -m unittest discover -s tests -v`.

Checkpoint Task2: 26 tests pass (health/readiness, auth, multipart/file limits, raw ASGI chunks, decode/pixel/alpha/animation/orientation, OpenAPI auth/multipart, mount prefix và multipart thật đúng/vượt ngưỡng). Reviewer phát hiện bypass khi mount prefix; đã tái hiện 4 failures trước sửa, sau đó bảo vệ toàn bộ POST thay vì so sánh path. Có cảnh báo Starlette deprecation về HTTPX; chưa thay lockfile/dependency để xử lý cảnh báo này. Không gọi dịch vụ ngoài hoặc dùng mô hình thật trong test.

Checkpoint Task3 ngày 2026-09-11: đã bổ sung port/lifespan, output validation, admission guard, cleanup ảnh và OpenAPI success/error schema. Test entrypoint đã tái hiện RED (readiness404), sau khi chuyển main toàn bộ36tests đạt trên Windows và trong image Linux. Compileall và diff whitespace check trong phạm vi sửa đạt. Build image `smartcattle-vision:phase1e1-verify-20260911` thành công; smoke qua Uvicorn thật xác nhận health200, readiness503 MODEL_NOT_READY, thiếu token401, multipart PNG hợp lệ503 MODEL_NOT_READY và không còn route demo. Container kiểm thử không có mạng ngoài, chỉ mount tests read-only và tự xóa; không dùng secret thật hoặc volume dữ liệu.

Người dùng đã chấp thuận review trực tiếp thay lượt subagent bị giới hạn sử dụng. Review trực tiếp bao phủ boundary/auth, schema/error, lifecycle, admission và entrypoint; không ghi nhận đây là review độc lập. Foundation đã qua các kiểm tra nêu trên. Hard timeout, cancellation/shutdown khi backend treo và kiểm thử tải chưa được xác nhận. Model metadata hiện lưu metric validation/test, nhưng cần đối chiếu với báo cáo đánh giá và cách tách dữ liệu trước khi dùng làm kết luận học thuật. Tích hợp end-to-end Core → ONNX → lưu lịch sử → Web/Mobile và tải đồng thời vẫn là các gate riêng; không dùng kiểm thử nội bộ Vision Service để tuyên bố UC10 hoặc toàn bộ Phase 2 hoàn tất.
