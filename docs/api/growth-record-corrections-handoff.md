# Bàn giao sửa bản ghi cân UC08

Ngày: 05/10/2026. Phạm vi: Core Service, sửa cân online; không đổi contract tạo cân/offline create.
Contract: [OpenAPI correction](openapi-growth-corrections-v1.yaml), được index trong [Core OpenAPI](openapi-core-v1.yaml).

## Luồng FE

1. GET `/api/v1/cattle/{cattleId}/growth-records/{growthId}` trước khi mở biểu mẫu. Nhận giá trị hiện hành, `createdBy`, `updatedAt` và `version`; không lấy version từ cache offline.
2. PATCH cùng route với JWT, `X-Farm-Id`, `Idempotency-Key` và body dưới đây. Giữ key/body khi retry cùng thao tác; thao tác mới sau tải lại dùng key mới.
3. Nếu409 do version, tải lại GET và để người dùng quyết định sửa trên dữ liệu mới; không tự ghi đè. 409 còn có thể do no-op, bò không ACTIVE, thời điểm trùng hoặc key dùng lại với payload khác.
4. Tải lại biểu đồ/report/FCR liên quan. Mobile nhận UPSERT cùng ID: thay dữ liệu, không thêm lần cân mới. Sync payload vẫn không có ADG/version hoặc quyền sửa.
5. GET `.../{growthId}/corrections?page=0&size=20` để xem lý do, actor, version, thời điểm UTC và snapshot trước/sau; size tối đa50, newest version first.

```json
{
  "measuredAt": "2026-09-02T09:00:00",
  "weightKg": 250.5,
  "note": null,
  "expectedVersion": 0,
  "reason": "Đối chiếu lại kết quả từ cân"
}
```

Đây là thay thế đầy đủ trường được sửa, không phải JSON Patch. `note:null` hoặc bỏ note xóa ghi chú; trường còn lại bắt buộc. Reason trim rồi kiểm nonblank/tối đa1000; note tối đa1000; weight dương, 9 số nguyên/3 số lẻ. expectedVersion là JSON integer không âm, không nhận chuỗi/số thập phân. measuredAt không timezone, không tương lai/trước intake; chuẩn hóa microseconds. Field ngoài allowlist trả400.

## Quyền, replay và chỉ số

- FARM_OWNER sửa/đọc journal mọi record trong farm được phép.
- FIELD_WORKER chỉ sửa/đọc journal record do tài khoản mình tạo ban đầu; createdBy không đổi sau owner correction.
- Detail dùng quyền đọc growth cùng farm hiện có; SUPER_ADMIN không tự có quyền tenant.
- Sửa mới chỉ khi cattle ACTIVE/chưa xóa, farm/account/membership còn hiệu lực. SOLD/EXITED vẫn xem detail/journal nếu có quyền; deleted trả404.
- Quyền được kiểm lại sau chờ farm lock, trước trả receipt. Replay hợp lệ trả snapshot thao tác cũ, kể cả sau correction khác hoặc sale/exit, không phải trạng thái mới nhất. GET để refresh; key mới vẫn kiểm trạng thái/version.

No-op không tăng version, không audit/feed/receipt thành công. Update/journal/audit/UPSERT/receipt cùng commit/rollback. createdAt/createdBy giữ nguyên; journal không có API sửa/xóa, không tuyên bố chống chỉnh sửa bởi DBA.

ADG tính lại khi đọc, gồm successor cũ/mới khi dời thời điểm; cùng ngày null, số âm giữ nguyên. FCR dùng cân đúng mốc biên: sửa weight đổi gain/FCR; dời khỏi mốc có thể trả MISSING_BOUNDARY_WEIGHT, không nội suy. Correction không xác nhận lại completeness thức ăn hoặc mở quyền FCR cho worker.

Report/history/export mới đọc dữ liệu đã sửa. File xuất cũ, receipt/câu trả lời Agent cũ vẫn là snapshot. Sync snapshot đã mở giữ cũ; snapshot mới/change feed có dữ liệu mới.

## Triển khai và kiểm chứng

Flyway additive `V89__growth_record_corrections.sql`: legacy version0, updatedAt backfill từ createdAt. Không sửa migration cũ; triển khai theo quy trình môi trường trước khi FE gọi route mới.

Đã chạy RED→GREEN cho DTO/endpoint; 18 feature tests PASS: 2 DTO,4 endpoint,5 concurrency/rollback,4 derived-data/sync/export,1 upgrade/constraints,2 contract. Upgrade kiểm cả replay qua API sau V88→V89: trả receipt cũ dù giá trị hiện hành đã khác, không ghi thêm cân/audit/feed. Hồi quy liên quan 109 test PASS.

Hồi quy toàn Core và kiểm chứng sau review, 05/10/2026, working tree trên `580c0c6`:

- Lượt `mvn -q test` chạy 320 suite / 2.157 test, ban đầu có 67 failure tại guard cleanup của 13 suite tiêm phòng: fixture yêu cầu `attachment_a1_verify`, runner dùng `phase1b_verify_final`. Lệnh này exit1, không được ghi là PASS.
- Chạy lại `GrowthCorrection*,Vaccination*Test,VaccineReconciliation*Test` với schema mặc định test đúng: 23 suite / 93 test PASS, 0 failure/error/skip. Bao gồm mọi suite bị lỗi cấu hình và test replay legacy đã bổ sung theo review. Không sửa guard hay code tiêm phòng.
- Bộ report mới nhất bao phủ 320 suite / 2.157 test: 2.134 PASS, 23 opt-in skip, 0 failure/error, kết hợp lượt full và lượt chạy lại. Đây không phải một lượt full command sạch exit0. Provider/live/workload opt-in bị skip không được coi là đã kiểm chứng.
- `mvn -q -DskipTests package` exit0; JAR Core và attachment-validator tạo mới thành công. Runtime kiểm thử JDK23.0.2, target Java21, Boot4.1.1 giữ nguyên.
- Review độc lập không phát hiện lỗi production trong năm focus của spec; đã xử lý thiếu test replay upgrade và câu kết luận tài liệu cũ. Reviewer đã đóng. Fixture của lượt cleanup sai schema đã được nhận diện/dọn riêng theo UUID, marker và thời gian; không xóa schema/dev DB hay đổi credential.

BE sửa cân hoàn chỉnh trong phạm vi này; FE/mobile vẫn nghiệm thu riêng.

Suite feature: `GrowthCorrectionDtoTest`, `GrowthCorrectionIntegrationTest`, `GrowthCorrectionConcurrencyIntegrationTest`, `GrowthCorrectionDerivedDataIntegrationTest`, `GrowthCorrectionMigrationIntegrationTest`, `GrowthCorrectionContractIntegrationTest`. Tại `services/core-service`, nạp cấu hình PostgreSQL/Redis test riêng; không dùng `.env` dev/provider thật:

Full Core có fixture kiểm schema bắt buộc. Nạp process env `SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:55432/smartcattle_test` cùng username/password test local; Redis localhost:16379/database15. Khi chạy full, đặt `SPRING_FLYWAY_DEFAULT_SCHEMA`, `SPRING_JPA_PROPERTIES_HIBERNATE_DEFAULT_SCHEMA` và `SPRING_DATASOURCE_HIKARI_SCHEMA` thành `attachment_a1_verify`; các suite có schema riêng trong test annotation giữ override riêng. Tắt config import `.env`, PayOS và email delivery cho regression. Không dùng JDBC dev localhost:5432 hoặc xuất credential vào log/chat.

```powershell
mvn -q "-Dtest=GrowthCorrection*" test
mvn -q test
mvn -q -DskipTests package
```

FE nghiệm thu riêng: owner/creator/worker khác, form xung đột409, note null, retry không nhân đôi, reason/journal, tải lại biểu đồ và apply UPSERT đúng ID trên mobile. Test BE không chứng minh UI/mobile đã tích hợp.

Diagnosis confidence thấp, tư vấn sinh nội dung và các gap khác chưa được giải quyết bởi lượt sửa cân này.
