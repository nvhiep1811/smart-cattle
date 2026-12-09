# Nhập bò · Đợt 1a: chủ trại tự nhập, thiếu chỗ thì tạo chuồng mới — Kế hoạch làm

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Chủ trại bấm nút Nhập bò trên thẻ chuồng, gõ từng con theo giấy bên bán. Bấm Lưu là bò vào đàn và vào lô ngay. Chuồng thiếu chỗ thì tạo chuồng mới ngay trong khung, ở cả khung Tự nhập lẫn khung Giao.

**Architecture:**
- **Server:** thêm endpoint `POST /intake-orders/self`. Endpoint này làm mọi việc trong **một giao dịch**:
  - ghi một phiếu nhập không gắn việc (`intake_orders.work_task_id` NULL, `self_entered` true);
  - tạo chuồng mới nếu có;
  - mở lô (dùng chung phần mở lô với lúc duyệt nhập, tách ra thành `IntakeLots`);
  - tạo từng con bò và ghi thông số lúc nhập.
- **Web:** dựng khung `SelfIntakeDrawer`, lúc này mới là cái vỏ chưa commit. Phần logic thuần (kiểm tra dòng, khoá Khoẻ khi sốt, đọc lỗi server, chia chuồng) để ở file `.ts` riêng, có test `node:test`.

**Tech Stack:** Spring Boot 4 / Java 21 / JdbcTemplate / Flyway (core-service); React 19 + TanStack Query + Lingui 6 + Tailwind 4 (web-admin); OpenAPI 3 + `openapi-typescript`.

**Spec:** `docs/superpowers/specs/2026-12-06-nhap-bo-tu-nhap-design.md`. Đợt 1a gồm các mục 5.1, 5.2, 5.3, 5.4 và 5.7. Đọc mục 5.0 trước.

## Global Constraints

Spec ghi gì thì giữ nguyên như vậy:

**Số con, cân, nhiệt**
- Mỗi lần nhập có **1–50 con**. Tối đa **4** chuồng phụ (`moreBarnIds`) cộng **1** chuồng mới.
- Cân **30–1.500 kg**, bắt buộc. Nhiệt **30–45 °C**, không bắt buộc. Tình trạng không bắt buộc.

**Luật lô và chuồng** (chủ dự án chốt 2026-12-08)
- 1 chuồng chỉ có đúng **1 lô**.
- 1 lô có thể trải nhiều chuồng.
- 1 lô do **1 hoặc 2** người quản lý. Mỗi nhân viên chỉ giữ 1 lô đang nuôi.
- Lô mới đặt tên theo dạng `giống · dd/MM`. Dùng hàm `IntakeOrderRepository.newLotName`.

**Chuồng nhận được lô mới:** chuồng ACTIVE, không phải chuồng cách ly, và trống hoàn toàn (`IntakeOrderRepository.empty`).

**Thẻ tai**
- Mã thẻ theo regex `[A-Za-z0-9][A-Za-z0-9-]*`. Thẻ bò mang sẵn thì cắt khoảng trắng và đổi sang chữ HOA.
- Thẻ kho phải đang FREE.
- Thẻ bò mang sẵn không được trùng thẻ kho, bò trong đàn (kể cả con đã đi) hay phiếu nhập đang mở.

**Sốt và tình trạng**
- Nhiệt **≥ 39,5 °C** (`app.readings.fever`) thì con đó **không khoẻ**: khoá ô Khoẻ và không hỏi lại.
- Server trả 400 nếu nhận Khoẻ kèm tín hiệu bệnh. App nhân viên và việc nhập của nhân viên **đã làm đúng luật này**, đợt này không sửa.

**Không làm trong đợt này:** ảnh bò, nhận theo chuyến, đọc giấy của bên bán.

**Tiền:** giá mỗi con chỉ là con số ghi lại. Không có cọc hay nợ.

**Chữ trên giao diện**
- Dùng chữ "lô", không bao giờ dùng "lứa".
- Placeholder bắt đầu bằng "Nhập…" / "Chọn…". Số chưa có thì hiện "—". Không đặt số mẫu bịa.
- Tên đã chốt: "Nhập bò" (khung), "Cân (kg)" (cột), "Giấy bên bán".

**Chuẩn form** (giống `WorkerFormDialog`)
- Lỗi hiện ngay dưới ô sai, ô viền đỏ (`aria-invalid`).
- Chân form ghi "Còn N chỗ cần sửa: dòng 2 · dòng 5". Mỗi tên là nút nhảy tới ô đó.
- Lỗi 400 của server phải về đúng ô, không hiện câu chung chung.

**Giao diện**
- Khung bên dùng chung `PanelDrawer` + `CarePanelHeader`.
- Nút chỉ có biểu tượng thì bọc `components/ui/Tooltip`, không dùng `title`.
- Trạng thái hiện bằng chấm + chữ màu, không dùng chữ trong ô màu.
- Không có dòng gợi ý hay chú thích dưới ô.
- Chữ dùng font hệ thống SF như các màn khác.

**Mã nguồn và quy trình**
- API trả `ApiResponse<T>`.
- Inject qua constructor (`private final` + `@RequiredArgsConstructor`).
- Thời điểm nghiệp vụ dùng `LocalDateTime`, ngày dùng `LocalDate`.
- Không tự commit. Cuối mỗi task, chạy test của task, liệt kê file đã đổi rồi dừng để chủ dự án xem.
- Trước khi sửa hàm hay class có sẵn, chạy `node .gitnexus/run.cjs impact "<Tên>" --direction upstream --repo .` và ghi kết quả vào báo cáo task.

**Thư mục làm việc đang có code chưa commit của việc khác.** Chỉ sửa đúng các file task nêu.
- Ba file sau đã có phần 5.1 viết sẵn: nút xe tải trên `BarnCard`, `onIntake` ở `BarnsPage`, vỏ `SelfIntakeDrawer`. Làm tiếp trên đó, không viết lại.
- Phần "Đang gắn lô trống" (`emptyLot`) trong hai file đó là của việc khác. Giữ nguyên.

## Review Focus

1. **Mã thẻ gõ hoặc dán có khoảng trắng, chữ thường** (" vn-0101 "):
   - Phải được coi là `VN-0101`.
   - Hai dòng giống nhau sau khi chuẩn hoá phải báo trùng ở **dòng sau**.
   - Test: Task 5 `normalizesCodesBeforeDuplicateCheck`, Task 3 `ownTagsAreTrimmedAndUppercased`.
2. **Chuồng hết trống giữa lúc mở khung và lúc Lưu** (một lô khác vừa vào):
   - Server trả 409, không tạo gì.
   - Web giữ nguyên mọi dòng đã gõ và hiện lỗi ở khối chuồng.
   - Test: Task 3 `aBarnTakenMeanwhileRefusesEverything`.
3. **Chạm trần số bò của gói ở con thứ k:**
   - Cả lần nhập rollback: không bò nào, không lô, không phiếu, **không chuồng mới** sót lại.
   - Test: Task 3 `overTheCattleLimitLeavesNothingBehind`.
4. **Nhiệt gõ dấu phẩy và đúng ngưỡng:**
   - "39,5" đọc thành 39.5 và khoá Khoẻ. "39,4" không khoá.
   - Server: 39.5 kèm Khoẻ thì trả 400 ở `cows[i].healthy`.
   - Test: Task 5 `feverAtThresholdLocksWell`, Task 3 `wellWithFeverIsRefusedOnThatRow`.
5. **Bấm Lưu hai lần, hoặc thử lại sau khi rớt mạng:**
   - Cùng một khung mở dùng chung một `Idempotency-Key`, nên không ra bò trùng.
   - Test: Task 3 `theSameKeyEntersOnce`. Task 7 giữ key trong `useRef`, chỉ tạo key mới khi mở khung.

---

### Task 1: Tách phần mở lô ra khỏi lúc duyệt nhập

Mục đích: Tự nhập mở lô y như lúc chủ trại duyệt Đạt một phiếu nhập, nên phần này cần một chỗ dùng chung.

**Files:**
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeLots.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeAcceptance.java` (hàm `open` ở cuối file, và chỗ gọi nó trong `accepted`)
- Test (hồi quy, không viết mới): `integration/operations/acceptance/TaskAcceptanceIntegrationTest.java`, `integration/operations/intake/LotDocumentIntegrationTest.java`

**Interfaces:**
- Produces: `IntakeLots.open(UUID farm, String breed, UUID careTemplateId, UUID barn, LocalDate day, List<UUID> people) → UUID lotId`.
  - Tên lô lấy từ `newLotName(breed, day)`.
  - Áp phương pháp khi kho đủ cho ngày đầu (`plans.supplies(...).blocked()` là false).
  - Người giữ lô: lấy trong `people` những ai là nhân viên hiện trường và còn rảnh (`keepers.free`), tối đa 2. `people` rỗng thì lô chưa có người giữ.
  - Sau khi commit, chạy `handOut.run(farm, lot, today, PlanHandOutService.AHEAD_DAYS)` giống hôm nay.
  - Lớp mang `@Component` và `@Transactional(propagation = MANDATORY)`.

- [ ] **Step 1: Chạy impact.** Chạy `node .gitnexus/run.cjs impact "IntakeAcceptance" --direction upstream --repo .`. Kết quả sẽ ra UNKNOWN; đã xác nhận bằng grep là chỉ `TaskReviewService` gọi. Ghi vào báo cáo.
- [ ] **Step 2: Chuyển thân hàm `IntakeAcceptance.open` sang `IntakeLots.open`.**
  - `IntakeAcceptance` gọi `intakeLots.open(farm, head.breed(), head.careTemplateId(), head.barnId(), day, people)`.
  - `people` = assignee + helpers của việc, lấy từ `acceptance.taskRef(farm, task)`.
  - Bỏ các field không còn dùng trong `IntakeAcceptance`.
- [ ] **Step 3: Chạy hồi quy.**
  - Lệnh: `cd services/core-service && ./mvnw -o -q test -Dtest='TaskAcceptanceIntegrationTest,LotDocumentIntegrationTest' -Dsurefire.failIfNoSpecifiedTests=false`
  - Chạy với môi trường test như mọi khi: Postgres test `:55432`, `APP_AI_ENABLED=false`.
  - Kỳ vọng: PASS, không đổi test nào.
- [ ] **Step 4: Dừng, báo file đã đổi.**

---

### Task 2: Tạo chuồng mới cùng lúc với lần nhập (dùng cho cả khung Giao)

**Files:**
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/catalog/api/LotOpening.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/catalog/service/CatalogService.java` (cài hàm mới cạnh `open`/`addBarn`)
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderDtos.java`
- Modify: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/IntakeOrderService.java` (`create`)
- Create: `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/intake/IntakeNewBarnIntegrationTest.java`. Chép phần setup `owner()`/`worker()`/`call()`/`cleanup()` từ `LotDocumentIntegrationTest`, schema riêng là `intake_new_barn_verify`.

**Interfaces:**
- Produces: `LotOpening.openBarn(UUID farm, String name, int capacity) → UUID barnId`.
  - Tạo chuồng ACTIVE, bố cục mặc định, qua `createBarn`. Dùng lại mọi kiểm tra sẵn có của `createBarn` (quyền ghi của gói, tên…).
  - Bên gọi đang giữ khoá trại.
- Produces: `IntakeOrderDtos.NewBarn(@NotBlank @Size(max=150) String name, @NotNull @Min(1) @Max(1000) Integer capacity)`.
- Produces: `CreateRequest` thêm component **cuối cùng** `@Valid NewBarn newBarn` (có thể null). Chuồng mới được xếp **sau** `barnId` và `moreBarnIds`.

- [ ] **Step 1: Chạy impact.** Chạy cho `LotOpening` (LOW, 2 nơi gọi) và `IntakeOrderService` (UNKNOWN; grep thấy chỉ controller gọi). Ghi vào báo cáo.
- [ ] **Step 2: Viết test đỏ.**

```java
@Test void aShortIntakeOpensANewBarnInTheSameStep() throws Exception {
    // Chuồng A trống, sức chứa 2; giao nhập 3 con, chuồng mới "Chuồng E" sức chứa 1.
    // → 201; bảng barns có "Chuồng E" ACTIVE capacity 1; dòng thứ 3 của phiếu có barn_id = chuồng E.
}
@Test void aRefusedIntakeLeavesNoNewBarn() throws Exception {
    // Như trên nhưng một thẻ kho không FREE → 409; không có barn tên "Chuồng E".
}
@Test void theNewBarnMustTakeSomeCows() throws Exception {
    // Chuồng A đủ chỗ cho 3 con mà vẫn gửi newBarn → 400 "Every barn named takes some of the cows".
}
```

- [ ] **Step 3: Chạy test, phải thấy FAIL.** Lệnh: `./mvnw -o -q test -Dtest=IntakeNewBarnIntegrationTest`. Kỳ vọng: FAIL (field `newBarn` chưa có nên server bỏ qua, và không có chuồng E).
- [ ] **Step 4: Cài đặt.**
  - Trong `create`, tạo chuồng mới **sau** khi đã kiểm xong thẻ và các chuồng có sẵn.
  - Thêm id chuồng mới vào cuối `barnIds` trước vòng lặp chia chỗ.
  - Lỗi phát sinh sau đó làm giao dịch rollback, nên chuồng mới cũng mất theo.
- [ ] **Step 5: Chạy test, phải PASS.** Chạy `IntakeNewBarnIntegrationTest`, rồi chạy lại hai test hồi quy của Task 1.
- [ ] **Step 6: Dừng, báo file đã đổi.**

---

### Task 3: Endpoint Tự nhập `POST /intake-orders/self`

**Files:**
- Create: `services/core-service/src/main/resources/db/migration/V253__intake_self_entered.sql`
  - Lấy số V tiếp theo còn trống lúc làm. Hôm nay số cao nhất là V252.
  - Không sửa migration đã chạy.
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/operations/intake/SelfIntakeService.java`
- Modify: `IntakeOrderDtos.java` (thêm record), `IntakeOrderRepository.java` (thêm hàm ghi), `IntakeOrderController.java` (thêm endpoint)
- Create: `services/core-service/src/test/java/com/smartcattle/core_service/integration/operations/intake/SelfIntakeIntegrationTest.java` (schema `self_intake_verify`)

**Migration:**

```sql
-- Chủ trại tự nhập (đợt 1a): phiếu nhập không gắn việc, bò vào đàn ngay lúc lưu.
ALTER TABLE intake_orders ALTER COLUMN work_task_id DROP NOT NULL;
ALTER TABLE intake_orders ADD COLUMN self_entered BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE intake_orders ADD CONSTRAINT ck_intake_self_entered CHECK (self_entered = (work_task_id IS NULL));
```

**Interfaces:**
- Consumes:
  - `IntakeLots.open(...)` (Task 1), `LotOpening.openBarn(...)`, `IntakeOrderDtos.NewBarn` (Task 2).
  - `CattleAdmissions.admit`, `EarTagStock.notFree/known`, `IntakeOrderRepository.lotBarn/empty/free/onOpenIntakes/fieldWorkers/admitted`.
  - `ReadingsTriage.triage`, `HealthSignBook.triage/lookup`, `HealthService.acceptedReading`, `LotKeeperService`, `OperationsClock`.
- Produces (DTO, trong `IntakeOrderDtos`):

```java
public record SelfCow(@NotNull @Pattern(regexp = "STOCK|ON_COW") String tagSource,
        @NotBlank @Size(max = 80) @Pattern(regexp = "\\s*[A-Za-z0-9][A-Za-z0-9-]*\\s*") String earTagCode,
        @NotNull @DecimalMin("30") @DecimalMax("1500") @Digits(integer = 4, fraction = 2) BigDecimal weightKg,
        @DecimalMin("30") @DecimalMax("45") @Digits(integer = 2, fraction = 1) BigDecimal temperature,
        Boolean healthy, @Size(max = 12) List<@NotBlank String> signs,
        @Size(max = 5) List<@NotBlank @Size(max = 60) String> otherSigns, UUID isolationBarnId) { }

public record SelfIntakeRequest(@NotBlank @Size(max = 100) String breed, UUID careTemplateId,
        @NotNull @Min(0) @Max(240) Integer ageMonths, @Pattern(regexp = "MALE|FEMALE") String sex,
        @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal pricePerHead, @Size(max = 200) String source,
        @NotNull UUID barnId, @Size(max = 4) List<@NotNull UUID> moreBarnIds, @Valid NewBarn newBarn,
        @Size(max = 2) List<@NotNull UUID> keeperMembershipIds,
        @NotNull @Size(min = 1, max = 50) List<@NotNull @Valid SelfCow> cows) { }

public record SelfIntakeResult(UUID orderId, UUID lotId, String lotName, int cows, List<String> barnNames,
        int withoutTemperature, int withoutCondition) { }
```

- Produces: `SelfIntakeService.enter(UUID farm, String key, SelfIntakeRequest r) → SelfIntakeResult`.
  - Chạy trong `guard.execute(farm, true, "POST", "/intake-orders/self", key, r, SelfIntakeResult.class, …)`, như `IntakeOrderService.create`.
- Produces: `POST /intake-orders/self` trả 201 `ApiResponse<SelfIntakeResult>`, message `"Cows entered"`. Chỉ chủ trại gọi được.
- **Cách báo lỗi theo dòng** (web dựa vào đây để tô đúng ô):
  - Lỗi của một con thì message có dạng `cows[<i>].<field>: <English text>`, với `i` đếm từ 0.
  - Field là một trong: `earTagCode`, `weightKg`, `temperature`, `healthy`, `isolationBarnId`.
  - Lỗi người giữ lô: `keeperMembershipIds: …`. Lỗi chuồng: `barnId: …` hoặc `newBarn: …`.
  - Lỗi Bean Validation tự có key `cows[i].weightKg` trong `data`, giữ nguyên.

**Luật trong `enter`** (theo thứ tự; dòng nào sai thì ném lỗi ngay ở dòng đó):
1. **Chuẩn hoá thẻ:** cắt khoảng trắng; thẻ ON_COW thì đổi sang chữ HOA. Mã trùng trong request → `cows[j].earTagCode: Each ear tag is named once`, với j là dòng đến sau.
2. **Kiểm thẻ STOCK:** thẻ không FREE → 409 `cows[i].earTagCode: Ear tag not free in the stock`.
3. **Kiểm thẻ ON_COW:**
   - trại đã biết thẻ này → 409 `…: Ear tag the farm already has`;
   - thẻ nằm trên phiếu nhập đang mở → 409 `…: Ear tag on another intake`.
4. **Kiểm chuồng:** mỗi chuồng phải qua `lotBarn` và `empty`, nếu không thì 409 `barnId: Cows come in only into an empty barn: one barn holds one lot`.
   - Con có `isolationBarnId` phải vào chuồng cách ly ACTIVE còn chỗ, không thì 400.
   - Con khoẻ hoặc chưa có tín hiệu thì không được vào cách ly: `cows[i].isolationBarnId: Only a cow showing signs goes into isolation`.
5. **Tình trạng từng con:**
   - Tính `signals = triage.triage(temperature, null, null, signs, others.size(), List.of(), signBook.lookup(farm)).signals()`, sau khi đã `signBook.triage(farm, signs, temperature)` để chặn mã dấu hiệu lạ.
   - `healthy == TRUE` mà có signals → 400 `cows[i].healthy: A cow showing signs of illness is not healthy`.
   - `healthy == FALSE` là giá trị server tự suy ra; client gửi vào → 400 `cows[i].healthy: Not healthy is told by the signs the cow shows`.
   - Tình trạng lưu lại = signals không rỗng ? FALSE : (healthy == TRUE ? TRUE : NULL).
6. **Chia chỗ:**
   - Con **không** cách ly lần lượt lấp `barnId`, rồi `moreBarnIds`, rồi chuồng mới, theo chỗ trống (`free`).
   - Thiếu chỗ → 409 `barnId: The barns have N free places`.
   - Chuồng có tên mà không nhận con nào → 400.
   - Chuồng mới chỉ được tạo (`openBarn`) **sau** bước 1–5.
7. **Người giữ lô:** mỗi người trong `keeperMembershipIds` phải là nhân viên hiện trường (`fieldWorkers`) và chưa giữ lô nào đang nuôi (`keepers.free`). Không đạt → 400 `keeperMembershipIds: …`.
8. **Ghi phiếu và mở lô:**
   - Ghi `intake_orders` với `self_entered=true`, `work_task_id=NULL`, `created_by=actor`.
   - Mở lô bằng `intakeLots.open(farm, breed, careTemplateId, barnId, today, keeperMembershipIds)`.
   - `lots.addBarn` cho các chuồng khác (không thêm chuồng cách ly).
9. **Mỗi con:**
   - `cattle.admit(...)` với: ngày vào = hôm nay, nguồn = `source` hoặc "Nhập bò", giá = `pricePerHead`, cân = `weightKg`.
   - `initialHealthStatus` = "Khoẻ" / "Có triệu chứng" / "Chưa khám".
   - Ghi một dòng `intake_order_lines`: `recorded_by=actor`, `recorded_at=now`, `cattle_id` = con vừa tạo, `tag_open=false`, `signals` (JSON).
   - Nếu có nhiệt hoặc có tình trạng thì gọi `health.acceptedReading(farm, actor, cow, now, temperature, healthy, signs, others, null, "Khám lúc nhập")`.
10. **Kết quả trả về:** `withoutTemperature` = số con không có nhiệt; `withoutCondition` = số con có tình trạng NULL.

- [ ] **Step 1: Chạy impact.** Chạy cho `IntakeOrderRepository` và `IntakeOrderController`. Ghi vào báo cáo.
- [ ] **Step 2: Viết test đỏ** trong `SelfIntakeIntegrationTest`. Mỗi test một luật, assert bằng `jdbc`:

```java
@Test void theOwnerEntersCowsAndTheyJoinANewLotAtOnce()   // 3 con (2 STOCK, 1 ON_COW) → 201; 3 cattle ACTIVE trong chuồng; 1 production_batch "Brahman lai · dd/MM";
                                                          // intake_orders.self_entered=true, work_task_id null; 3 dòng có cattle_id; thẻ STOCK không còn FREE
@Test void ownTagsAreTrimmedAndUppercased()               // " vn-0101 " → cattle.code = "VN-0101"
@Test void aRepeatedTagIsReportedOnTheLaterRow()           // dòng 0 và 2 cùng "VN-0101" → 400, message bắt đầu "cows[2].earTagCode:"
@Test void wellWithFeverIsRefusedOnThatRow()               // dòng 1: temperature 39.5, healthy true → 400 "cows[1].healthy:"; không có cattle nào
@Test void feverAloneRecordsTheCowAsNotWell()              // temperature 39.8, healthy null → 201; dòng lưu healthy=false, signals có FEVER;
                                                          // health_records có "Khám lúc nhập: sốt"; cattle.initial_health_status = "Có triệu chứng"
@Test void nothingMeasuredMakesNoHealthRecord()            // không nhiệt, không tình trạng → 201; không health_record; withoutTemperature=1, withoutCondition=1
@Test void aShortBarnTakesTheNewBarnInTheSameStep()        // chuồng 2 chỗ, 3 con, newBarn("Chuồng E",1) → lô có 2 chuồng trong lot_barns
@Test void aBarnTakenMeanwhileRefusesEverything()          // chuồng đã có lô → 409 "barnId:"; không cattle, không intake_orders mới, không chuồng mới
@Test void overTheCattleLimitLeavesNothingBehind()         // trại enforce, còn 1 chỗ trong gói, nhập 2 con + newBarn → lỗi; không cattle, không lô, không phiếu, không chuồng mới
@Test void keepersMustBeFreeFieldWorkers()                 // người đang giữ lô khác → 400 "keeperMembershipIds:"; một người rảnh → lot_keepers có người đó
@Test void onlyASickCowGoesIntoIsolation()                 // isolationBarnId với con khoẻ → 400 "cows[0].isolationBarnId:"; con có dấu hiệu → vào chuồng cách ly, vẫn thuộc lô
@Test void theSameKeyEntersOnce()                          // gửi 2 lần cùng Idempotency-Key → cùng orderId; chỉ 1 bộ cattle
@Test void workersCannotEnterCows()                        // token nhân viên → 403
@Test void theIntakeRecordReadsBackForTheCow()             // GET /cattle/{id}/intake-record → weightKg đúng, workTaskId null, recordedByName = tên chủ trại
```

  Cách đặt trần số bò của gói cho `overTheCattleLimitLeavesNothingBehind`: chép từ `integration/cattle/CattleEntitlementIntegrationTest`.
- [ ] **Step 3: Chạy test, phải thấy FAIL.** Lệnh: `./mvnw -o -q test -Dtest=SelfIntakeIntegrationTest`. Kỳ vọng: 404 / FAIL ở mọi test.
- [ ] **Step 4: Cài migration, DTO, hàm repository, service, controller.**
  - Hàm repository mới: `UUID insertSelf(UUID farm, SelfIntakeRequest r, UUID actor)` và `void insertSelfLine(UUID farm, UUID order, int position, String code, String tagSource, SelfCow c, Boolean healthy, List<ReadingsTriage.Signal> signals, UUID barn, UUID actor, LocalDateTime at, UUID cattle)`.
  - Dùng lại `writeSignals`/`write` có sẵn trong repository.
- [ ] **Step 5: Chạy test, phải PASS.** Chạy `SelfIntakeIntegrationTest`, `IntakeNewBarnIntegrationTest`, `TaskAcceptanceIntegrationTest`, `LotDocumentIntegrationTest`, `CattleLifecycleIntegrationTest`, `EarTag*IntegrationTest`.
- [ ] **Step 6: Dừng, báo file đã đổi** kèm số migration đã chọn.

---

### Task 4: OpenAPI và client web

**Files:**
- Modify: `docs/api/openapi-task-acceptance-v1.yaml`
  - Thêm path `/intake-orders/self`, schema `SelfIntakeRequest`, `SelfCow`, `NewBarn`, `SelfIntakeResult`.
  - Thêm `newBarn` vào schema viết thẳng trong request body của `POST /intake-orders` (khoảng dòng 974, không có tên riêng).
  - `CattleIntake.workTaskId` đổi sang `{type: [string, 'null'], format: uuid}` (file dùng kiểu 3.1). Vẫn giữ trong `required`.
- Regenerate: `apps/web-admin/src/api/generated/task-acceptance.ts` bằng `cd apps/web-admin && npm run gen:api`
- Modify: `apps/web-admin/src/api/tenant/intake.ts`, `apps/web-admin/src/hooks/queries/tenant/useIntake.ts`

**Interfaces:**
- Produces (web):
  - `type SelfIntakeRequest = components['schemas']['SelfIntakeRequest']`; tương tự cho `SelfCow` và `SelfIntakeResult`.
  - `enterIntake(farmId: string, body: SelfIntakeRequest, idempotencyKey: string) → Promise<SelfIntakeResult>`.
  - `NewIntake` thêm `newBarn?: { name: string; capacity: number } | null`.
- Produces: `useEnterIntake()`, một `useMutation`. Khi thành công, invalidate:
  - `useBarnOverview`, `useBarnHerd`, `useRunningLots`;
  - ear-tags (`['tenant','ear-tags',farmId]`);
  - các key lô mà `useGiveIntake` đang invalidate (chép từ `useTaskPlan.ts:314`).

- [ ] **Step 1: Sửa YAML rồi chạy `npm run gen:api`.** Kỳ vọng: `task-acceptance.ts` có `SelfIntakeRequest`.
- [ ] **Step 2: Viết `enterIntake` và `useEnterIntake`.**
- [ ] **Step 3: Kiểm tra kiểu.** Lệnh: `cd apps/web-admin && npm run typecheck`. Kỳ vọng: không lỗi.
- [ ] **Step 4: Dừng, báo file đã đổi.**

---

### Task 5: Logic thuần của bảng Tự nhập (có test)

**Files:**
- Create: `apps/web-admin/src/components/domain/condition.ts`. Chép nguyên `apps/mobile-field/src/features/health/utils/condition.ts`: `Condition`, `UNASSESSED`, `canTickWell`, `toggleWell`, `toggleSign`, `addExtra`, `removeExtra`, `settle`, `conditionHealthy`.
- Create: `apps/web-admin/src/modules/tenant/barns/selfIntake/rows.ts`
- Create: `apps/web-admin/src/modules/tenant/barns/selfIntake/__tests__/rows.test.ts`
- Create: `apps/web-admin/src/components/domain/__tests__/condition.test.ts`

Hai file `.ts` này **không** import Lingui hay alias `@/`. Import tương đối và ghi đuôi `.ts` để `node --test` chạy được, giống `utils/__tests__/phone.test.ts`. Chữ hiển thị là việc của component (Task 7); ở đây chỉ trả **mã lỗi**.

**Interfaces (Produces):**

```ts
export const FEVER_AT = 39.5;
export const WEIGHT_MIN = 30, WEIGHT_MAX = 1500, TEMP_MIN = 30, TEMP_MAX = 45, MAX_COWS = 50;
export type TagSource = 'STOCK' | 'ON_COW';
export interface CowRow { key: string; tagSource: TagSource; code: string; weight: string; temperature: string;
  condition: Condition; isolationBarnId: string | null }
export type RowField = 'earTagCode' | 'weightKg' | 'temperature' | 'healthy' | 'isolationBarnId';
export type RowProblem = 'required' | 'badCode' | 'twice' | 'notFree' | 'known' | 'range' | 'wellWithFever';
export interface RowError { key: string; field: RowField; problem: RowProblem; text?: string }

export function parseDecimal(text: string): number | null;          // "39,5" → 39.5; "" → null; "abc" → NaN-free null
export function normalizeCode(source: TagSource, code: string): string; // trim; ON_COW → toUpperCase
export function isFever(row: CowRow): boolean;                       // parseDecimal(temperature) >= FEVER_AT
export function canTickWellRow(row: CowRow): boolean;                // canTickWell(condition) && !isFever(row)
export function settleRow(row: CowRow): CowRow;                      // sốt → condition.well = false
export function newRow(key: string): CowRow;                         // STOCK, các ô trống, UNASSESSED
export function fillStock(rows: CowRow[], free: string[]): CowRow[]; // dòng STOCK chưa có mã lấy thẻ FREE kế tiếp, không lặp mã đã dùng
export function rowErrors(rows: CowRow[], ctx: { free: ReadonlySet<string>; known: ReadonlySet<string> }): RowError[];
                                                                     // theo thứ tự dòng rồi theo thứ tự ô; "twice" ở dòng đến sau
export function serverRowError(message: string, rows: CowRow[]): RowError | null;
                                                                     // đọc "cows[i].field: text" → { key: rows[i].key, field, problem: 'range', text }
export interface BarnRoom { id: string; name: string; free: number }
export function barnPlan(need: number, barns: BarnRoom[], newBarn: { name: string; capacity: number } | null):
  { rows: { id: string | 'new'; name: string; cows: number }[]; short: number };
                                                                     // lấp theo thứ tự; chuồng không nhận con nào thì không có trong rows
export function toRequestCows(rows: CowRow[]): SelfCowBody[];       // khớp SelfCow; healthy = conditionHealthy; temperature null khi trống
```

`SelfCowBody` là kiểu tự khai báo cùng file, giống schema `SelfCow`, để file không phụ thuộc file generated.

- [ ] **Step 1: Viết test đỏ.**

```ts
test('normalizesCodesBeforeDuplicateCheck', () => {
  const rows = [{ ...newRow('a'), tagSource: 'ON_COW', code: ' vn-0101 ', weight: '400' },
                { ...newRow('b'), tagSource: 'ON_COW', code: 'VN-0101', weight: '400' }];
  assert.deepEqual(rowErrors(rows, ctx).map((e) => [e.key, e.field, e.problem]), [['b', 'earTagCode', 'twice']]);
});
test('feverAtThresholdLocksWell', () => {
  assert.equal(canTickWellRow({ ...newRow('a'), temperature: '39,5' }), false);
  assert.equal(canTickWellRow({ ...newRow('a'), temperature: '39,4' }), true);
  assert.equal(settleRow({ ...newRow('a'), temperature: '40', condition: { well: true, signs: [], extra: [] } }).condition.well, false);
});
test('weightIsRequiredAndBounded', () => { /* '' → required; '29' và '1501' → range; '30' và '1500' → không lỗi */ });
test('stockTagMustBeFreeAndOwnTagMustBeNew', () => { /* STOCK 'T1' ngoài free → notFree; ON_COW 'X' trong known → known */ });
test('serverRowErrorPointsAtTheRow', () => {
  assert.deepEqual(serverRowError('cows[1].healthy: A cow showing signs of illness is not healthy', rows)?.key, rows[1].key);
  assert.equal(serverRowError('barnId: The barns have 3 free places', rows), null);
});
test('barnPlanFillsInOrderAndReportsShortage', () => {
  assert.deepEqual(barnPlan(5, [{ id: 'A', name: 'A', free: 3 }], null), { rows: [{ id: 'A', name: 'A', cows: 3 }], short: 2 });
  assert.equal(barnPlan(5, [{ id: 'A', name: 'A', free: 3 }], { name: 'E', capacity: 2 }).short, 0);
});
test('fillStockTakesTheNextFreeTagsOnce', () => { /* free ['T1','T2','T3'], dòng 0 đã có 'T2' → dòng 1,2 nhận 'T1','T3' */ });
```

  Thêm vào `condition.test.ts` hai test đã có bên app: `toggleSign` gỡ Khoẻ; `toggleWell` không đổi gì khi đang có dấu hiệu.
- [ ] **Step 2: Chạy test, phải thấy FAIL.** Lệnh: `cd apps/web-admin && node --test src/modules/tenant/barns/selfIntake/__tests__/rows.test.ts src/components/domain/__tests__/condition.test.ts`. Kỳ vọng: FAIL vì chưa có module.
- [ ] **Step 3: Cài `condition.ts` và `rows.ts`.**
- [ ] **Step 4: Chạy lại lệnh Step 2, phải PASS.** Sau đó chạy `npm run typecheck`.
- [ ] **Step 5: Dừng, báo file đã đổi.**

---

### Task 6: Ô chọn Tình trạng trên web

**Files:**
- Create: `apps/web-admin/src/components/domain/ConditionPicker.tsx`

**Interfaces:**
- Consumes: `condition.ts` (Task 5); `useHealthSigns()` (`hooks/queries/tenant/useHealthCases.ts:154`); `RowPopover` (`components/ui/RowPopover.tsx`).
- Produces:
  - Component `ConditionPicker`. Props:

    ```ts
    { value: Condition; onChange: (c: Condition) => void; wellLocked: boolean;
      invalid?: boolean; id?: string; onContagious?: () => void }
    ```

  - Lúc đóng: hiện "Khoẻ" chữ xanh, hoặc dấu hiệu đầu tiên + "+N" chữ đỏ, hoặc "—".
  - Lúc mở: dòng Khoẻ, các dấu hiệu của trại (checkbox), rồi ô "Khác" để gõ thêm (tối đa 5).
  - Khoẻ bị khoá khi `wellLocked` hoặc khi đang có dấu hiệu. Tooltip lúc khoá:
    - đang sốt: "Đang sốt, không chọn Khoẻ được";
    - có dấu hiệu: "Bỏ dấu hiệu trước".
  - Tick một dấu hiệu có `contagious: true` thì gọi `onContagious`.

- [ ] **Step 1: Viết component.**
  - Giữ kiểu hiển thị của `ConditionRow` cho thống nhất.
  - Chỉ dùng biểu tượng lucide.
  - Không dùng chữ trong ô màu.
- [ ] **Step 2: Kiểm tra.** Chạy `npm run typecheck && npm run lint`. Kỳ vọng: sạch.
- [ ] **Step 3: Dừng, báo file đã đổi.**

---

### Task 7: Khung Tự nhập (đổ đầy `SelfIntakeDrawer`)

**Files:**
- Modify: `apps/web-admin/src/modules/tenant/barns/components/SelfIntakeDrawer.tsx` (vỏ đã có, chưa commit)
- Create: `apps/web-admin/src/modules/tenant/barns/selfIntake/SelfIntakeTable.tsx`
- Create: `apps/web-admin/src/modules/tenant/barns/selfIntake/BarnShortage.tsx`
- Modify (nếu cần truyền thêm dữ liệu): `apps/web-admin/src/modules/tenant/barns/pages/BarnsPage.tsx`

**Interfaces:**
- Consumes:
  - `useEnterIntake` (Task 4); `rows.ts` (Task 5); `ConditionPicker` (Task 6).
  - Các hook giống `NewTaskSheet`: `useCareTemplates('LOT')`, `useEarTags('FREE')`, `useEarTags()`, `useBarnOverview()`, `useBarnHerd()`, `useRunningLots()`, `useWorkers()`, `useRunningLotKeepers()`.
  - `freeLotBarns` và `lotBarnsOf` (`modules/tenant/tasks/intakeBarns.ts`).
- Produces:
  - `SelfIntakeDrawer` (props như hiện có: `barn`, `onClose`).
  - `BarnShortage`, props:

    ```ts
    { need: number; plan: ReturnType<typeof barnPlan>; spare: BarnRoom[]; more: string[];
      onMore: (ids: string[]) => void; newBarn: { name: string; capacity: string } | null;
      onNewBarn: (v: { name: string; capacity: string } | null) => void; error?: string }
    ```

**Bố cục** theo khung vẽ ở spec 5.0, rộng 760px:

1. **Dải xanh**
   - Tiêu đề "Nhập bò · {chuồng}".
   - Dòng phụ "Chủ trại tự nhập · còn {n} chỗ". Dòng này đã có, sửa `freeSpaces` thành chỗ trống thật = `capacity − occupancy`.
   - Đợt này **không** có biểu tượng file (thuộc đợt 1b).
2. **Thông tin chung**, dạng nhóm iOS, mỗi hàng 56px:
   - Giống, Phương pháp, Tuổi (tháng), Giới tính, Giá mỗi con (đ), Nguồn.
   - Người quản lý lô: chọn 0–2 nhân viên. Người đang giữ lô khác thì mờ, tooltip "Đang giữ lô {tên}".
3. **Chuồng:** hàng Chuồng hiện tên chuồng của thẻ, không đổi được. Ngay dưới là `BarnShortage`, chỉ hiện khi thiếu chỗ:
   - dòng tóm tắt "Chuồng A · còn 30 chỗ · nhập 50 → thiếu 20 chỗ";
   - lựa chọn "Chuồng trống: C (20) D (12)";
   - lựa chọn "Tạo chuồng mới: [tên] sức chứa [số]". Sức chứa mặc định = số con còn thiếu. Tên mặc định để trống, placeholder "Nhập tên chuồng".
4. **Bảng từng con**, cột: #, Thẻ tai, Cân (kg), Nhiệt (°C), Tình trạng, nút xoá dòng.
   - Ô Thẻ tai có menu nhỏ đổi "Thẻ kho ▾" / "Thẻ mang sẵn".
     - Thẻ kho thì chọn trong danh sách FREE. Mở khung là `fillStock` điền sẵn thẻ liên tiếp.
     - Thẻ mang sẵn thì gõ mã.
   - "+ Thêm dòng" ở cuối, tối đa 50 dòng. Mở khung có sẵn **1** dòng.
   - Nhiệt từ 39,5 trở lên thì `settleRow` và truyền `wellLocked` vào picker.
   - Tick dấu hiệu dễ lây thì dưới dòng đó hiện lựa chọn "Chuyển sang {chuồng cách ly}". Có nhiều chuồng cách ly thì cho chọn. Lựa chọn này đặt `isolationBarnId`.
5. **Chân form**
   - Trái: "Còn N chỗ cần sửa: dòng 2 · dòng 5", mỗi tên là nút focus đúng ô.
   - Phải: nút "Lưu · nhập {n} con". Nút tắt khi còn lỗi hoặc đang gửi.

**Hành vi:**
- **Lỗi từ server**
  - `serverRowError(message)` có kết quả thì tô ô đó.
  - Message bắt đầu bằng `barnId:` / `newBarn:` thì hiện lỗi ở `BarnShortage`. Bắt đầu bằng `keeperMembershipIds:` thì hiện ở hàng Người quản lý lô.
  - Lỗi `data` của Bean Validation thì đọc key `cows[i].field`.
  - Còn lại hiện một dòng lỗi trên chân form.
  - **Không** xoá dòng nào đã gõ.
- **`Idempotency-Key`:** giữ trong `useRef`, chỉ tạo key mới khi mở khung. Thành công rồi thì đóng khung.
- **Báo xong:** hiện thông báo ngắn "Đã nhập {n} con vào lô {lotName}". Thêm prop `onDone(text: string)` cho `SelfIntakeDrawer`. `BarnsPage` truyền `setNotice` vào, vì trang này đã có state `notice` và dải thông báo (khoảng dòng 53 và 246).
- **Đóng khung khi đã gõ dở:** hỏi `ConfirmDialog` "Bỏ các dòng đã nhập?". Không dùng `window.confirm`.

- [ ] **Step 1: Dựng `BarnShortage` và `SelfIntakeTable`, rồi ráp vào `SelfIntakeDrawer`.**
- [ ] **Step 2: Kiểm tra.** Chạy `npm run typecheck && npm run lint` và chạy lại test Task 5. Kỳ vọng: sạch, PASS.
- [ ] **Step 3: Thử trên dev** (core build lại có migration mới, web `npm run dev`). Đăng nhập chủ trại demo, trang Chuồng, chuồng trống:
  1. Nhập 3 con: 2 thẻ kho, 1 thẻ mang sẵn. Lưu xong, thẻ chuồng hiện lô mới và 3 con.
  2. Gõ nhiệt 39,5 thì ô Khoẻ khoá. Gõ 39,4 thì mở lại.
  3. Hai dòng cùng mã thì dòng sau đỏ, chân form có "dòng 2".
  4. Nhập nhiều hơn chỗ trống thì hiện khối thiếu chỗ. Tạo chuồng mới rồi Lưu: trang Chuồng có chuồng mới cùng lô.
  5. Tắt mạng, bấm Lưu, bật mạng, bấm lại. Chỉ có một bộ bò.
  6. Mở trang con bò vừa nhập: lịch sử có dòng nhập, người ghi là chủ trại.

  Chụp màn hình ở cửa sổ 1728×996.
- [ ] **Step 4: Dừng, báo file đã đổi và ảnh chụp.**

---

### Task 8: Khung Giao có thêm "Tạo chuồng mới"

**Files:**
- Modify: `apps/web-admin/src/modules/tenant/tasks/components/NewTaskSheet.tsx`
  - phần thiếu chỗ quanh dòng ~1749 ("Thêm chuồng cho … con còn lại");
  - `penPlan` ~695;
  - `submit` ~780.

**Interfaces:**
- Consumes: `NewIntake.newBarn` (Task 4), `barnPlan` (Task 5).

**Thay đổi:**
- Ở khối thiếu chỗ đang có, thêm lựa chọn "Tạo chuồng mới: [tên] sức chứa [số]" giống `BarnShortage`.
- `penPlan` tính cả chuồng mới, lấp sau các chuồng có sẵn.
- `intakeReady` cho qua khi `short === 0` nhờ chuồng mới.
- `submit` gửi `newBarn`.
- **Không đổi cách chọn thẻ của khung Giao.** Chế độ "Thẻ kho" / "Thẻ mang sẵn + phần còn lại lấy kho hoặc đọc lúc nhận" đã cho trộn thẻ theo từng con như mục 5.4 cần.

- [ ] **Step 1: Chạy impact.** Chạy `node .gitnexus/run.cjs impact "NewTaskSheet" --direction upstream --repo .`, ghi vào báo cáo.
- [ ] **Step 2: Sửa** như trên.
- [ ] **Step 3: Kiểm tra.** Chạy `npm run typecheck && npm run lint`. Thử trên dev: Việc hôm nay → Giao việc → Nhập bò, số con > chỗ trống, tạo chuồng mới, Giao. Phiếu ở Duyệt việc ghi đủ hai chuồng.
- [ ] **Step 4: Dừng, báo file đã đổi.**

---

### Task 9: Bản dịch, kiểm tra cuối, phân tích thay đổi

**Files:**
- Modify: `apps/web-admin/src/locales/{vi,en,pseudo}.po` và `.ts` (sinh lại)

- [ ] **Step 1: Dịch.**
  - `cd apps/web-admin && npm run i18n`. Điền tiếng Anh cho các chuỗi mới trong `en.po`.
  - Chạy lại `npm run i18n:compile`, rồi `npm run i18n:check`. Kỳ vọng: không thiếu chuỗi.
- [ ] **Step 2: Chạy hết phần web.** Lệnh: `npm run typecheck && npm run lint && node --test src/**/__tests__/*.test.ts`. Kỳ vọng: sạch, PASS.
- [ ] **Step 3: Chạy test server.** Chạy mọi test của Task 1–3, cộng `TaskAcceptanceIntegrationTest`, `CattleLifecycleIntegrationTest`, `BarnSlotIntegrationTest`, `LotBarnIntegrationTest`. Kỳ vọng: PASS.
- [ ] **Step 4: Phân tích thay đổi.**
  - Lệnh: `node .gitnexus/run.cjs detect-changes --scope all --repo .`
  - Có `partial`/`truncated` thì chạy lại.
  - Báo mọi mục HIGH/CRITICAL.
- [ ] **Step 5: Báo cáo cuối và dừng.** Gồm: danh sách file theo task, số migration, kết quả test, ảnh chụp Task 7. Chủ dự án xem rồi mới commit.
