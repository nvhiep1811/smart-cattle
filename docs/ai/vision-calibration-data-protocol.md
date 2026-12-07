# Protocol calibration offline — controlled screening v1

Trạng thái dữ liệu thực: **DATA_PENDING**. Tooling không duyệt nhãn, không train model và không đổi confidence/threshold đang phục vụ. Calibration không là OOD detector hoặc xác suất bệnh lâm sàng.

## Cohort và provenance

Manifest CSV: `image_id,relative_path,sha256,phash,group_id,source_group,partition,disease_label,label_provenance,source_reference,license_reference,reviewer,approval_reference`.
Partition: `calibration`, `policy_selection`, `evaluation`, `challenge`. Nhãn binary: HEALTHY/LSD; challenge thêm OTHER/UNKNOWN, không ép vào HEALTHY. `relative_path` nằm trong root, SHA256 đúng bytes; pHash 64-bit hex. Development inventory gồm mọi ảnh train/model-selection/val/test đã tiếp xúc, bắt buộc SHA/group/pHash/source_group. Các trường provenance phải là chuỗi không rỗng; CSV thiếu giá trị/None bị từ chối. Thiếu source lineage báo DATA_PENDING, phải bổ sung bằng chứng, không gọi là độc lập.

Source group là nhóm ảnh phụ thuộc/cùng nguồn chụp, không phải tên chung “Kaggle”. Giữ cow/farm/capture ID khi có; không bịa. Các partition tách group/source/SHA/cow/farm/capture và near-pHash distance <=4. Mỗi binary cohort đủ hai lớp. Không dùng 277 validation từng chọn model như calibration độc lập. Các ảnh 2.498 đề xuất scope/435 reuse vẫn chưa approved; không tự tái dùng quarantine.

Review/giấy phép có reference truy vết. Đường dẫn/reference không tự chứng minh giấy phép hoặc chuyên môn của reviewer; phải được kiểm thủ công trước run thực. Weak/research labels chỉ tạo báo cáo RESEARCH_ONLY, không clinical acceptance. Schema scope holdout không thay thế nhãn bệnh calibration.

## Logits và thực thi

Logits CSV cần `image_id,sha256,model_version,model_sha256,metadata_sha256,logit_healthy,logit_lsd`. Metadata giữ class order HEALTHY=0/LSD=1 và checksum ONNX tại `provenance.onnx_sha256` như artifact hiện có. Không đưa probabilities thay logits hoặc trộn artifact/preprocessing. Export logits phải được kiểm parity với đúng model/crop, không suy ngược từ confidence đã làm tròn.

```powershell
# Từ repo root; venv AI đã cài, không cần sync hoặc thêm dependency runtime.
& services/vision-service/.venv/Scripts/python.exe tools/ml/vision_calibration.py `
  --manifest path/to/approved-cohorts.csv --development-manifest path/to/development.csv `
  --logits path/to/bound-logits.csv --metadata path/to/model.json `
  --root path/to/images --output-dir path/to/new-report-directory
```

T chỉ fit calibration: stable NLL, log-temperature bounded [0.01,100], endpoint/convergence report. Chạm bound không chứng minh fit tốt. Tool khóa cutoffs quantile confidence từ policy_selection trước evaluation; không chọn clinical cutoff. Report raw/calibrated NLL/Brier/ECE10/reliability, paired group-bootstrap CI (>=3 nhóm; còn lại không đủ CI), confusion/sensitivity/specificity và risk–coverage, gồm FN retained/flagged/toàn cohort. Scores p(LSD) và confidence nhãn chọn khác nhau khi threshold LSD không phải 0.5. Calibrated-equivalent threshold dùng cho label-parity; không chuyển raw warning88.83 sang miền mới.

Confusion/sensitivity/specificity và bootstrap của chúng luôn giữ quyết định raw; threshold biến đổi chỉ để tham khảo, không dùng so sánh probability đã saturation làm đổi nhãn. `probability_comparison_label_parity` ghi riêng sai khác số học này, không che FN trong metrics. NLL/Brier/ECE/reliability vẫn tính từ probabilities calibrated.

Challenge báo tỷ lệ nhãn HEALTHY như proxy trấn an sai, không binary accuracy. Cần expert review để kết luận sai bệnh. Report chỉ research, không tự deploy T/cutoff hoặc thay model metadata. Tốt hơn baseline trên independent evaluation và mục tiêu risk được duyệt riêng mới xem xét promotion. Output luôn thư mục mới, không ghi đè dữ liệu/evidence.
