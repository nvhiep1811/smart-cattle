# Classifier release — artifact-pair identity (F13)

## Quy tắc nạp

Một release classifier gồm ONNX **single-file**, metadata JSON và release manifest.
Loader kiểm tra SHA-256 trên byte thật của cả weights lẫn metadata **trước khi tạo
ONNX session**; không chỉ so tên file, version hay hash được khai báo trong metadata.
Metadata được parse từ cùng bytes đã hash; session nhận cùng weights bytes đã hash,
không mở lại đường dẫn để nạp một file có thể đã bị thay thế sau kiểm tra.
ONNX external-data sidecars không thuộc hợp đồng loader này.

`OnnxInferenceBackend.from_files(model_path, metadata_path)` giữ hai tham số cũ,
nhưng nay yêu cầu companion `metadata_path.with_suffix('.release.json')`.
Có thể truyền keyword-only `release_manifest_path=...` để dùng manifest ở nơi khác.
Thiếu/sai manifest, schema không hỗ trợ, field trùng hoặc lệch một hash đều bị từ chối.
Factory trả `None`, giữ readiness `503 MODEL_NOT_READY`; không thử lại với metadata v1.

Schema v1 gồm đúng ba field (hash là SHA-256 hex chữ thường, đủ 64 ký tự):

```json
{
  "schema_version": 1,
  "model_sha256": "<SHA-256 của ONNX bytes>",
  "metadata_sha256": "<SHA-256 của metadata bytes>"
}
```

Manifest chỉ xác nhận **cặp artifact được publisher bàn giao**, không chứng minh
nguồn tin cậy, phê duyệt triển khai hay độ chính xác lâm sàng. Phân phối manifest
qua cùng kênh tin cậy, mount read-only cùng release. Người thay được cả manifest
và artifacts vẫn có thể tạo cặp mới; đây không phải chữ ký hay artifact registry.
Không tạo lại manifest từ các file đang bị nghi trộn phiên bản để bỏ qua mismatch.

## Hai release bundled

Cả hai companion mới nằm trong `services/ai-service/src/ai_service/models/`.
Metadata, weights, assessment và scope policies có sẵn **không đổi byte**.

| Release / companion | Model SHA-256 | Metadata SHA-256 |
| --- | --- | --- |
| `smartcattle_skin_1.0.0.release.json` | `58e18f04115b703c4171e9ffc98551d1739cee0606efe5c226ff4f7a399da031` | `48394cf41db29c5fd830acbd0fc7beee848fa4f16d28ad0c78267f072e69e272` |
| `smartcattle_skin_1.1.0-candidate.release.json` | `1ec52ad60c9b63308e0c9bc17f7a638705e7f173c9749b584ef6d6ab04f3cda3` | `19764a3b0bb6f9162b117ef82a479f3b3fd282d6b085bf7ed92fb08acda9e901` |

Không có lựa chọn explicit: vẫn nạp `1.0.0`, threshold `0.4700000000000001`.
Cặp candidate explicit: threshold `0.5785523056983948`, assessment policy cũ
vẫn hash-match. Candidate vẫn chưa được phê duyệt production; việc có manifest
không nâng mức phê duyệt. Assessment policy không bắt buộc cho identity: v1/custom
không có policy vẫn nạp khi release hợp lệ và tiếp tục báo `POLICY_UNAVAILABLE`.
Scope gate, screening guidance và hợp đồng response không thay đổi.

## Custom model release

1. Publisher xác định cặp weights–metadata chính xác từ cùng release đã kiểm chứng.
   Không format lại JSON/đổi line ending sau khi phát hành, kể cả trên Windows.
2. Tính SHA-256 của **từng file thực tế**, ví dụ
   `Get-FileHash -LiteralPath 'D:\releases\skin-v2\model.onnx' -Algorithm SHA256`
   và tương tự với metadata; ghi giá trị chữ thường vào manifest theo schema trên.
   Không chỉnh các artifact/policy cũ. Hash trong manifest không thay kiểm tra
   preprocessing, tensor contract hoặc đánh giá model.
3. Bàn giao cả bộ: ví dụ `model.onnx`, `model.json`, `model.release.json`.
   Tên/đường dẫn được phép khác bundled nếu bytes khớp manifest đã bàn giao.
   Assessment tùy chọn vẫn đặt theo metadata: `model.assessment.json`, ràng buộc
   model và metadata bằng hash như trước.
4. Native runtime: cấu hình **cả** `AI_MODEL_PATH` và `AI_MODEL_METADATA_PATH`.
   Không đặt chỉ một biến, kể cả chỉ trỏ lại v1. Nếu manifest không ở companion
   mặc định, thêm `AI_MODEL_RELEASE_MANIFEST_PATH` bằng đường dẫn đầy đủ của nó.
   Biến manifest đứng riêng không chọn model và bị từ chối.
5. Container: dùng đường dẫn trong container và mount toàn bộ release read-only.
   Compose hiện chỉ forward hai biến đường dẫn cũ, nên companion cạnh metadata
   là lựa chọn dùng được ngay. Muốn manifest ở nơi khác phải tự truyền biến mới
   vào environment container; đặt biến trên host đơn thuần không đảm bảo forward.
6. Khởi động lại AI theo quy trình vận hành của bạn, xác nhận readiness và
   `data.model_version` qua luồng kiểm thử nội bộ được phép. Không ghi token ra log.
   Không đổi scope gate, provider, Core hay `.env` như một phần của thay đổi F13.

## Migration / rollback

- Bundled default và cặp candidate explicit tiếp tục dùng đường dẫn cũ, nhưng
  deployment/image/model-only mount phải chứa thêm companion `.release.json`.
  Copy cả bộ release khi nâng loader; mount chỉ weights + metadata cũ sẽ không ready.
- Script offline gọi `from_files` cũng phải nhận companion hoặc truyền
  `release_manifest_path`. Không còn chế độ nạp cặp legacy chưa xác minh.
- Cấu hình chỉ một đường dẫn trước đây dựa vào fallback phải chuyển sang chỉ định
  cả hai hoặc bỏ cả hai. Hai chuỗi rỗng vẫn được xem là không override, giữ v1.
- Manifest explicit sai/không tồn tại không tự fallback sang companion hợp lệ khác.
- Rollback model: chọn lại cả cặp v1 và companion v1, hoặc bỏ cả hai override đường
  dẫn **và** override manifest. Không đổi tên/ghi đè candidate vào artifact v1.
- Tránh sửa model/metadata/policy đã ràng buộc hash để “sửa” mismatch. Khôi phục
  đúng bộ từ publisher hoặc phát hành release mới đã kiểm chứng.

Unittest tập trung: `test_model_release`, chạy được bằng stdlib `unittest` và
virtualenv runtime đã có; không dùng FastAPI TestClient, server hay network.
Test positive chạy ONNX thật cho cả hai bundled; test negative thay riêng session
bằng double để chứng minh validation từ chối trước khi tạo session.
