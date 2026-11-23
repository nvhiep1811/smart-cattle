# AI — bàn giao hiện hành

Start with the [backend integration handoff](../api/backend-handoff-2026-10-08.md).
Xem [bàn giao model scope](model-artifact-handoff.md) để nhận ba artifact riêng
và kiểm tra đúng hash. Dataset/trọng số scope không được phân phối qua Git.

## Current checkpoints

- Disease benchmark/final training: hai notebook trong `tools/ml/notebooks/`:
  [benchmark](../../tools/ml/notebooks/SmartCattle_ModelBenchmark_5Models.ipynb),
  [final training](../../tools/ml/notebooks/SkinDiseaseDiagnosis_FINAL.ipynb).
  The two notebooks and the benchmark-generated `winner.json` describe the disease-model workflow,
  not the separate input scope gate. A winner is a development selection,
  not production approval.
- Scope gate: EfficientNet-B0 recovery, `run-20261008T062928522166Z`,
  độc lập với classifier bệnh; dùng artifact trong hướng dẫn bàn giao phía trên.
- Input quality/confidence: [API assessment](../api/diagnosis-assessment-image-access-handoff.md).
  Ngưỡng cảnh báo riêng với threshold phân lớp LSD.
- Screening limitations: [screening handoff](../api/vision-controlled-screening-handoff.md).
- Offline tooling verification: [tools/ml README](../../tools/ml/README.md).

## Boundaries

Notebook trong `tools/ml` là template cho builder/test, không phải gói dữ liệu
đã duyệt để tự train lại. Các helper/fixture lịch sử cần cho regression vẫn
được giữ, nhưng guide V3–V12, bản nháp, preview và báo cáo thử nghiệm không nằm
trong gói bàn giao này. File còn local không mặc nhiên là phiên bản triển khai.

Training packages, downloaded images, model weights and provider credentials
remain local/private unless separately approved. Source notebooks have no saved
outputs. Licensed source images still require their attribution/redistribution
checks; a successful experiment does not remove those obligations.

Historical test images were used across development iterations. Their metrics
do not constitute a fresh holdout or a guarantee of clinical correctness.
Scope ENFORCE is opt-in dev only at this checkpoint; base Compose remains OFF.
FE/mobile and production acceptance remain distinct gates.
