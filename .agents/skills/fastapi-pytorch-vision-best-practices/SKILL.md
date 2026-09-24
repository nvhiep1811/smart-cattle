---
name: fastapi-pytorch-vision-best-practices
description: "Lightweight Python 3.12, FastAPI, PyTorch/TorchVision, and OpenCV standards for Cattle Skin Disease Recognition AI Service matching official thesis syllabus."
---

# FastAPI & PyTorch Standards — Cattle Skin Disease Recognition

Tiêu chuẩn kỹ thuật gọn nhẹ cho `ai-service` phục vụ đúng chuẩn đầu ra bài toán **Nhận dạng sơ bộ dấu hiệu bệnh ngoài da ở bò** (Vết thương, vùng da đổi màu, rụng lông, sưng viêm, nghi ngờ bệnh ngoài da).

---

## 1. 🎯 Phạm Vi & Bộ Thư Viện Tối Giản (Lean Stack)

Bài toán tập trung phân loại hình ảnh vùng da bò từ điện thoại/camera, sử dụng các thư viện tối giản:

```text
fastapi==0.115.*        # REST API Framework
uvicorn[standard]==0.32.# ASGI Server
torch==2.5.*            # PyTorch Inference Engine
torchvision==0.20.*     # Image Transforms (ResNet/MobileNet)
opencv-python-headless  # Preprocessing ảnh (resize 224x224, BGR->RGB)
pillow                  # PIL Image helper
boto3                   # Tải & Lưu ảnh từ Cloudflare R2 / S3 Storage
pydantic==2.*           # DTO Request/Response validation
```

❌ **KHÔNG CÀI THỪA:** MediaPipe, TensorRT, DeepStream, YOLO tracking phức tạp...

---

## 2. 📋 Chuẩn Đầu Ra API Response (Đúng Chuẩn Đề Tài)

Theo yêu cầu chuẩn đầu ra khóa luận, kết quả xử lý ảnh bắt buộc trả về:
- **`disease_name`**: Tên bệnh / dấu hiệu nghi ngờ (Viêm da nổi cục, Nấm da, Ghẻ, Vết thương/Rụng lông, Bình thường).
- **`confidence`**: Mức độ nghi ngờ (%).
- **`description`**: Mô tả dấu hiệu bất thường.
- **`is_healthy`**: Trạng thái sức khỏe bình thường hay bất thường.

```json
{
  "disease_name": "Viêm da nổi cục (Lumpy Skin Disease)",
  "confidence": 94.5,
  "description": "Phát hiện các u cục nổi sần trên da bò (đường kính 2-5cm), vùng da rụng lông nhẹ.",
  "is_healthy": false
}
```

---

## 3. ⚡ Chuẩn Code PyTorch Inference (Đơn Giản & Nhanh)

### A. Load Model 1 Lần Khi Khởi Động Container (Lifespan Pattern)
```python
from contextlib import asynccontextmanager
from fastapi import FastAPI
import torch

model = None

@asynccontextmanager
async def lifespan(app: FastAPI):
    global model
    # Load trọng số model 1 lần duy nhất khi container khởi động
    model = torch.jit.load("weights/cattle_skin_disease.pt", map_location="cpu")
    model.eval()
    yield

app = FastAPI(title="SmartCattle Skin Disease AI Service", lifespan=lifespan)
```

### B. Pipeline Dự Đoán Bệnh Ngoài Da (`@torch.inference_mode()`)
```python
import torchvision.transforms as T
from PIL import Image
import io

# Pipeline chuẩn hóa ảnh 224x224 cho mô hình Image Classifier
transform_pipeline = T.Compose([
    T.Resize((224, 224)),
    T.ToTensor(),
    T.Normalize(mean=[0.485, 0.456, 0.406], std=[0.229, 0.224, 0.225])
])

DISEASE_METADATA = [
    {
        "name": "Bình thường (Healthy)",
        "description": "Bề mặt da mịn màng, lông mọc đều, không phát hiện dấu hiệu u cục hay rụng lông bất thường."
    },
    {
        "name": "Viêm da nổi cục (Lumpy Skin Disease)",
        "description": "Phát hiện các u cục nổi sần trên bề mặt da (đường kính 2-5cm), rụng lông cục bộ và nghi ngờ hoại tử."
    },
    {
        "name": "Nấm da (Ringworm / Dermatophytosis)",
        "description": "Vùng da đóng vảy tròn xám trắng, rụng lông hình tròn quanh khu vực sườn hoặc cổ."
    },
    {
        "name": "Ghẻ bò (Mange / Sarcoptes)",
        "description": "Vùng da dày nếp nếp, tróc vảy khô, bề mặt da bị tổn thương do ngứa ngáy xát nát."
    }
]

@torch.inference_mode()
def predict_cattle_skin(image_bytes: bytes) -> dict:
    image = Image.open(io.BytesIO(image_bytes)).convert("RGB")
    tensor = transform_pipeline(image).unsqueeze(0) # Batch size = 1
    
    outputs = model(tensor)
    probabilities = torch.softmax(outputs, dim=1)[0]
    
    top_prob, top_class_idx = torch.max(probabilities, dim=0)
    idx = top_class_idx.item()
    
    return {
        "disease_name": DISEASE_METADATA[idx]["name"],
        "confidence": round(float(top_prob.item()) * 100, 2),
        "description": DISEASE_METADATA[idx]["description"],
        "is_healthy": idx == 0
    }
```

---

## 4. 🚀 Tóm Tắt Quy Tắc Phân Hệ AI
1. **Model Load Singleton**: Không re-load file `.pt` mỗi khi nhận request.
2. **CPU Inference Tối Ưu**: Dùng `@torch.inference_mode()` để giải phóng VRAM/RAM.
3. **Chuẩn Đầu Ra**: Trả về đúng `disease_name`, `confidence (%)`, `description` để Backend Java lưu vào bảng `skin_disease_checks` phục vụ tra cứu lịch sử.
