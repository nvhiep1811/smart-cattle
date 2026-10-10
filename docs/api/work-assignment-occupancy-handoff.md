# Giao việc: khung giờ, chống trùng và lượt cho ăn

Base `/api/v1`; bearer JWT và `X-Farm-Id`. Command cần `Idempotency-Key`.
Các API lập lịch, sửa khung giờ, gộp/tách lượt và availability chỉ dành cho owner
của chính trang trại. Worker giữ quyền đọc/thực hiện việc được giao; không xem
availability của cả đội. SUPER_ADMIN không tự có quyền tác nghiệp.

## Khung giờ thực sự, không phải hạn hoàn thành

- STANDALONE: tạo phải gửi `scheduledAt`, **`busyUntil`**, `dueAt` và các field
  hiện hành. Khoảng bận là `[scheduledAt,busyUntil)`; `dueAt` là deadline độc lập,
  không được suy thành giờ kết thúc. Thời lượng dương, tối đa24h. Hai việc nối
  tiếp10:00–11:00 và11:00–12:00 không trùng.
- CARE và FEEDING: tạo phải có `durationMinutes`, số nguyên1..1440.
- VACCINATION: tạo phải có `scheduledTime` và `durationMinutes`; ngày không
  được ngầm chuyển thành lịch hẹn00:00.
- PATCH nguồn thay thời điểm/người nhận/thời lượng cần `expectedTimePlanVersion`
  lấy từ response nguồn. PATCH chỉ nội dung nghiệp vụ không cần field này.
  `expectedVersion` của task lifecycle, `expectedTimePlanVersion` của nguồn và
  version của round là ba loại khác nhau.
- Ngày giờ nghiệp vụ không có Z/offset, chính xác tối đa microsecond, năm1..9999.
  Audit vẫn UTC Instant. Hiện dùng OperationsClock chung (mặc định
  Asia/Ho_Chi_Minh), **chưa có múi giờ riêng theo từng trang trại**.

Ví dụ việc độc lập:

```json
{"title":"Kiểm tra hàng rào","scheduledAt":"2090-01-02T08:00:00","busyUntil":"2090-01-02T08:30:00","dueAt":"2090-01-02T17:00:00","priority":"NORMAL","assignedMembershipId":"<membership-uuid>"}
```

Khóa farm bao trùm command; analytic recurrence chặn cả lịch DAILY tương lai
chưa materialize. PostgreSQL GiST exclusion chặn thêm reservation cùng người
chồng giờ, kể cả hai command đồng thời. Extension `btree_gist` nằm trong schema
`smartcattle_extensions`, không tự di chuyển extension operator đã cài nơi khác.

## Dữ liệu cũ và kết quả đọc

Không đoán khung giờ cho dữ liệu cũ. Response nguồn có timing nullable;
`timePlanVersion=null` nghĩa là chưa có plan. Lần sửa đầu dùng version0, không
được áp dụng quy tắc này cho task thiếu lifecycle version.

Task có `timingState`, `timeSlotId`, `plannedStartsAt`, `plannedEndsAt`,
`timePlanVersion`, `executionRoundId`. Bốn trạng thái:

| State | FE cần hiển thị |
|---|---|
| UNSCHEDULED | Chưa có khung giờ xác định; yêu cầu owner bổ sung |
| RESERVED | Đã giữ khung giờ dự kiến |
| RELEASED | Lượt đã kết thúc; lịch DAILY tương lai vẫn có hiệu lực |
| REPLAN_REQUIRED | Cần owner lập lại; không tự giành lại slot đã thả |

`PATCH /work-tasks/time-plans/{sourceType}/{sourceId}` nhận `expectedVersion`
và field theo loại: STANDALONE `busyUntil`; CARE `durationMinutes`; FEEDING
`durationMinutes+effectiveFrom`; VACCINATION `durationMinutes+scheduledTime`
nếu giờ cũ chưa biết. Lịch sử terminal không bị ghi đè. Nhánh nguồn thuộc
round phải tách rõ ràng trước sửa riêng. Chọn giờ khác nếu định danh occurrence
đó đã thuộc task lịch sử terminal, không tự mở lại task đã hủy.

Online GET/list task tính `deadlineOverdue`, `executionOverrun`, `evaluatedAt`.
Overrun chỉ cảnh báo task IN_PROGRESS qua planned end; không tự kéo dài slot,
kết thúc việc hoặc cấm ghi nhận thực tế/Sync khi làm trễ.

## Availability và xử lý409

`GET /work-tasks/availability?startsAt&endsAt&searchUntil&membershipId&page&size`.
Khoảng yêu cầu<=24h; searchUntil chứa đủ khoảng và<=startsAt+31ngày. Page>=0,
size1..100; page trả `items` và metadata `page`. Không truyền membership thì
phân trang các thành viên active, tài khoản enabled trong trại.

Mỗi item có `state=AVAILABLE|CONFLICT|UNVERIFIED`, `availabilityVerified`,
`busy`, `busyTotal`, `busyTruncated`, `unknownSources`, `unknownTotal`,
`unknownTruncated`, `nextFreeStart`. Danh sách minh họa cap50; quyết định và
gợi ý dùng toàn bộ dữ liệu, không dùng cap để cho qua. Gợi ý phải chứa đủ thời
lượng, tính cả việc từ ngày trước kéo qua nửa đêm. Không có lịch xác định hoặc
vượt guard tài nguyên thì không được khẳng định rảnh.

`editingSourceType` và `editingSourceId` phải đi cùng và thuộc trại. Chỉ loại
chính nguồn đang sửa, không loại cả round/những việc khác của người nhận.
Preflight không giữ chỗ: command vẫn kiểm lại. HTTP409:

- `WORK_TASK_TIME_CONFLICT`: khung giờ giao nhau.
- `WORK_TASK_TIME_UNVERIFIED`: có lịch chưa xác định/cần lập lại.
- `CONFLICT`: version cũ, lịch sử đã thực hiện hoặc điều kiện nghiệp vụ đổi.

FE refetch nguồn/task/round và yêu cầu người dùng quyết định, không tự overwrite.
Detail timing conflict farm-scoped, gồm membershipId, requested(nullable),
sources(cap50), reason. Không hiển thị SQL/constraint thô.

## Gộp và tách lượt cho ăn

`POST /work-tasks/execution-rounds`: `feedingScheduleIds`2..20, map
`expectedPlanVersions` có đủ mỗi ID, `effectiveFrom`, `assignedMembershipId`.
Nguồn phải có Rule giống hệt nhau và tương thích người nhận; có thể gán các
nguồn chưa có người vào cùng lượt. Một round có một reservation thật, không
có cờ `allowParallel` bỏ kiểm tra. Việc khác vẫn gây409.

`GET /work-tasks/execution-rounds/{id}` trả `{round,plans}` để lấy lại version.
`POST /work-tasks/execution-rounds/{id}/split`: `expectedVersion`, `effectiveFrom`,
`placements` chứa **toàn bộ** nguồn với `feedingScheduleId`,
`expectedPlanVersion`, `assignedMembershipId`, `scheduledTime`, `durationMinutes`.
Không cho split một phần; tất cả placement cùng tham gia kiểm tra/rollback.
Nếu một child đã hủy, vẫn gửi ID/version và giữ nguyên người nhận, giờ,
thời lượng của child đó: server chỉ tách liên kết round, không hồi sinh/sửa
lịch hủy. Các child còn hoạt động được chuyển theo placement mới. Nếu có
occurrence đã thực hiện từ effectiveFrom trở đi, toàn bộ split vẫn bị từ chối.
Chỉ replan occurrence tương lai chưa thực hiện; prior approved history được giữ.
Round sau split có version mới và GET có thể trả plans rỗng (không còn gắn hiện tại).

## Materialize, actual, Agent và offline

Materialize giữ task nghiệp vụ ngay cả khi không reserve được, kèm timing state
và diagnostics (`issuesTotal`, `diagnosticsTruncated`, `diagnostics`cap50).
Không nuốt lỗi DB hạ tầng. Exclusion fallback rollback riêng insert slot rồi
lưu evidence, không làm hỏng cả transaction hoặc bỏ các item sau.

Actual completion thả đúng lượt; round chỉ thả sau khi mọi nguồn con đã xong,
kể cả nguồn chưa có task. Void/reopen không tự reserve lại; owner sửa rõ ràng.
Receipt replay giữ response gốc nhưng vẫn kiểm quyền/assignment hiện hành.

Agent yêu cầu người dùng nêu duration/clock/busyUntil; thiếu thì hỏi thêm,
không bịa thời lượng. Proposal chưa chạy cũ thiếu timing vẫn đọc được nhưng
confirm/execute báo cần tạo lại. Confirm không giữ slot; execute kiểm lại sau
khóa farm. Proposal đã SUCCEEDED replay đúng kết quả cũ, không chạy provider
hay command lại. Nhánh provider I/O không nằm trong transaction giữ khóa.
Giờ kết thúc phải được nêu bằng vai trò kết thúc/khoảng thực hiện, kể cả khi
trùng với deadline; chỉ nêu bắt đầu và hạn hoàn thành chưa đủ. Agent ghi actual
cho occurrence cũ kiểm cùng lịch sử giờ/người nhận với writer, không lấy clock
hay assignment mới nhất để bác bỏ dữ liệu hợp lệ trước ngày hiệu lực đổi lịch.

Sync snapshot và change-log có planned facts/nguồn duration/version/clock/round
additive. Journal cũ không rewrite. **Không lưu** dynamic warning flags trong
Sync; FE có thể tự hiển thị theo captured bounds và đồng bộ giờ khi online.
Không bổ sung offline schedule-create/PATCH. Các actual/lifecycle hiện có vẫn
được push khi trễ, với guard quyền/assignment/version như cũ.

## Kiểm chứng và phần FE/mobile còn lại

Test sử dụng PostgreSQL riêng `smartcattle-phase2c-pg` tại127.0.0.1:15432 và
Redis test tại16379; port55432 bị Windows excluded range. Volume/dữ liệu giữ
nguyên; container cũ dừng được giữ làm recovery, không đổi .env/dev/prod.
Hai container PostgreSQL dùng cùng volume; **không bật container recovery
đồng thời với container test đang chạy**.
Các gate và ruling nằm trong ledger local `tmp/work-assignment-occupancy-20261010/`.
Không dùng provider thật hoặc bật production migration chỉ để nghiệm thu test.

Runner được bàn giao tại `tools/ci/backend_gates.py`. Trên **checkout test sạch,
không có .env**, với PostgreSQL `smartcattle_test` và Redis test riêng tại16379:

```powershell
python tools/ci/backend_gates.py core --isolated-services --postgres-port 15432 --test-credentials-from-env
```

Operator nạp `SMARTCATTLE_TEST_DB_USERNAME` và `SMARTCATTLE_TEST_DB_PASSWORD`
vào process từ cấu hình test được bảo vệ; không dán credential vào tài liệu/chat.
Runner CI giả định Redis test không có mật khẩu, không dùng credential dev.
Port mặc định CI vẫn là55432;15432 phải opt-in rõ ràng. Không xóa/đổi .env
của workspace đang phát triển để chạy runner này. Gate local trong lượt này
dùng helper riêng, nạp credential hai container test trong bộ nhớ và không
đọc .env; helper/log local không phải artifact FE cần tích hợp.

### Kết quả kiểm chứng backend ngày 10/10/2026

- Full Core `verify` trên môi trường test riêng: 2.512 test, 0 failure,
  0 error, 25 skip opt-in; `BUILD SUCCESS`, exit0. Bao gồm các migration,
  source/lifecycle, Agent/Sync, phân quyền, concurrency, rollback và E2E.
- Gate hồi quy tập trung sau sửa review: 106/106, không failure/error/skip.
- JAR đóng gói mới được kiểm tra riêng bằng `AttachmentValidatorArtifactTest`:
  1/1, không skip; kiểm cả Core executable và parser classifier cùng PNG/JPEG/PDF.
- Python CI runner: 23/23; architecture boundary: 3/3.
- Một reviewer độc lập read-only rà toàn bộ diff; bốn finding Important đã
  được tái hiện RED rồi sửa và chạy regression. Không có lượt review độc lập
  thứ hai cho các bản sửa; gate cuối được người triển khai chạy sau sửa.

25 ca opt-in bỏ qua gồm provider/gateway/scanner/scope/smoke thật, workload,
seed demo, restore fixture và retention benchmark. Không suy kết quả trên
thành nghiệm thu provider, restore hoặc triển khai production. Bằng chứng
local: `core-full-verify-final.log`, `review-fix-boundaries.log`,
`packaged-validator-final.log` trong thư mục ledger đã nêu.

FE/mobile vẫn cần nghiệm thu calendar ngày/qua đêm, drag lịch nguồn thật,
legacy repair, group/split, preflight stale,409/version refetch, actual làm trễ,
offline replay/bootstrap/refresh và hiển thị giờ nhất quán. Chưa triển khai
ca làm/nghỉ phép/thời gian di chuyển hay farm timezone riêng; không xem lượt
kiểm chứng backend là nghiệm thu UI/mobile hoặc deployment.
