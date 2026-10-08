# Vision Input Scope Gate — bàn giao source

**Checkpoint mới nhất:** [recovery EfficientNet-B0 candidate và kiểm chứng runtime](../ai/vision-scope-recovery-runtime-candidate-20261008.md).
Đã train/export, kiểm ONNX thật và luồng authenticated Core/Gateway trên dev.
Candidate được duyệt opt-in dev, **chưa nghiệm thu production** vì còn thiếu
holdout độc lập. MODEL_PENDING bên dưới hiểu là model production được
nghiệm thu còn thiếu, không phải chưa có candidate. Server chỉ OFF/ENFORCE;
quan sát offline không phải `AI_INPUT_GATE_MODE=OBSERVE`.

## Phạm vi và trạng thái

Gate local ONNX kiểm tra ảnh thuộc phạm vi bò/da bò **trước** model bệnh.
Đây không phải chẩn đoán lâm sàng hoặc bộ lọc tuyệt đối. Không thay model bệnh,
threshold phân lớp LSD hoặc policy warning chất lượng hiện có.

Source, fixtures và config được triển khai; xem [bằng chứng kiểm thử](../ai/vision-input-scope-gate-evaluation.md).
**MODEL_PENDING ở mức production; ENFORCE đã kiểm chứng trên model thật trong dev opt-in.**
Compose cơ sở vẫn OFF; không gọi bộ lọc đang hoạt động trên mọi môi trường.

## FE và contract

Phạm vi đã duyệt là **ảnh bò thật hoặc da bò**. Da người/chó/heo, động vật khác,
tranh/hoạt họa/render, đồ vật hoặc phong cảnh không có bò thuộc nhóm ngoài phạm vi.
Bò có người/vật ở nền vẫn hợp lệ nếu đối tượng bò rõ ràng. Cận da chưa xác định
chắc loài cần thông báo chụp lại, không trả một kết quả bệnh suy đoán.
Đây là chính sách mục tiêu, không phải cam kết model hiện đã lọc đúng mọi trường hợp.
Production vẫn MODEL_PENDING; khi OFF, NOT_CHECKED không chứng minh đối tượng là bò.

Thành công preview/save/history trả thêm `result.inputAssessment`:

```json
{"status":"ACCEPTED","gateModelVersion":"scope-v1","gatePolicyVersion":"scope-policy-v1"}
```

OFF hoặc lịch sử/upstream cũ:

```json
{"status":"NOT_CHECKED","gateModelVersion":null,"gatePolicyVersion":null}
```

ACCEPTED không khẳng định bò khỏe hoặc confidence chính xác. NEEDS_REVIEW của
`assessment` vẫn là cảnh báo mềm; giữ Save nếu `canSave=true`. Snapshot không
được đánh giá lại khi replay/lưu/đọc lịch sử, kể cả khi đổi gate/policy.

- HTTP422 `IMAGE_OUT_OF_SCOPE`: ảnh ngoài phạm vi được hỗ trợ.
- HTTP422 `IMAGE_SCOPE_UNCERTAIN`: chưa xác nhận được đối tượng; đề nghị chụp lại rõ hơn.
- Cả hai có envelope `code/message/data:null`, không result/label/confidence/preview/R2 upload.
- Rejection đã xác minh không tăng used, giải phóng reservation một lần; retry
  cùng Idempotency-Key trả cùng lỗi, không dispatch. Sau khi thay ảnh phải dùng key mới.
- Timeout/body không xác minh được giữ UNKNOWN/reservation; replay409 theo ledger hiện có.
- Thiếu/hỏng gate khi ENFORCE: readiness503 INPUT_GATE_NOT_READY; không bypass sang model bệnh.
- Core require=true từ chối fresh NOT_CHECKED bằng lỗi dịch vụ; không áp gate hồi tố lên replay/history.

Token, farm membership và giới hạn body vẫn bắt buộc. Request không được chọn mode,
threshold, model hay policy. FE không được tự coi NOT_CHECKED là đã kiểm đối tượng.

## Cấu hình và rollout

`.env.example` và Compose dev/prod có mapping explicit:
`AI_INPUT_GATE_MODE=OFF`, ba `AI_SCOPE_GATE_*_PATH` trống,
`AI_SCOPE_GATE_THREADS=1`, `APP_AI_REQUIRE_INPUT_GATE=false`.
Không sửa `.env` hoặc tự bật gate trong lượt implementation.

Model, metadata và policy là ba artifact riêng, checksum ràng buộc; đường dẫn là
**đường dẫn trong container**, ví dụ `/app/src/ai_service/models/<artifact>`.
Compose mount thư mục models read-only ở cả dev/prod, giữ lựa chọn model bệnh.
Production cần operator phân phối bundle local đã duyệt vào thư mục đó; gate
weights không được tự đưa vào Git. Không chạy notebook training trong service.

Thứ tự rollout sau nghiệm thu: migrate/Core dual reader → artifact+AI phiên bản mới
→ xác nhận readiness và fixture → AI ENFORCE → Core require=true. Test p95/RSS,
concurrency, cold start trong budget timeout trước bước cuối; không tự tăng timeout.
Rollback: Core require=false trước khi AI OFF, giữ dual reader và migration additive.
Không rollback V90/V91/V93 hoặc backfill proof giả vào lịch sử.

Metric `smartcattle.vision.scope.requests` và `.duration` đếm fresh dispatch;
labels allowlist decision và require_mode required/optional, không ID/ảnh/raw provider errors.
Replay không đếm như inference mới. Runtime metric không thay nghiệm thu model.

## Các gate còn lại

Theo [quy trình dữ liệu](../ai/vision-input-scope-data-protocol.md), review nhãn scope
riêng, không suy từ nhãn LSD/HEALTHY hoặc tự tái dùng ảnh quarantine/exclude.
Holdout mới tối thiểu200 hợp lệ/200 sai phạm vi, >=50 cận da; tỷ lệ ACCEPTED
>=95% hợp lệ, <=5% sai phạm vi, >=90% cận da; báo CI95% và subgroup.
Nhóm sai phạm vi phải có ảnh chụp thật và cận da loài khác, không chỉ poster/hoạt họa.
Chỉ sau model được duyệt mới chạy runtime/container/R2 fixture thật.
FE/mobile cần nghiệm thu chụp lại, error UI, hiển thị snapshot và retry key; chưa được test UI trong lượt này.
