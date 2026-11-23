# Backend — services/core-service (Spring Boot, Java 21)

Đọc thêm `.agents/skills/spring-boot-best-practices/SKILL.md` và `.agents/skills/owasp-api-security/SKILL.md`. Phiên bản thư viện: xem `pom.xml`, không đoán từ ví dụ trên mạng.

## Cấu trúc

- `com.smartcattle.core_service.common` — `ApiResponse`, `exception` (`AppException`, `ErrorCode`, `GlobalExceptionHandler`), `command/FarmCommandGuard`, `tenant/TenantContext`, `time`.
- `com.smartcattle.core_service.domain.<feature>` — mỗi nghiệp vụ một gói: `attachment`, `cattle`, `farm`, `notifications`, `operations` (`work`, `feed`, `inventory`, `careplan`, `acceptance`, …), `support`, `agent`, … Gói con theo trách nhiệm thật, **không** tự tạo thư mục controller/service/repository cho đẹp.
- Module khác chỉ được dùng **API công khai** của module chủ (ví dụ `notifications.api.WorkNotifications`, `attachment.api.*`), không với vào `internal`/repository của nhau. Các test kiến trúc trong `src/test/java/.../architecture/` (`BackendArchitectureTest`, `*BoundaryTest`) sẽ bắt lỗi này — chạy chúng khi đổi phụ thuộc giữa gói.
- Lớp chỉ dùng trong gói: để package-private (như `FeedChecks`). DTO là `record` gom trong `<Feature>Dtos`.

## Mẫu một lệnh ghi (write command)

```java
@Transactional
public DayItem assign(UUID farm, String key, AssignRequest r) {
    return guard.execute(farm, /*ownerOnly*/ true, "POST", "/care-plans/day/assign", key, r, DayItem.class, () -> {
        // kiểm tra nghiệp vụ, ghi DB, ghi audit/sync/thông báo
        return result;
    });
}
```

- `FarmCommandGuard.execute(...)`: khoá trại (`SELECT … FOR UPDATE`), kiểm vai trò, lưu biên nhận theo `Idempotency-Key` → gửi lại cùng key trả kết quả cũ. Lệnh ghi qua REST **phải** có key (client gửi header `Idempotency-Key`).
- Lệnh không cần idempotent nhưng cần khoá: `UUID actor = guard.lock(farm, ownerOnly)`. Chỉ đọc: `guard.authorize(farm, ownerOnly)`.
- Gọi lồng một lệnh `execute` khác trong cùng giao dịch được (khoá cùng giao dịch dùng lại), dùng key cố định theo đối tượng (ví dụ `"work-task-feed:" + taskId`) để không ghi hai lần.
- Hàm chỉ được gọi khi đã có giao dịch bên ngoài: `@Transactional(propagation = Propagation.MANDATORY)`.

## Lỗi và mã trả về

- Ném `new AppException(ErrorCode.X, "Short English reason")`. Hay dùng: `INVALID_INPUT` (400), `RESOURCE_NOT_FOUND` (404), `CONFLICT` (409), `FORBIDDEN` (403).
- Trong `operations`: `OperationsPolicy.valid(cond, msg)` → 400; `available(cond, msg)` → 409.
- Đối tượng không thuộc trang trại đang chọn, hoặc người không được xem → **404** (không lộ là có tồn tại).
- Controller mỏng: nhận `@RequestHeader("X-Farm-Id") UUID farm`, `@Valid @RequestBody`, trả `ApiResponse.ok(service.x(...))`. Không đặt logic nghiệp vụ ở controller, không trả JPA entity.

## Truy vấn

- Phần lớn module dùng `JdbcTemplate` với text block SQL, luôn có `farm_id = ?` trong điều kiện (chống BOLA).
- JSONB: ghi `?::jsonb` với chuỗi từ `ObjectMapper`; đọc bằng `TypeReference`.
- So sánh giờ trong JSON: ép kiểu (`(t->>'time')::time = ?::time`) — dữ liệu có thể lưu `06:00` hoặc `06:00:00`.

## Migration (Flyway)

- File mới: `V<số tiếp theo>__<mo_ta_ngan>.sql`. Trước khi chọn số: xem số lớn nhất hiện có (`ls … | sort -V | tail`) **và** trên các nhánh của đồng đội (`git fetch` rồi xem `origin/*`) vì số hay bị trùng.
- Không sửa/xoá migration đã chạy. Đổi ý → migration mới.
- Ràng buộc đầy đủ: `NOT NULL`, `CHECK`, khoá ngoại theo cặp `(farm_id, id)` khi bảng cha có unique `(farm_id, id)`.
- Comment đầu file nói ngắn gọn bảng/cột dùng để làm gì.

## Thông báo, đồng bộ, audit

- Thông báo đi qua `notifications.api.*` (ví dụ `WorkNotifications`); repository cài đặt dùng `INSERT … SELECT` theo vai trò và tôn trọng `notification_preferences`.
- Ghi vào sổ nghiệp vụ có sẵn bằng service của module đó (ví dụ `FeedService.createLog`) để chi phí, audit, sync đi kèm — không `INSERT` thẳng vào bảng của module khác.

## Test tích hợp

- `@SpringBootTest` + `@AutoConfigureMockMvc`, mỗi lớp test **schema riêng**:
  `properties = {"spring.flyway.default-schema=<ten>_verify", "spring.jpa.properties.hibernate.default_schema=<ten>_verify", "spring.datasource.hikari.schema=<ten>_verify", ...}`. Không dùng chung schema của lớp khác.
- Tạo chủ trại qua `POST /test/farms` (fixture `VerifiedFarmTestFixtureController`), mỗi actor một `remoteAddr` riêng (rate limit tính theo IP). Nhân viên: chèn `farm_memberships` vai trò `FIELD_WORKER`.
- Dữ liệu theo giờ: dựng quanh `OperationsClock.now()` (ví dụ việc bắt đầu sau 5 phút), định dạng `yyyy-MM-dd'T'HH:mm:ss`. Không dùng ngày cố định ở tương lai nếu quy tắc phụ thuộc giờ.
- Tắt yếu tố ngẫu nhiên bằng thuộc tính (ví dụ `operations.review.random-check-rate=0`).
- Tệp đính kèm trong test: `@Import({AttachmentStorageFixture.StorageConfig.class, AttachmentProcessingFixtures.ProcessingConfig.class})`, `app.attachments.enabled=true`, gọi `processing.process(...)` để quét giả.
- `@AfterEach` dọn theo thứ tự khoá ngoại (bảng con trước): xem `FeedCheckIntegrationTest`/`TaskAcceptanceIntegrationTest` làm mẫu; bảng có thể chưa tồn tại thì kiểm `to_regclass`.
- Mẫu tham khảo tốt: `src/test/java/.../integration/operations/acceptance/*IntegrationTest.java`.
- Lệnh chạy: xem `verification.md`.
