# SmartCattle — Đối soát và kiểm chứng tiêm phòng

Ngày: 02/10/2026. Trạng thái: **spec đã được chủ dự án duyệt; chưa triển khai**.

Phụ thuộc nền [attachment trong Core](2026-10-02-shared-attachments-design.md).
Spec và baseline đã duyệt: đối soát thuốc + kiểm tra ngẫu nhiên trước; bổ sung ảnh/
xác nhận và cảnh báo theo các lát cắt sau. Đây không phải hệ thống chứng minh
tuyệt đối đã tiêm hoặc đánh giá hiệu lực vaccine; chưa triển khai/test.

## 1. Mục tiêu và hiện trạng

Chủ trại kiểm soát được vật tư đã giao, kết quả báo tiêm và kiểm tra độc lập;
worker có quy trình ghi nhận nhanh, kể cả mất mạng. Bằng chứng bất thường phải
dẫn tới review có audit, không tự gán tội gian lận hoặc ra chỉ định y tế.

Hiện tại `VaccinationService.createRecord` đã kiểm tra tenant/cattle/time,
schedule-target-assignee, chống tiêm trùng target và ghi record/target/progress/
work/sync/audit/receipt atomic. `VaccinationDtos.RecordRequest` có vaccineLot,
dosage text, reaction/note nhưng chưa có lượng định lượng, file hay verification.
`SyncPushWorker` gọi cùng createRecord cho `VACCINATION_RECORD_CREATE`.

Không thay thế các guard/receipt hiện có, không parse tự động dosage text thành
số liều. Không thêm full inventory/pharmacy/procurement module trong lượt này.

## 2. Tách báo tiêm khỏi kiểm chứng

Giữ ý nghĩa hiện tại của record và target COMPLETED: **người có quyền báo đã
thực hiện và server nhận thành công**, không mặc nhiên đã được kiểm tra độc lập.
Schedule/work completion cũ không bị đảo lại chỉ vì thiếu ảnh/chưa kiểm chứng.

Thêm projection verification riêng:

- Record: `LEGACY_UNVERIFIED`, `NOT_REQUIRED`, `PENDING_REVIEW`, `VERIFIED`,
  `DISPUTED`. Dữ liệu trước activation là LEGACY_UNVERIFIED, không auto VERIFIED.
- Đợt kiểm chứng: `DRAFT`, `OPEN`, `SUBMITTED`, `UNDER_REVIEW`, `ACCEPTED`,
  `DISPUTED`, `CANCELLED`.
- Policy snapshot của đợt: chế độ evidence, tỷ lệ kiểm tra và yêu cầu reviewer,
  khóa khi OPEN. Owner sửa policy sau này không làm thay đổi đợt đang thực hiện.

VERIFIED chỉ dành cho từng record đã có xác nhận độc lập đạt yêu cầu. Session
ACCEPTED không tự biến mọi record ngoài mẫu thành VERIFIED; các record không
được chọn kiểm theo policy là NOT_REQUIRED, không phải bằng chứng đã tiêm.
Trước khi chốt mẫu, record thuộc đợt kiểm chứng giữ PENDING_REVIEW.

Không xóa/sửa bằng chứng gốc khi dispute. Correction/review resolution là event
append-only có actor/time/reason; không tự reset target về PENDING, gọi AI để
phán quyết hoặc tạo lịch tiêm lại. Tái tiêm là quyết định thú y/nghiệp vụ riêng.

## 3. Đợt thực hiện và vật tư

Tạo `vaccination_execution_sessions` thuộc đúng farm/schedule, assignee và thời
gian mở/chốt; có UUID riêng vì một schedule có thể thực hiện nhiều ngày/đợt.
Mỗi actual record có thể liên kết tối đa một execution session. Ad-hoc record
vẫn được ghi theo contract cũ; owner có thể mở session ad-hoc cùng policy.
Mỗi session cố định một sản phẩm/định nghĩa vaccine; có thể dùng nhiều lô đúng
sản phẩm. Session không có actual record phải hủy/đóng có đối soát vật tư, không
được ACCEPTED bằng việc kiểm tra một tập mẫu rỗng.

Các bảng bổ sung theo miền: vaccine lot metadata theo farm, movement ledger của
session, record dose allocation, verification/evidence links, review samples và
audit events. Dùng composite tenant FK/unique/version; migration ID chọn theo
head thực tế lúc triển khai, không sửa migration đã áp.

Lot metadata: product identity, lot number, expiry LocalDate, unit `ML`/`DOSE`,
label-dose reference do owner/thú y nhập, opened/mixed business time khi phù hợp.
Không suy ra 30 liều chỉ từ ảnh nhãn hoặc coi hai lô cùng tên là cùng sản phẩm.

Đối soát theo **từng lô + đơn vị thống nhất**, dùng BigDecimal không floating point:

```text
Lượng giao cho đợt = lượng ghi đã dùng + lượng trả còn dùng được
                   + lượng hủy/không dùng được + hao hụt có lý do
```

- Owner ghi giao/nhận trả và xác nhận vật tư; worker ghi sử dụng/hao hụt; không
  cho cùng actor tự xác nhận việc do mình kê khai.
- Mọi movement có actor/occurredAt LocalDateTime/recordedAt Instant, quantity,
  unit, lot, reason và receipt. Correction bằng compensating event, không edit
  movement đã chốt. Tổng return/discard/used không được vượt lượng giao.
- Ban đầu yêu cầu cân bằng định lượng chính xác trong đơn vị đã chọn; hao hụt
  được ghi riêng có lý do/xác nhận, không tự bỏ qua sai lệch bằng tolerance ngầm.
- Dùng từng con ghi quantity allocation theo lô; có thể nhiều allocation nếu
  thực tế đổi lọ. Tổng used của ledger được tính từ allocations, không nhập
  một số tổng tách rời để làm đẹp đối soát.
- Cùng đơn vị DOSE thì số lượng phân bổ phải theo dose definition của sản phẩm;
  ML không tự đổi thành số con. Liều chưa cấu trúc/không thể đối soát vẫn có
  medical record nhưng đợt chưa được ACCEPTED.
- Owner xem vial label trước/sau, hạn dùng, tình trạng vỏ lọ và người nhận vật
  tư. Ảnh không chứng minh thuốc đã được tiêm thay vì bỏ đi; phiếu đối soát là
  kiểm soát quy trình, không bảo đảm chống mọi hình thức thông đồng.
- Không bắt buộc nhập lại thuốc dư vào kho. Việc tiếp tục sử dụng sau mở/pha
  phải theo nhãn và hướng dẫn thú y; thuốc không dùng được ghi discard có lý do.

## 4. Evidence và trường hợp offline

Ba policy theo session, owner chọn trước khi OPEN:

| Mode | Yêu cầu để nghiệm thu |
| --- | --- |
| `BASIC` | Đối soát đầy đủ, sample review hoàn tất; ảnh theo nhu cầu |
| `PHOTO` | BASIC + ảnh nhãn/vỏ lọ cấp session, ảnh thẻ tai/dấu nhận diện cấp record |
| `DUAL_CONFIRMATION` | PHOTO + người được owner chỉ định xác nhận độc lập từng record |

Không tự chọn mode theo tên vaccine hoặc suy ra vaccine quan trọng bằng AI.
Default cho đợt mới BASIC; bật PHOTO/DUAL là lựa chọn có ảnh hưởng thao
tác cần owner chủ động. Legacy không bị áp policy mới hồi tố.

- Attachment JPEG/PNG đã READY, đúng purpose/farm/session/record và uploader
  hợp lệ. Không cho gắn ảnh chat/support làm bằng chứng qua việc đổi purpose.
- Ảnh thẻ tai/dấu sơn hỗ trợ đối chiếu thủ công; không hứa OCR tự nhận diện,
  sơn là chứng cứ tuyệt đối hoặc BE chứng minh ảnh chụp trực tiếp từ camera.
- Metadata capture gồm clientCaptureId, claimed capturedAt/position/accuracy/
  captureSource và serverReceivedAt UTC. Các claim client đều untrusted.
- Không ghi tọa độ/ảnh vào log hoặc audit text. V1 không thu GPS liên tục; GPS
  tùy chọn. Reviewer/owner có quyền xem metadata cần thiết, không công khai cho
  mọi participant chat hoặc SUPER_ADMIN qua endpoint quản trị nền tảng.
- Worker offline vẫn ghi medical record local; server hiện hành vẫn tạo record
  và progression atomic khi SyncPush hợp lệ. Upload evidence sau khi có record
  ID; ảnh thiếu/chưa scan là evidence pending, không tự đánh dấu fraud.
- Metadata e.g. `executionSessionId` trong create request là additive optional;
  tác vụ không gửi field mới tiếp tục theo policy tương thích. Review/acceptance
  là online owner command, không thêm quyền này vào worker sync allowlist.
- Chỉ SUBMITTED khi đã nhận đủ actual records, vật tư và evidence cần thiết;
  FE nhận checkpoint server, không coi queue local rỗng là submit thành công.
- Hash ảnh chính xác được BE tính để phát hiện reuse trong cùng farm/phạm vi
  kiểm chứng. Cảnh báo không trả thông tin trại khác. Near-duplicate/pHash là
  lát sau, chỉ là tín hiệu; không tự reject ảnh hoặc gọi AI Vision chẩn đoán.
- Chưa thêm video 3 giây: cần retention, codec/transcode, upload và moderation
  riêng. Camera-only/GPS/geofence cần nghiệm thu mobile và policy tương ứng.

## 5. Chọn mẫu và reviewer

Owner chốt cohort actual-record/cattle của session khi SUBMITTED trong transaction.
Backend chọn mẫu không lặp bằng nguồn random phù hợp, lưu ngay sample UUID/cattle/
record/policy version; submit retry trả **cùng mẫu**, không bốc lại.

Tỷ lệ khởi điểm 10%, `ceil(n * rate)`, ít nhất một con khi n > 0; owner
có thể chọn 1..100% trước OPEN. Đây là policy kiểm soát, không cam kết khả năng
phát hiện gian lận. Ví dụ kiểm 3/27 con khi chỉ có một con báo sai thì xác suất
chọn trúng khoảng 11,1%, không phải gần chắc chắn phát hiện.

- Worker thực hiện không được xem danh sách mẫu trước khi cohort chốt. Snapshot
  chỉ read/write bằng owner hoặc reviewer được chỉ định, không có API bốc lại.
- V1 reviewer là owner hoặc một ACTIVE membership được owner chỉ định cho đúng
  session, khác người thực hiện **từng record**. Nếu owner tự tiêm thì cần reviewer
  khác; không tự thông qua vì owner có quyền cao hơn.
- Designation reviewer không cấp role farm mới hoặc quyền admin; người đó chỉ
  thấy đúng session/sample cần review và không sửa medical data.
- Nếu reviewer/assignee nghỉ việc, owner thay reviewer bằng event audit; không
  đổi mẫu hoặc reset các kết quả đã ghi. Kết quả xác nhận phải kiểm quyền live.
- Kết quả sample: `CONFIRMED`, `INCONCLUSIVE`, `DISPUTED`, kèm cách kiểm tra,
  reviewer, thời gian quan sát và note/evidence. INCONCLUSIVE không tính là đạt.
- Một DISPUTED mở dispute cấp session, thông báo owner và chặn ACCEPTED; không
  phủ định toàn bộ vaccination history. Owner có thể mở rộng kiểm tra theo event
  có audit; không thay mẫu gốc để chọn lại cho thuận tiện.
- DUAL_CONFIRMATION yêu cầu độc lập mọi record ngoài sample policy; role/credentials
  thú y ngoài hệ thống và chữ ký số pháp lý không nằm trong v1. Có thể đính kèm
  giấy xác nhận do owner ghi nguồn, không tuyên bố đó là chữ ký số được kiểm chứng.

## 6. API và thông báo dự kiến

Base `/api/v1`, tenant scope hiện hành; response `ApiResponse`, pagination chuẩn,
command mới có Idempotency-Key/version và receipt. Chi tiết DTO/error mới được
chốt trong plan/OpenAPI sau duyệt spec.

- `/vaccination-execution-sessions`: POST tạo và GET list/detail theo quyền;
  fields farm-derived, optional scheduleId, assignee, policy, status/version.
- `/{id}/movements`: POST giao/trả/hủy/hao hụt theo quyền; record allocations
  cập nhật bằng command riêng có audit, không overwrite dosage/medical record cũ.
- `/{id}/submissions`: POST chốt cohort/vật tư và bốc mẫu atomic. Actual hợp lệ
  nhận sau submit có thể gắn qua amendment có owner review; không tự đưa vào mẫu
  cũ hoặc làm mất medical record vì delayed sync.
- `/{id}/samples`: GET cho owner/reviewer; `/{id}/reviews`: POST kết quả sample/
  dual confirmation, version và reference tới đúng record hiện hành.
- `/{id}/resolutions`: owner chốt ACCEPTED khi đối soát, evidence và review đủ;
  dispute resolution/cancellation/amendment phải có reason và không tự nghiệm thu.
- Evidence link endpoint theo record/session tái sử dụng attachment authorizer;
  không đưa file bytes vào SyncPush hoặc record response.

FK guard/vaccine definition/assignee/clinical chronology của createRecord vẫn
áp dụng. Lock order thống nhất farm -> schedule/session -> target/record -> lot/
movement -> review/receipt; không gọi R2 trong transaction. Cùng event không
phát notification/email trùng khi replay. Có version fence giữa submission,
allocation amendment và acceptance để không ACCEPTED từ dữ liệu đọc cũ.

Owner nhận notification nội bộ khi cần review, thiếu đối soát hoặc dispute;
không broadcast vị trí/ảnh/review allegation cho toàn trại. Email dùng module
hiện có khi đúng preference, không nhét file private/URL vào email.

## 7. Cảnh báo sau nền kiểm chứng

Chưa đặt ngưỡng cứng kiểu "18 con/2 phút" hoặc "4 giây/ảnh" làm fraud rule.
Đề xuất đầu tiên: exact duplicate image, allocation mismatch, evidence missing,
review mismatch. Speed/location/near-duplicate là bước sau với policy được
duyệt và dữ liệu đánh giá false positives.

- Không dùng giờ nhận upload để suy ra tốc độ tiêm nếu có batch offline.
- Client time/GPS chỉ là claim; không tự reject clinical record theo geofence.
  Farm hiện mới có country/province, chưa có farm boundary được xác minh.
- Dấu sơn chỉ hỗ trợ nhận diện; vật tư và hai người vẫn có thể thông đồng.
- Sốt sau tiêm không phải test chứng minh đã tiêm. Follow-up sức khỏe theo
  hướng dẫn thú y và UC health hiện có, không đặt ngưỡng bệnh hoặc tự chỉ định
  đo nhiệt/tái tiêm chỉ để chống gian lận.

## 8. Acceptance và gate bàn giao

Backend tests cần bao phủ: tenant/role/reviewer độc lập; legacy và text dosage;
multi-lot/unit/decimal/hao hụt và last allocation race; immutable cohort/sample
trước/sau replay; correction/amendment; delayed worker sync; accept-vs-review
race; evidence wrong resource/purpose; owner tự tiêm; reviewer bị revoke;
progression không bị reset/tái tiêm tự động; atomic receipt/audit/notification.

Migration giữ record/target/audit cũ, không invent VERIFIED, lot quantities hoặc
địa điểm. Hồi quy HealthVaccination, Work, SyncPush/SyncPull, notifications và
Agent tools liên quan; OpenAPI và projection mới không làm lộ evidence GPS.

FE/mobile test riêng: capture và offline queue, upload từng file, review UI/
sample visibility, uncertainty/GPS permissions, lost-response retry và owner
acceptance. Đánh giá ngoài trại bằng quy trình thực tế; không dùng passing test
BE để tuyên bố chống gian lận thực địa.

Review đặc biệt: BASIC default, rate 10%/min 1, reviewer chỉ định theo session,
ad-hoc/legacy, medical completion tách acceptance, và video/geofence ở bước sau.
Kế hoạch triển khai: [vaccination verification](../plans/2026-10-02-vaccination-verification-implementation.md).
Không thay `.env`, policy/quota, Auth roles, DB thực, canonical OpenAPI hoặc
commit/push trong lượt viết spec/plan. Baseline BASIC và 10%/min 1 đã được duyệt;
không dùng kết quả test BE để thay nghiệm thu thực địa.

Nguồn chính thức tham khảo 02/10/2026: [Nebraska BQA — Vaccine Care](https://beef.unl.edu/beefwatch/2023/best-practices-vaccinating-cattle-handling-vaccines-and-caring-animal-health/).
Hướng dẫn yêu cầu tuân thủ nhãn về bảo quản/liều dùng; một số vaccine sau pha
có thời gian sử dụng hạn chế. Spec không thay hướng dẫn của nhà sản xuất/thú y.
