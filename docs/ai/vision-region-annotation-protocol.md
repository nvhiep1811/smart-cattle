# Protocol vùng ảnh và crop audit v1

Chuẩn bị dữ liệu mức 2, **chưa triển khai detector/segmentation**. Scope nhận bò không xác nhận đúng vùng da; box/heatmap không tự là tổn thương hoặc LSD.

Ảnh có quyền sử dụng và SHA/provenance. Manifest CSV gồm image_id/relative_path/sha256; annotations JSON là array đúng một row mỗi ảnh:

```json
[{"image_id":"example","sha256":"sha256-of-original-file","coordinate_space":"EXIF_ORIENTED_PIXELS",
  "status":"REVIEWED","reviewer":"review-reference","source_reference":"source-reference",
  "license_reference":"rights-reference","approval_reference":"approval-reference",
  "boxes":[{"kind":"skin_region","box":[10,20,110,120]}]}]
```

Tọa độ pixel `[xmin,ymin,xmax,ymax]` trên ảnh RGB đã EXIF-orient; không tọa độ thumbnail hoặc normalized chưa chuyển đổi. `skin_region` khác `suspected_abnormality`; vùng nghi bất thường cần reviewer/expert evidence, không gán bệnh từ vị trí. Còn UNKNOWN/OCCLUDED/UNCERTAIN giữ boxes rỗng; không vẽ mask giả theo label. Nếu bổ sung mask mức2 phải lưu chuẩn tọa độ/transform và review chuyên môn riêng.

```powershell
& services/vision-service/.venv/Scripts/python.exe tools/ml/vision_crop_audit.py `
  --manifest path/to/images.csv --annotations path/to/review.json `
  --metadata path/to/model.json --root path/to/images --output-dir path/to/new-crop-audit
```

Tool giữ bytes ảnh gốc, decode kỹ thuật theo runtime, gọi chính preprocessing crop hiện có; ghi original-oriented size, resize, crop origin, retained area ratio và crop PNG. Tỉ lệ vùng bị cắt chỉ là geometry, không quyết định suitability hoặc đổi CenterCrop phục vụ. Output thư mục mới; không upload hoặc nhận thư mục model làm output.

Grad-CAM mặc định NOT_PERFORMED. Chỉ audit offline khi checkpoint đúng/parity, heatmap trên đúng crop và map ngược theo transform; không thêm PyTorch vào runtime lean, không gọi heatmap là mask bệnh. Dữ liệu/weights scope/calibration, field skinRegionVerified và clinical acceptance vẫn chưa có bằng chứng.
