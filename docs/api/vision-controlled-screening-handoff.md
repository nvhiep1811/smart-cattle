# Controlled screening v1 — bàn giao backend

Mức 1: hỗ trợ sàng lọc dấu hiệu ngoài da ở bò, **không chẩn đoán hoàn chỉnh**. Không đổi model/weights/preprocessing, nhãn LSD/HEALTHY, confidence, threshold LSD hay warning hiện tại. Xem [checkpoint kiểm thử backend](backend-handoff-2026-10-08.md).

## Contract additive

Các route preview/save/history hiện có trả `result.screeningGuidance`. Object có đúng ba trường; không gửi các trường này trong request save để ghi đè kết quả server.

```json
{"policyVersion":"screening-guidance-v1",
 "reasonCodes":["INPUT_SCOPE_NOT_VERIFIED","IMAGE_QUALITY_REVIEW","RESULT_REQUIRES_REVIEW","SUSPECTED_LSD"],
 "recommendedActions":["PROVIDE_CONTEXT_PHOTO","RETAKE_CLEAR_CLOSEUP","CONSULT_VETERINARIAN"]}
```

Legacy snapshot/upstream chưa có guidance:

```json
{"policyVersion":null,"reasonCodes":["LEGACY_NOT_ASSESSED"],"recommendedActions":[]}
```

AI tạo guidance fresh; Core kiểm enum, version, thứ tự, duplicate và consistency với label/assessment/input proof. Missing toàn object upstream dùng legacy; explicit null/malformed/extra fields/version không hỗ trợ là lỗi provider contract, **không** scope422. Save/history/replay giữ snapshot, không gọi lại AI hay sinh lời khuyên mới theo policy hiện tại. Payload cũ không được hiển thị như đã kiểm chứng scope/chất lượng.

| Reason (thứ tự) | Copy gợi ý VI / EN | Action |
|---|---|---|
| INPUT_SCOPE_NOT_VERIFIED | Phạm vi đối tượng trong ảnh chưa được kiểm tra / Image input scope has not been checked | PROVIDE_CONTEXT_PHOTO |
| IMAGE_QUALITY_REVIEW | Chất lượng ảnh cần xem lại / Image quality needs review | RETAKE_CLEAR_CLOSEUP |
| RESULT_REQUIRES_REVIEW | Kết quả cần được xem xét thêm / The result needs further review | CONSULT_VETERINARIAN |
| SUSPECTED_LSD | Ảnh được gán nhãn nghi LSD; cần thú y đánh giá / The image was assigned the LSD label; veterinary assessment is needed | CONSULT_VETERINARIAN |
| OTHER_DISEASES_NOT_EXCLUDED | Nhãn HEALTHY không loại trừ các bệnh khác / The HEALTHY label does not exclude other diseases | Không action riêng |
| LEGACY_NOT_ASSESSED | Kết quả cũ chưa có hướng dẫn sàng lọc / Screening guidance is unavailable for this older result | Không action |

Actions có thứ tự, union và không trùng:

- PROVIDE_CONTEXT_PHOTO: bổ sung ảnh ngữ cảnh thấy rõ bò/vùng chụp khi hỏi chuyên gia. Không có API preflight miễn phí hoặc multi-image diagnosis mới trong lát cắt này.
- RETAKE_CLEAR_CLOSEUP: chụp cận vùng nghi bất thường, đủ sáng, lấy nét, không filter/render. Thay ảnh là phân tích mới với idempotency key mới.
- CONSULT_VETERINARIAN: tham khảo thú y và cung cấp triệu chứng/bệnh sử. Không tự mở ticket/provider request hoặc gửi ảnh, không kê thuốc.

Hiển thị được đồng thời chụp lại và hỏi thú y. Guidance/quality chỉ advisory; giữ Save khi `canSave=true`, không hoàn quota cho phân tích thành công có warning. HEALTHY không phải bảo đảm bò khỏe; nếu người dùng vẫn thấy bất thường, khuyến khích tham khảo thú y. Confidence là softmax nhãn được chọn, không xác suất bệnh lâm sàng, không detector bệnh lạ.

Scope ACCEPTED không xác nhận vùng da đủ giá trị chẩn đoán, không định vị tổn thương. OFF/NOT_CHECKED giữ trạng thái trung thực. Hai scope422 vẫn `data:null`, không preview/image/guidance SUCCESS. Rejection đã xác minh release reservation một lần; timeout UNKNOWN giữ ledger. Không retry cùng key với ảnh khác.

## Triển khai và rollback

1. Migration V94 nullable JSONB + Core dual reader trước. Trigger bảo toàn proof từ preview đúng farm/schema cho writer cũ bỏ cột guidance.
2. AI guidance v1 sau; kiểm canary preview→save→history và quota/replay.
3. Rollback AI về payload cũ vẫn đọc legacy; không drop cột/trigger hoặc xóa snapshot. Core trước migration không thể chạy reader mới. Core cũ strict decoder chưa nhận guidance; phải hoàn tất rollout Core trước AI, rollback Core cần rollback AI trước.

Không bật CATTLE_ONLY enforcement/require khi chưa có gate artifact/holdout approved. Calibration chỉ offline; model runtime score/cutoff mới cần review/promotion riêng. Không đổi Core timeout 4s.

## Checklist FE/mobile — chưa nghiệm thu

- [ ] Render đúng cả legacy và v1, i18n reason/actions, không hard-code từ description.
- [ ] Union advice, disclaimer/HEALTHY/canSave đúng; không claim skinRegionVerified hoặc clinical probability.
- [ ] Camera/chụp lại/context photo, retry key mới, saved history sau đổi policy không đổi guidance.
- [ ] Scope422/UNKNOWN/quota hết/loading và authenticated image fetch đúng các handoff hiện có.
- [ ] Tích hợp UI/mobile/provider thực theo deployment được duyệt; BE tests không chứng minh các bước này.

Tooling/data protocol: [calibration](../ai/vision-calibration-data-protocol.md), [region/crop](../ai/vision-region-annotation-protocol.md), [scope handoff](vision-input-scope-gate-handoff.md). Không có feature detector/segmentation/multi-disease hoặc clinical validation trong bản này.
