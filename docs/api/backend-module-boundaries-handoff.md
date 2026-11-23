# Bàn giao tổ chức module backend — 23/10/2026

## Phạm vi

Giữ Core là modular monolith, Vision là service riêng. Không thêm MQ,
microservice hoặc áp đặt Clean Architecture. Bản bàn giao này đi cùng
[hardening backend](backend-architecture-hardening-handoff.md), không thay thế
[OpenAPI](openapi-core-v1.yaml).

REST payload, error code, quota, receipt/replay và cơ chế phê duyệt hiện có
được giữ nguyên. FE không cần đổi payload vì việc di chuyển package Java.
Hai API payment recovery trong contract riêng chỉ dành SUPER_ADMIN.

## Ownership và thư mục

| Phần | Tổ chức hiện tại |
|---|---|
| Guard, replay, thời gian | `common.command`, `common.time`; giữ bean `cattleCommandGuard` và clock provider hiện có |
| Journal | Cattle/Catalog/Operations sở hữu port; Sync cung cấp adapter trong cùng transaction |
| Proposal/tool | `business_tool` sở hữu read/proposal/execution; Agent/MCP giữ admission và authority theo nguồn |
| Agent | `api`, `dialogue`, `planning`, `advice` |
| Sync | `ack`, `bootstrap`, `changes`, `cursor`, `device`, `journal`, `push`, `retention`, `scope` |
| Diagnosis | `api`, `workflow`, `image`, `cleanup` |
| Attachment | `api`, `web`, `internal`, `spi`; Support/Communication sở hữu ACL/link adapter |
| Tài khoản và gói | Auth sở hữu account/membership/session API; Farm sở hữu enrollment/capacity SPI; Subscription triển khai chính sách |
| Nhập bò | Cattle sở hữu intake-effects SPI; Operations giữ thứ tự expense trước batch history |

Không cơ học tạo controller/service/repository/entity cho mọi package. Helper
và state nội bộ vẫn package-private; các test cần quyền package được giữ cùng
cohort production. Các test khác nằm trong `architecture`, `contract`,
`integration` theo tính năng; fixture dùng thực sự ở nhiều nhóm nằm trong
`testsupport`. Tên test, opt-in, lifecycle và cleanup được giữ nguyên.

## Kiểm chứng trên cùng snapshot source

- Core clean full suite và 12 local rerun: **546 suite, 3.461 case**;
  **3.437 pass, 24 opt-in cũ, 0 failure/error**. Không mất test case hay thêm skip;
  giữ đủ 3.453 leaf identity đã có trong các lượt kiểm chứng trước.
- Build Core executable/standalone validator; chạy Redis throttle, FastAPI
  loopback và parser JAR thật đều đạt.
- Source architecture 12/12; bytecode kiểm cả generic/method body và không
  cho chu trình domain. Hai SCC domain ban đầu đã được loại bỏ.
- AI: 85 service test, 4 installed-runtime test, wheel/sdist và ONNX smoke.
  Backup fixture 41/41; CI runner 23/23; Compose render 5/5 đều đạt.
- Một reviewer độc lập kiểm combined tracked/untracked changes, không phát
  hiện finding actionable cần sửa. Không suy điều này thành chứng nhận an toàn
  toàn hệ thống hoặc bằng chứng hiệu năng tải thực tế.

24 opt-in còn lại thuộc provider/scanner/gateway thật, workload/benchmark,
demo và operator fixture; chúng không được tính là đã chạy. FE/mobile,
provider thật, production/HA và load test vẫn nghiệm thu riêng. Không đọc
dotenv/provider/operator secret; credential DB test chỉ dùng trong bộ nhớ.

## Giới hạn kiến trúc có chủ đích

`common` vẫn có tenant/security/error kernel: TenantContext dùng FarmRole;
TenantAccessPolicy dùng User, Farm entity và FarmMembershipRepository;
RateLimitAspect dùng User; GlobalExceptionHandler nhận WorkTimeConflictException.
Source guard giới hạn đúng sáu import đã duyệt. FarmMembership giữ JPA User
reference; HealthRepository vẫn đọc CattleRepository/CattleDtos.Status.
Không coi graph domain không có chu trình là khả năng deploy độc lập.

## Vận hành và rollback

Phần hardening đi kèm có Flyway V113/V114 và các biến payment recovery/reminder
đã nêu trong tài liệu hardening. Riêng refactor module không thêm migration
hoặc runtime dependency. Không tự bật production hay chạy migration từ lượt
bàn giao Git này.

Rollback bằng artifact ứng dụng trước, giữ schema/journal/audit; đọc lưu ý
rollback worker trong tài liệu hardening. Khi đổi artifact có MCP session,
drain/restart node theo chính sách hiện có; không hứa giữ session trong bộ nhớ.

CI sử dụng `tools/ci/backend_gates.py` trên clean checkout với dịch vụ test riêng;
Core/contract gate không nạp dotenv local. Không phụ thuộc script hoặc báo cáo
trong `tmp/` để chạy CI. Không reset mixed working tree để rollback một phần.
