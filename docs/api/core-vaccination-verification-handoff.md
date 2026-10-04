# Bàn giao kiểm chứng tiêm phòng

Contract: [OpenAPI kiểm chứng](openapi-vaccination-verification-v1.yaml), index trong [Core API](openapi-core-v1.yaml).
Base `/api/v1`; JWT, `X-Farm-Id`, ApiResponse và paging hiện hành. Không đổi role/lịch/actual cũ.

## Clinical completion khác verification

Target/work `COMPLETED` chỉ có nghĩa actual đã được máy chủ lưu, **không phải VERIFIED**.
Không xóa actual hay bắt tiêm lại khi thiếu ảnh, nghi vấn, hủy session hoặc amendment.
Session: DRAFT → OPEN → SUBMITTED → UNDER_REVIEW → ACCEPTED; có DISPUTED/CANCELLED.
Amendment của đợt đã freeze tạo cohort mới, về SUBMITTED; CANCELLED không mở lại.

| Projection | Ý nghĩa |
| --- | --- |
| LEGACY_UNVERIFIED | Actual trước activation; không dựng bằng chứng hồi tố |
| NOT_REQUIRED | Không thuộc policy hoặc ngoài tập cần review; **không phải VERIFIED** |
| PENDING_REVIEW | Chưa có xác nhận phù hợp input hiện hành; gồm actual LATE/session hủy |
| VERIFIED | Input cần review có CONFIRMED độc lập hiện hành |
| DISPUTED | Quyết định độc lập hiện hành đánh dấu nghi vấn |

VERIFIED có thể có trước ACCEPTED; ACCEPTED không biến record ngoài mẫu thành VERIFIED.
Cancellation giữ lịch sử nhưng projection không tiếp tục cấp VERIFIED.
Đọc riêng `GET /vaccination-records/verification?recordIds=<uuid>&recordIds=<uuid>` (1–50 ID).
Owner/reviewer mới được đọc, không dùng performer token để suy ra mẫu.

## Quyền và luồng

Owner tạo/mở session, tạo lô/ISSUE/RETURN, submit, chỉ định reviewer, resolution/amendment.
Owner hoặc đúng assignee ghi actual/allocation/WASTE/DISCARD/ảnh thực hiện theo guard nghiệp vụ.
Owner hoặc reviewer ACTIVE đúng session review record/confirm movement nhưng phải khác performer/declarer.
SUPER_ADMIN không có quyền này dù còn membership cũ. Thay reviewer/thu hồi grant chặn replay private commands, giữ lịch sử.
Reviewer không được tự động cấp farm-wide medical permission.

1. `POST /vaccination-execution-sessions`: productCode/vaccineName/doseDefinition, schedule/assignee tùy chọn; mặc định BASIC/10%.
2. Owner `/{id}/open` với expectedVersion; policy immutable. Nhiều session sản phẩm có thể cùng lịch.
3. Tạo `/vaccine-lots`, ISSUE qua `/{id}/movements`; metadata lô/product/unit/expiry/dose reference khóa tại ISSUE đầu.
4. Performer `POST /vaccination-records` như trước, thêm executionSessionId nếu thuộc đợt. Không cần ảnh để lưu actual.
5. `/{id}/allocations`: full allocation set từng record; đọc `/{id}/reconciliation` và `/{id}/movements` để có ID/balance/confirmation.
6. PHOTO/DUAL upload READY và bind `/{id}/evidence` trước submit. BASIC không bắt ảnh.
7. Owner `/{id}/reviewers`, `/{id}/submissions`: freeze nonempty allocated balanced cohort/sample/material snapshot và notice atomically.
8. Reviewer đọc `/{id}/samples`, `/{id}/cohort-records`, `/{id}/evidence`, kiểm tra tận nơi; confirm movement ở `/{id}/movements/{movementId}/confirm`, ghi `/reviews`.
9. Owner `/{id}/resolutions`: ACCEPT/DISPUTE/CANCEL + reason; không bypass review inconclusive/disputed bằng ACCEPT.

Các `/{id}` trên đều dưới `/vaccination-execution-sessions`. GET session list giúp assignee/reviewer tìm đúng session còn quyền.
GET `/{id}/reviewers` có data:null nếu chưa chỉ định; active phản ánh eligibility lúc đọc.
Cohort của owner gồm tất cả; reviewer chỉ thấy record cần review, không do mình thực hiện. History append-only ở `/{id}/reviews`.
Tỷ lệ1–100%, mặc định10%; ceil(n*rate/100), min1 khi n>0 (27→3). Sample persist, không reroll khi retry.
BASIC/PHOTO review mẫu; DUAL_CONFIRMATION review **mọi** record, không chỉ sample.

## Command/version và vật tư

Mọi POST dùng Idempotency-Key1–128; retry lost response giữ key/payload. Replay trả version lịch sử, refetch trước thao tác mới.
Command mới dùng key mới và expectedVersion hiện hành; nested amendment versions phải bằng outer.
409: stale version/key/state hoặc thiếu balance/evidence/review; 400 input,401/403 quyền,404 thiếu/out-of-scope,413 JSON>16KiB,429 throttle.
Writes30/min, reads120/min theo actor/key prefix; attachment có bounds riêng. Không retry vô hạn hoặc đổi key để né conflict.
Audit/serverReceivedAt là UTC Instant; expiryDate LocalDate; vaccinatedAt/observedAt/material time LocalDateTime không offset.

Quantity exact BigDecimal dương, <=12 chữ số nguyên/6 thập phân; DOSE hoặc ML, không parse dosage text hoặc quy đổi ML→số con.
Một record không trộn product/unit. Balance từng lot = issued−used−returned−discarded−waste có compensation hợp lệ; phải0 lúc submit/accept/cancel.
Mọi movement cần người khác confirm trước ACCEPT/CANCEL, kể cả owner tự ISSUE. Ledger chỉ là đối soát khai báo, không inventory procurement.
Correction allocation full reverse/add append-only; COMPENSATION tham chiếu original cùng session/lot, không vượt phần còn lại, không reverse compensation.
Không tự nhập thuốc trả lại vào kho hoặc suy thuốc thật đã vơi.

## Evidence/offline/amendment

Đọc [attachment handoff](core-attachments-handoff.md). Intent purpose VACCINATION_EVIDENCE, parentId=sessionId, không CREATE draft.
JPEG/PNG thật READY đúng farm/session/uploader; không PDF/chat/support/unready. Mỗi evidence1–5file, immutable sau bind.
Session cần VIAL_LABEL_BEFORE + VIAL_LABEL_AFTER **hoặc** EMPTY_VIAL; CATTLE_IDENTIFICATION cần recordId cho mỗi con trong cohort.
REVIEW_OBSERVATION chỉ reviewer được chỉ định và độc lập. Private GET/download theo live resource ACL, không URL R2 công khai.
GPS/claimedCapturedAt/captureSource là claim không tin cậy; chưa có camera-only, geofence, video/pHash. duplicateHashWarning advisory, không kết luận fraud.

SyncPush VACCINATION_RECORD_CREATE chỉ thêm executionSessionId tùy chọn; không thêm review/evidence/resolution commands.
Clinical snapshot/change feed chỉ có link khi nonnull; không samples/outcome/ảnh/GPS/download path/verification status.
Actual offline đến sau freeze lưu LATE nếu thỏa guard medical; giữ cohort/sample cũ, không tự hoàn tất verification.
Lịch đã hủy/ngoài scope vẫn chịu guard medical cũ; không được miễn guard vì offline.
Owner POST `/{id}/amendments` gồm expectedVersion,reason,lateRecordIds,allocationChanges,extendedReviewRecordIds; movementChanges tùy chọn.
Mỗi mảng<=50, IDs không lặp; mỗi LATE thêm phải có allocation; nested versions bằng outer. Batch không làm balance âm, đối soát lại trước ACCEPT.
Giữ original LATE link/cohort/history/sample; chỉ bốc phần record mới. Input không đổi giữ confirmed lineage; allocation thay đổi cần review lại.
PHOTO/DUAL cần ảnh cattle của LATE được đưa vào cohort mới; không amendment/reopen CANCELLED.

Ví dụ amendment (thay UUID bằng dữ liệu thật):

```json
{"expectedVersion":20,"reason":"Include delayed actual after checking materials",
 "lateRecordIds":["11111111-1111-1111-1111-111111111111"],
 "allocationChanges":[{"recordId":"11111111-1111-1111-1111-111111111111",
   "allocations":[{"lotId":"22222222-2222-2222-2222-222222222222","quantity":1}],
   "expectedVersion":20,"reason":"Allocate delayed reported dose"}],
 "extendedReviewRecordIds":[],"movementChanges":[]}
```

## Notifications và gates còn lại

Submit/amend, inconclusive/dispute enqueue owner notice atomically, dedupe session/version/type/recipient.
In-app theo HEALTH preference; email chỉ HEALTH+EMAIL opt-in và outbox delivery đang bật. Không broadcast ảnh/GPS/allegation.
Gates chính xác nằm trong plan/ledger; focused không thay whole-Core. V lifecycle tests dùng real HTTP/DB + fake external file ports.
Chốt BE03/10/2026: focused253/253; whole Core2097total/2074PASS/23opt-in skip,0failure/0error,exit0.
Đã chạy lại cùng source khi chuẩn bị commit: gate `16dd1427fb6240b0859d1a0d9197feca`, kết thúc13:08:58 UTC,
cùng2097total/2074PASS/23skip và0failure/error. Đây là hồi quy working tree Core (có telemetry OBSERVE chưa thuộc lượt bàn giao A/V),
không phải nghiệm thu FE, deployment hay provider thật từ các ca bị skip.
Reviewer độc lập phát hiện3 khoảng hở purpose/receipt và1 immutable-list issue; đã tái hiện/sửa và chạy các gate trên.23API khớp MVC runtime, DTO/enum/ref contract.
Không thay source trong full gate; fixture V/reservation đã về0, JVM test đã thoát và reviewer đã đóng. Trạng thái commit/push phải đối chiếu Git, không suy từ gate test.
A7 đã có evidence storage/scanner/gateway thật riêng, không phải verification thực địa hay deployment activation.

Trước khi FE gọi API trên môi trường dùng chung: deploy/rebuild Core chứa code V, áp Flyway84–88 qua quy trình bình thường,
không sửa migration đã áp hoặc dùng seed để dựng VERIFIED. PHOTO/DUAL cần attachment capability đang bật và dependencies sẵn sàng.
Không tự bật deployment/scan workers, thay .env hoặc migrate DB dev chỉ để chạy gate test.

Tự chạy BE từ repo root bằng runner có sẵn, PostgreSQL test55432/Redis test16379 (không DB dev):

```powershell
pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run -Tests 'Vaccination*,VaccineReconciliation*,HealthVaccinationIntegrationTest,SyncPushIntegrationTest,AgentActionDraftIntegrationTest'
# Hồi quy toàn Core, provider thật vẫn opt-in:
pwsh -NoProfile -File services/core-service/scripts/test-attachments.ps1 -Run -Tests '*'
```

Runner dùng schema attachment_a1_verify/Redis15, tắt provider/email delivery mặc định; test evidence bật capability bằng fixture với fake external ports.
Không mở hoặc chia sẻ raw Maven/MockMvc/JUnit logs (có thể chứa JWT test); báo cáo summary exit.json/counts không phải credential.

FE/mobile còn kiểm tra assignment/reviewer UI, camera/picker, upload/scanpoll, offline queue/lost response/version conflict/download authorization.
Owner/thú y còn xác nhận quy trình đếm thuốc/nhãn/vỏ lọ/đánh dấu bò/kiểm tra ngẫu nhiên thực tế.
Mẫu3/27, ảnh/ledger không bảo đảm phát hiện mọi fraud, không tự suy sốt hoặc yêu cầu tái tiêm. Không commit/push/bật deployment từ tài liệu này.
