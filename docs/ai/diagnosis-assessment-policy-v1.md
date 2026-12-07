# UC10 — policy cảnh báo candidate, 2026-10-05

Đo bằng ONNX Runtime CPU trên đúng 277 ảnh `split=val` đã khóa; không sửa ONNX, metadata, phân lớp hay pixel model. Policy runtime nằm tại `services/vision-service/src/vision_service/models/smartcattle_skin_1.1.0-candidate.assessment.json`; hashes trong policy bind đúng bytes model, metadata và CSV manifest. Evidence local: `tmp/uc10-assessment-policy-v1/{policy.json,report.json,validation_scores.csv,review-gallery.jpg}`.

## Kết quả đo

- Confidence của nhãn được threshold chọn, làm tròn như runtime; cảnh báo `<88.83`, bằng ngưỡng không cảnh báo. Không phải cutoff LSD `0.5785523056983948`.
- 271 dự đoán đúng, 6 sai theo nhãn nghiên cứu yếu. Confidence flag 25 ảnh: 19 đúng và 6 sai; không còn lỗi/false-negative không được confidence flag **trên chính validation này**.
- Dự đoán đúng bị flag: HEALTHY 14/163 (8.59%), LSD 5/108 (4.63%), đều dưới cap 10% mỗi nhóm. Tổng confidence coverage không flag: 252/277 (90.97%).
- Quality quantile linear: P5 sharpness `131.00528911526246`; P1 luminance `58.646929209183675`; P99 `192.36257653061227`. Ngưỡng không suy biến.
- LOW_RESOLUTION 83, BLUR_SUSPECTED 14, UNDEREXPOSURE_SUSPECTED 3, OVEREXPOSURE_SUSPECTED 3. Có 11 ảnh giao nhau giữa confidence và quality warnings. Tổng có ít nhất một warning 108/277 (38.99%); 169/277 không có warning.
- Gallery local đã xem: có ảnh cận vùng tổn thương, ảnh toàn thân, watermark, ảnh thiếu tương phản và các dự đoán sai. Điểm sharpness/ánh sáng chỉ là proxy trên crop, không phải nhãn chuyên gia. LOW_RESOLUTION góp phần lớn vào cảnh báo; cần đo UX với ảnh mobile thực tế, không tự nới ngưỡng để giảm warning.

## Giới hạn và nghiệm thu

Validation đã được dùng chọn model/checkpoint; chọn cutoff trên cùng tập có selection optimism. Nhãn nguồn chưa được thú y xác nhận; không phải holdout độc lập hay bằng chứng lâm sàng. 0 lỗi không được cảnh báo ở đây **không** bảo đảm bắt đủ lỗi trên ảnh mới. Không đổi nhãn sai thành đúng, không calibration confidence, không detector bò/da/OOD. HEALTHY confidence có thể dưới 50% vì threshold-selected label.

Policy chỉ dùng cho candidate có hashes khớp. Bản 1.0.0 hoặc artifact khác không tự thừa kế; absent/malformed/mismatch trả NEEDS_REVIEW/POLICY_UNAVAILABLE. Đây là policy vận hành cần người dùng xem lại trước nghiệm thu, không nâng model candidate lên production.

Tái lập: đặt PYTHONPATH tới `services/vision-service/src`, dùng venv runtime chạy `tools/ml/diagnosis_assessment_policy.py` với dataset-root `tmp/cattle-curated-v2-20261004/screened_pool`, split-manifest `tmp/cattle-research-v2-20261004/research_split-v1/dataset_manifest_split.csv`, candidate ONNX/JSON, và output-dir mới. Không ghi đè evidence, không tải ảnh/weights hay gọi provider.
