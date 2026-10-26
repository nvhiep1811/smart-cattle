# UC29 — Thông báo lịch chưa phân công và sức khỏe

Bổ sung vào inbox hiện có; không thêm endpoint hoặc quyền truy cập dữ liệu.
GET `/api/v1/notifications` và PATCH `/api/v1/notifications/{id}/read`
tiếp tục dùng token và `X-Farm-Id` của người nhận.

## Loại thông báo và điều hướng FE

| Sự kiện | type / priority | relatedResourceType | Trang chi tiết |
|---|---|---|---|
| Lịch cho ăn chưa phân công | SCHEDULE / NORMAL | FEEDING_SCHEDULE | `/feeding-schedules/{id}` |
| Lịch chăm sóc chưa phân công | SCHEDULE / NORMAL | CARE_SCHEDULE | `/care-schedules/{id}` |
| Lịch tiêm phòng chưa phân công | SCHEDULE / NORMAL | VACCINATION_SCHEDULE | `/vaccination-schedules/{id}` |
| Hồ sơ sức khỏe mới | HEALTH / HIGH nếu SEVERE, còn lại NORMAL | HEALTH_RECORD | `/health-records/{id}` |

Các đường dẫn trên là API resource (thêm prefix `/api/v1`), không quy định router UI.
`relatedResourceId` là ID lịch/hồ sơ, **không phải** ID bò hoặc work task.
Thông báo WORK_TASK đã có không đổi. Khi mở chi tiết vẫn kiểm tra quyền hiện tại.

## Quy tắc

Các quy tắc phần này áp dụng các lịch chưa phân công và hồ sơ sức khỏe trong bảng trên.
Notice kiểm chứng tiêm phòng dùng resource và preference riêng như mục bổ sung bên dưới.

- Chỉ Chủ trang trại ACTIVE, tài khoản enabled, trang trại ACTIVE nhận các sự kiện
  mới này. Không phát cho mọi nhân viên hay Quản trị viên hệ thống.
- Chưa có tùy chọn: mặc định nhận. Nếu đã cấu hình, cần bật đúng SCHEDULE/HEALTH
  và IN_APP. Giờ yên lặng không trì hoãn inbox thụ động. Không gửi email/push.

- Lịch chưa phân công: `assignedMembershipId=null`, trạng thái PLANNED hoặc
  IN_PROGRESS. Dùng cửa sổ nhắc hiện có `[now, now + leadMinutes]` (mặc định 30 phút),
  đọc giờ sau khi khóa farm; không gửi bù quá hạn.
- Cho ăn: mỗi lần lặp trong ngày bắt đầu/kết thúc; không nhắc occurrence đã có
  nhật ký ACTIVE. Chăm sóc: không nhắc lịch đã có bản ghi thực hiện.
- Tiêm phòng: cần còn đối tượng selected ở PENDING/POSTPONED. Vì lịch hiện chỉ lưu
  ngày, mốc nhắc giữ nguyên 00:00 theo múi giờ nghiệp vụ của hệ thống. Đây không
  phải giờ tiêm thực tế và chưa có cấu hình giờ nhắc riêng theo người dùng.
- Mỗi người/lịch/thời điểm được nhắc một lần, bảo vệ bằng unique index DB. Đổi giờ
  có thể tạo lần nhắc mới. Thông báo cũ giữ nguyên như lịch sử.
- Sức khỏe: phát khi tạo hồ sơ thành công, cùng transaction; lấy severity đã lưu,
  không suy luận ngưỡng bệnh từ nhiệt độ/ảnh. MILD và MODERATE là NORMAL, SEVERE là
  HIGH. Thông báo chỉ tóm tắt mức độ; chi tiết triệu chứng nằm trong hồ sơ được
  bảo vệ quyền truy cập. Không phải chẩn đoán hay chỉ định điều trị.
- Idempotent replay không tạo lại sự kiện. Rollback không để lại notification.
  Không backfill hồ sơ cũ hoặc gửi bù HEALTH sau khi bật lại preference.

## Triển khai và kiểm thử UI còn lại

Flyway V58 mở rộng constraint reminder và thêm index sức khỏe/chưa phân công;
không sửa các migration đã áp dụng. API response giữ nguyên, không cần payload mới.
Scheduler dùng cấu hình hiện có tại [nhắc lịch](phase2c1d-work-reminders.md).

FE cần kiểm thử hiển thị HIGH/NORMAL, điều hướng bốn resource mới, đọc/unread,
đổi trang trại và dữ liệu cập nhật qua cơ chế lấy inbox hiện có. Không suy diễn từ
test backend rằng đã kiểm chứng UI, push/email, tải lớn hoặc giao nhận realtime.

UC27/28 bổ sung thông báo WORK cho assignee khi tạo/giao lại việc độc lập và cho
owner khi worker hoàn thành; không thông báo từng lần cập nhật phần trăm.
Nhắc việc đã giao xét cả PLANNED và IN_PROGRESS, giữ dedup/cửa sổ hiện tại.
Chi tiết API và phạm vi quyền: [UC27/28](uc27-28-work-lifecycle.md).

## Đối chiếu nguồn phát hiện có (29/09/2026)

| Nguồn | Người nhận / phạm vi | Điều kiện phát |
|---|---|---|
| Giao hoặc đổi người thực hiện công việc | Thành viên được giao trong trang trại | Tạo hoặc đổi assignee; không phát lại khi replay hay chỉ đổi trạng thái |
| Công việc đã giao sắp đến hạn | Thành viên được giao | Cửa sổ nhắc và khóa trang trại; chống trùng theo công việc/mốc giờ |
| Lịch chưa giao sắp đến hạn | Chủ trang trại | Cho ăn, chăm sóc, tiêm phòng; điều kiện chi tiết ở trên |
| Nhân viên hoàn thành công việc độc lập | Chủ trang trại khác người thực hiện | Sau khi lưu kết quả; không phát cho cập nhật tiến độ |
| Hồ sơ sức khỏe mới | Chủ trang trại | Mức ưu tiên từ severity đã ghi nhận; chống trùng |
| Admin phản hồi/đổi trạng thái ticket | Người tạo ticket còn quyền trong trang trại | SYSTEM/IN_APP; không chứa nội dung trao đổi riêng trong thông báo |

Tất cả nguồn trên kiểm tra tài khoản, membership/trang trại đang hoạt động và
preference đúng loại + IN_APP; thông báo trong inbox là lịch sử nên không bị
thu hồi khi preference đổi. Inbox nền tảng (`farmId=null`) đã hỗ trợ người nhận
cụ thể, nhưng hiện **không có sự kiện nền tảng được duyệt để tự động phát**;
không tự suy diễn việc thiếu producer nền tảng thành yêu cầu gửi thông báo cho
mọi SUPER_ADMIN. Đây là giới hạn phạm vi, không phải bằng chứng đã kiểm thử UI.

## Bổ sung: notice kiểm chứng tiêm phòng

Đọc [handoff](core-vaccination-verification-handoff.md). Notice có type HEALTH, priority NORMAL,
relatedResourceType VACCINATION_SESSION; relatedResourceId mở `/vaccination-execution-sessions/{id}`,
không phải vaccination schedule/actual ID. API đích tiếp tục kiểm tra quyền private hiện hành.
Chỉ owner ACTIVE, enabled/email verified, không có platform role nhận notice; không phát cho worker/admin.
Submit/amend hoặc review inconclusive/dispute enqueue cùng transaction, dedupe session/version/type/recipient.
In-app mặc định khi chưa có preference; nếu đã cấu hình cần HEALTH+IN_APP.
Riêng notice này có email opt-in HEALTH+EMAIL qua outbox delivery đang bật; không gửi ảnh/GPS/nội dung review hoặc allegation.
Đây là ngoại lệ bổ sung cho notice V, không đổi chính sách email/push của các lịch/health record UC29 phía trên.
