# AI candidate 1.1.0 — kiểm thử Docker dev

Ngày: 2026-10-04. Candidate EfficientNet-B0 được train trên split nghiên cứu v1,
không phải model được phê duyệt triển khai production hay chẩn đoán lâm sàng.

## Lựa chọn model

Dev và prod Compose nhận `AI_MODEL_PATH` + `AI_MODEL_METADATA_PATH`; khi để trống,
giữ bản `1.0.0`. `.env.example` đã ghi hai biến nhưng `.env` thật không bị sửa.
Hai đường dẫn là đường dẫn **trong container**, không phải đường dẫn Windows.
Nếu chạy Python native, dùng đường dẫn local tương ứng hoặc để mặc định.
Từ loader F13, phải cấu hình cả hai đường dẫn hoặc bỏ cả hai; không còn fallback
độc lập. Bộ artifact cần thêm companion `.release.json` ràng buộc SHA-256 cả
weights và metadata, xem [bàn giao release classifier](classifier-release-manifest.md).

`docker-compose.ai-candidate.yml` là override opt-in cho dev, chọn:

- `/app/src/vision_service/models/smartcattle_skin_1.1.0-candidate.onnx`
- `/app/src/vision_service/models/smartcattle_skin_1.1.0-candidate.json`

Không cần `.pth` cho inference. Giữ bộ v1 (weights, metadata, release manifest)
để rollback. Không sửa threshold hoặc contract; candidate lấy threshold
**0.5785523056983948** từ metadata. Đặt companion
`smartcattle_skin_1.1.0-candidate.release.json` cạnh metadata trong image/mount;
thiếu hoặc sai hash sẽ không ready, không quay lại threshold v1.

## Bật candidate dev

Từ `D:\KLTN\smart-cattle`, dùng cùng project name của bộ dev hiện có (`docker`):

```powershell
docker compose --env-file .env -p docker `
  -f infrastructure/docker/docker-compose.dev.yml `
  -f infrastructure/docker/docker-compose.ai-candidate.yml `
  up -d --no-deps --no-build vision-service
```

Dev đã bind-mount `services/vision-service/src` vào `/app/src`, nên không cần rebuild
chỉ để nạp bộ artifact đã copy (bao gồm release manifest). Đổi environment cần recreate, không chỉ `restart`.
Lệnh chỉ cập nhật AI; không recreate Core/PostgreSQL/Redis. AI gián đoạn ngắn khi khởi động lại.
Nếu project name khác, dùng tên hiện có, không tạo thêm project cạnh tranh container/port.

```powershell
Invoke-RestMethod http://localhost:8000/api/v1/ai/ready
```

Readiness chỉ xác nhận sẵn sàng, không trả version. Xác nhận model bằng `data.model_version`
trong response `POST /api/v1/ai/diagnose`, multipart duy nhất field `file`, header
`X-Service-Token` nội bộ. Không đưa token lên FE hoặc in ra chat/log.

## Rollback về bản cũ

Nếu `.env`/shell không có override hai đường dẫn, bỏ file candidate:

```powershell
docker compose --env-file .env -p docker `
  -f infrastructure/docker/docker-compose.dev.yml `
  up -d --no-deps --no-build vision-service
```

Nếu có override đường dẫn trong `.env`/shell, phải chọn lại cặp file `1.0.0` trước.
Luôn dùng hai artifact cùng phiên bản, không đổi tên candidate để ghi đè file cũ.
Compose prod chỉ được bổ sung khả năng mapping; không khởi động/rebuild prod ở lượt này.

## Bằng chứng kiểm thử

- SHA-256 candidate: `1ec52ad60c9b63308e0c9bc17f7a638705e7f173c9749b584ef6d6ab04f3cda3`,
  khớp metadata. Dataset lock khớp manifest/protocol đã duyệt.
- Kiểm chứng native trên 277 validation và 276 test: confusion matrix khớp Colab,
  lần lượt `[[163,4],[2,108]]` và `[[164,2],[1,109]]`.
- **55 test PASS**: 52 AI service +3 test render Compose thật với cấu hình giả,
  không gọi daemon/đọc `.env` thật trong unit test. Mapping default, explicit selection
  và candidate override đều được quan sát RED trước sửa và GREEN sau sửa.
- Container dev `smartcattle-vision` nạp candidate; readiness HTTP200.
- HTTP diagnose cho hai ảnh test fixture HEALTHY/LSD trả SUCCESS/HTTP200,
  `data.model_version=1.1.0-candidate`, nhãn/confidence khớp runtime native.
- Thiếu/sai service token: HTTP401. Bytes giả mang MIME JPEG: HTTP400.
- Token Core/AI/Compose được so khớp trong bộ nhớ trước recreate; không xuất secret.
- Core, gateway và database/Redis không bị recreate; `.env` và model cũ giữ nguyên.

Smoke HTTP trực tiếp chỉ gọi AI localhost, không tạo diagnosis trong Core hay ghi DB/R2.
Kiểm thử E2E tiếp theo dùng runner đã có:

```powershell
& ./services/core-service/scripts/test-ai-provider-e2e.ps1 -Live
```

Kết quả ngày 2026-10-04: **2/2 PASS**, không skip. Luồng Core→AI→R2,
save/history và replay đạt; replay chỉ dùng một lần inference và một đơn vị quota.
Gemini replay cũng đạt. Runner xác nhận object R2 fixture đã xóa, key Redis riêng
đã dọn và schema PostgreSQL test đã drop; không đụng dữ liệu nghiệp vụ.
Runner có gọi provider thật, chỉ dùng PostgreSQL test 55432/Redis test 16379;
không bật thanh toán hay gửi email. Ảnh tổng hợp kiểm tra plumbing, không đo độ chính xác bệnh.
Không claim Torch→ONNX parity mới từ `.pth` ở máy này (chỉ có hai file ONNX/JSON).
Cảnh báo httpx/Starlette trong service tests đã tồn tại, không nâng dependency ở lượt này.

Phần còn lại: FE/mobile,
holdout nguồn mới/chuyên gia. Test đã được xem và dùng nhãn nguồn yếu nên kết quả
hiện tại chỉ là development evaluation.
