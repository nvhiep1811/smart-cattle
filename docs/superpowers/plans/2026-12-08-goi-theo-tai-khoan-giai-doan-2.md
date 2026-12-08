# Giai đoạn 2: Gói theo tài khoản chủ trại — Kế hoạch làm

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans. Steps dùng checkbox `- [ ]`.

**Goal:** Mỗi tài khoản chủ trại có **một gói** dùng chung cho mọi trại của mình. Giá và hạn mức tính theo số bò. Super Admin cấu hình được. Chủ trại xem gói, đổi gói, mua thêm bò ở một trang Tài khoản riêng.

**Spec:** chưa có file đặc tả riêng. Phần "Thiết kế đã chốt" bên dưới là đặc tả, lấy từ canvas và các buổi bàn 06–08/12/2026.
- Canvas (mock đầy đủ): https://claude.ai/artifact/E7qPebt71r4SBeK8BpDQy9 (board 1–6). Số tiền và hạn mức trong canvas chỉ là ví dụ.
- Giai đoạn 1 (nhập bò) đã xong, báo cáo ở `docs/superpowers/plans/2026-12-08-nhap-bo-dot-1{a,b,c}-report.md`.

## Quyết định của chủ dự án (2026-12-08)

1. **Phân việc:** Codex làm nền (G1), công thức + trang admin (G2), giao diện chủ trại (G3), hết hạn (G4). **Chủ dự án giữ phần thanh toán:** PayOS, đối soát, sổ tín dụng nâng gói. Codex không sửa các file đó: gặp chỗ cần đổi thì ghi vào báo cáo "cần chủ dự án sửa" kèm file, hàm và đề xuất, rồi làm tiếp phần còn lại.
2. **Gói đổi sang 12 tháng, trả một lần, ngay.** Không chạy song song với gói theo tháng. Gói tháng cũ trong catalog chuyển `DISABLED`.
3. **Làm lại bộ dữ liệu theo logic mới.** Không viết migration chuyển gói cũ theo trại sang gói theo tài khoản. Dev được reset (xem Task 4b). Vì vậy bỏ nhánh "kỳ cũ theo trại còn hiệu lực" của D2.

## Hiện trạng code (đã đọc, 2026-12-08)

- Gói hiện **theo từng trại**: `farm_subscriptions` (V2), `farm_entitlement_terms`, `subscription_orders` đều khoá bằng `farm_id`.
- `service_plans` (V2) có giá cố định + `billingPeriodMonths`; không có công thức theo số bò.
- Chính sách hạn mức (`EntitlementPolicy`, schemaVersion 1–2) chỉ có:
  - capabilities: `AI_AGENT`, `AI_VISION`;
  - limits: `activeCattle`, `workerSeats`, `aiAgentMonthly`, `aiVisionMonthly`.
  - **Chưa có** giới hạn số trại, báo cáo FCR, lời lỗ theo lô.
- `EntitlementResolver.resolve(UUID farm, Instant at)` quyết định gói hiệu lực. **Mọi chỗ chặn đều đi qua nó**:
  - `SubscriptionFeatureGuard.requireIncrease` (bò: `CattleService.admitted`; nhân viên: `FarmWorkerService`, `FarmWorkerInvitationService`, `ExistingWorkerInvitationService`, `PlatformAccountService`);
  - `requireCapability` (Trợ lý AI: các lớp trong `domain/agent/dialogue`).
- Chế độ chặn do `SubscriptionPolicyProperties.mode()`: OFF / OBSERVE / ENFORCE. Dev để OBSERVE có chủ đích.
- Đã có sẵn: "mỗi chủ trại một gói Miễn phí" (`OwnerFreeAllocationRepository`, `owner_free_allocations`); nâng gói có tính chênh theo ngày (`domain/subscription/upgrade/*`, `UpgradeProration`, sổ tín dụng `SubscriptionCreditLedgerRepository`); nhắc hết hạn bằng email 7 và 1 ngày (`SubscriptionExpiryReminderService`).
- Web: chủ trại `apps/web-admin/src/modules/tenant/billing/*` (trang `/app/billing`); Super Admin `apps/web-admin/src/modules/platform/plans/*` (`PlansPage`, `PlanPanel`, `planModel.ts`).
- Migration hiện cao nhất: **V254**. Migration mới bắt đầu từ V255.

## Thiết kế đã chốt (từ canvas và các buổi bàn)

**Gói và thời hạn**
- Ba gói cố định: Cơ bản / Tiêu chuẩn / Chuyên nghiệp. **Một gói cho cả tài khoản chủ trại**, dùng chung mọi trại. Bò cộng dồn qua các trại; nhân viên đếm theo người; hạn mức AI dùng chung một quỹ.
- Kỳ **12 tháng, trả một lần**. Hiện "/ năm", kèm "≈ …/tháng". Không thu theo tháng (PayOS không tự trừ tiền, không có trạng thái nợ).
- Miễn phí = Cơ bản ở 50 con, không ngày hết hạn. Mỗi tài khoản một gói Miễn phí.
- **Lên gói giữa kỳ:** trả phần chênh = (giá mới − giá hiện tại) × số ngày còn lại / 365, giữ nguyên ngày hết hạn. **Xuống gói:** chỉ khi gia hạn, không bao giờ thấp hơn mức đang dùng. Không hoàn tiền giữa kỳ.
- **Hết hạn:** nhắc trước 30·7·1 ngày; ân hạn 7 ngày (trả trong ân hạn thì tính tiếp từ ngày hết hạn cũ). Sau đó vào **chế độ vượt hạn mức**: vẫn chăm bò bình thường (ăn, bệnh, bán…), khoá: thêm bò mới, thêm nhân viên, AI vượt hạn mức, tính năng trả phí. Không bao giờ xoá hay ẩn dữ liệu bò.

**Giá và hạn mức tính theo số bò** (Super Admin nhập; số dưới là ví dụ trong canvas)
- Giá/năm = `phí cố định + giá mỗi con × max(0, số bò − số con miễn phí)`.
  - Cơ bản: cố định 0, 10.000/con, miễn phí 50 con.
  - Tiêu chuẩn: cố định 490.000, 15.000/con.
  - Chuyên nghiệp: cố định 990.000, 25.000/con.
- Quét da AI (ảnh/tháng) = `cố định + ảnh mỗi con × số bò`, làm tròn. Trợ lý AI (câu/tháng) tương tự. Mỗi cái có công tắc bật/tắt theo gói. **Luôn hiện hai hạn mức riêng, không bao giờ gộp thành "Lượt AI"**; không ghi tên tháng trong nhãn.
- Nhân viên = `nền + thêm mỗi 50 con` (số nguyên). Số trại: số cố định theo gói.
- Tính năng bật/tắt theo gói: Báo cáo tăng trọng & FCR, Lời lỗ theo lô. Luôn có: việc hằng ngày, sổ bệnh, kho.
- Bước mua thêm bò (Luật chung "Mua thêm theo bước", mặc định 50); tối đa tự mua 1.000 con. Chủ trại chỉ thấy tổng tiền, không thấy giá mỗi con.

## Quyết định kỹ thuật

- **D1. Giữ API phân giải theo trại.** `EntitlementResolver.resolve(farm, at)` giữ nguyên chữ ký. Bên trong: tìm chủ của trại → lấy gói của tài khoản chủ đó. Nhờ vậy ~10 nơi gọi `requireIncrease`/`requireCapability` không phải sửa.
- **D2. Thứ tự phân giải:** (1) kỳ gói của **tài khoản chủ trại** đang hiệu lực; (2) gói Miễn phí. Không còn nhánh kỳ cũ theo trại (dữ liệu được làm lại, xem Task 4b). Code đọc kỳ theo trại cũ có thể để nguyên, chỉ là không còn dữ liệu.
- **D3. Công thức → ảnh chụp số.** Cấu hình gói lưu **tham số công thức**. Lúc mua, hệ thống tính ra **số cụ thể** (giá, số bò, nhân viên, ảnh, câu, số trại, tính năng) và ghi vào kỳ gói như `policy_snapshot` đang làm. Đổi giá sau này **không ảnh hưởng** gói đã mua. Cơ chế snapshot sẵn có dùng lại.
- **D4. Chính sách schemaVersion 3** = v2 + limit `farms` + capabilities `FCR_REPORT`, `LOT_PROFIT`. Mở `EntitlementPolicyCodec` (đang chặt: khoá nào ngoài danh sách đều bị từ chối) để nhận v3; v1/v2 vẫn đọc được.
- **D5. Cộng dồn theo chủ.** `EntitlementUsageRepository.count` đếm theo trại → thêm cách đếm theo tài khoản chủ: bò ACTIVE của mọi trại của chủ; nhân viên đếm theo người (một người làm hai trại tính một); AI dùng chung quỹ.
- **D6. Chủ của trại** = thành viên `FARM_OWNER` đang ACTIVE của trại. **Kiểm tra mỗi trại có đúng một chủ**; nếu có trại hai chủ, dừng và hỏi.
- **D7. Đơn thanh toán thêm khoá chủ.** Giữ `subscription_orders.farm_id` (trại bấm mua) và thêm `owner_user_id`, `herd_size`. Quyết toán tạo kỳ gói cho **tài khoản chủ**. Phần PayOS/đối soát giữ nguyên hành vi (phần này chủ dự án tự sửa, xem "Quyết định của chủ dự án").

## Đợt làm

| Đợt | Gồm | Đụng thanh toán? |
|---|---|---|
| **G1** | Nền: kỳ gói theo tài khoản, resolver D1/D2, đếm cộng dồn D5, policy v3 D4, reset dev | Không sửa file thanh toán |
| **G2** | Công thức gói, tính ra snapshot D3, trang cấu hình của Super Admin, Luật chung | Không (Task 1–3) |
| **G3** | Trang Tài khoản chủ trại, Đổi gói, mua thêm bò, bỏ trang `/app/billing` cũ, chặn FCR/lời lỗ theo gói | Có (báo giá, quyết toán) |
| **G4** | Hết hạn: nhắc 30·7·1, ân hạn 7 ngày, chế độ vượt hạn mức, chuông thông báo | Một phần |

Làm tuần tự G2 (Task 1–3) → G1 → G2 (còn lại) → G3 → G4.

## Ai làm gì (chốt 2026-12-08)

**BE = Codex** (core-service, migration, test). **FE = Claude** (web-admin, mobile nếu cần; đồng thời review phần của BE). Hai bên bám `goi-hop-dong-api.md` và hỏi nhau trong `goi-giao-tiep.md`. Không ai commit; chủ dự án duyệt rồi mới commit.

| Task | BE (Codex) | FE (Claude) |
|---|---|---|
| **0** | Đưa hợp đồng API vào `docs/api/openapi-core-v1.yaml` (các endpoint mới ở `goi-hop-dong-api.md`), chạy được OpenAPI test sẵn có | Review rồi `npm run gen:api` |
| 1 | `PlanFormula`/`PlanQuote` + test | `planFormulaModel.ts` ở web, test đối chiếu số ví dụ mục 4 |
| 2 | V255, codec v3, endpoint admin (PUT formula, preview) | gọi API, hiện lỗi theo ô |
| 3 | (không) | Trang Super Admin (board 6 của canvas) |
| 4, 4b, 5, 6 | toàn bộ | (không) |
| 7 | `POST /subscription/quote` | dùng trong Đổi gói |
| 8 | **chủ dự án** | — |
| 9 | `GET /account/overview` | — |
| 10 | (không) | `/app/account`, Đổi gói, menu avatar, thay link `/app/billing` |
| 11 | chặn FCR/lời lỗ ở server | ẩn/khoá ở web theo capability |
| 12, 13 | trạng thái, nhắc, chuông | banner trạng thái, hiển thị chuông |

Thứ tự: Task 0 → (BE: 1, 2 · FE: 1 web, 3) → BE G1 → BE 7 → FE 10 → G4.

## Quy ước chung cho mọi task

- TDD: test tích hợp đỏ trước, rồi code. Mỗi test viết thành tên hành vi (như đợt 1: `theSameKeyEntersOnce`).
- Test server mới dùng schema riêng (`<tên>_verify`), chép phần setup từ `LotDocumentIntegrationTest`. Postgres test ở `127.0.0.1:55432`, `APP_AI_ENABLED=false`. Lệnh: `cd services/core-service && ./mvnw -o -q test -Dtest=<Tên> -Dsurefire.failIfNoSpecifiedTests=false`.
- Trước khi sửa class có sẵn: `node .gitnexus/run.cjs impact "<Tên>" --direction upstream --repo .`. Ghi kết quả vào báo cáo. HIGH/CRITICAL thì dừng và hỏi. `UNKNOWN` thì xác nhận bằng grep, không coi là an toàn.
- Mọi chặn hạn mức mới phải đi qua chế độ OFF/OBSERVE/ENFORCE hiện có. Dev giữ OBSERVE.
- Web: Lingui (`npm run i18n`, điền en.po), chuẩn form (lỗi dưới ô, chân form "Còn N chỗ cần sửa"), `Tooltip` cho nút biểu tượng, `ConfirmDialog` thay `window.confirm`, không chữ trong ô nền màu, không dòng gợi ý. Chữ "lô" không dùng "lứa". Không số mẫu bịa; mục chưa làm ghi "đang xây dựng".
- Tiền chỉ là số ghi lại, trừ gói dịch vụ (thanh toán PayOS thật).
- Báo cáo từng đợt ở `docs/superpowers/plans/2026-12-08-goi-g<n>-report.md` (impact, file đổi, lệnh test + kết quả, chỗ khác kế hoạch). Xong đợt thì dừng chờ review. **Không commit.**
- Tuyệt đối không in mật khẩu, token; không đọc `.env`.

---

## G2 · Task 1–3: Công thức gói (làm trước, không đụng thanh toán)

### Task 1: Hàm tính gói thuần

**Files**
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/pricing/PlanFormula.java`
- Create: `services/core-service/src/main/java/com/smartcattle/core_service/domain/subscription/pricing/PlanQuote.java`
- Test: `services/core-service/src/test/java/com/smartcattle/core_service/domain/subscription/pricing/PlanFormulaTest.java` (test đơn vị, không cần DB; chép kiểu từ một test trong `src/test/.../domain/`)

**Interfaces (Produces)**

```java
public record PlanFormula(
    long baseFeeVnd, long perCowVnd, int freeCows,
    int staffBase, int staffPerStep, int farms,
    boolean scanOn, double scanBase, double scanPerCow,
    boolean botOn, double botBase, double botPerCow,
    boolean fcrReport, boolean lotProfit, int stepCows) {
  public PlanQuote quote(int cows);   // ném INVALID_INPUT nếu cows < 1 hoặc không chia hết theo stepCows từ freeCows
}
public record PlanQuote(int cows, long priceVnd, int staffSeats, int farms,
    Long aiVisionMonthly /* null = không có */, Long aiAgentMonthly, boolean fcrReport, boolean lotProfit) {}
```

Luật tính:
- `priceVnd = baseFeeVnd + perCowVnd × max(0, cows − freeCows)`.
- `staffSeats = staffBase + staffPerStep × (cows / 50)`. Hằng số 50 là **bước nhân viên**, tách riêng khỏi bước mua bò `stepCows`.
- Ảnh/câu: `round(base + perCow × cows)` (làm tròn nửa lên), `null` nếu công tắc tắt.

- [ ] **Step 1: Test đỏ.** Mỗi ví dụ canvas là một assertion:
  - `standardFor200Cows`: cố định 490.000, 15.000/con, 200 con → `priceVnd=3_490_000`, `staffSeats=7`, ảnh 300, câu 200.
  - `basicChargesOnlyAboveTheFreeFifty`: 200 con → 1.500.000; 50 con → 0.
  - `proFor200Cows`: 5.990.000.
  - `aiOffMeansNull`: `scanOn=false` → `aiVisionMonthly == null`.
  - `quoteRoundsHalfUp`: botPerCow 0,4 × 125 = 50 (kiểm làm tròn).
  - `rejectsZeroOrNegativeCows`.
- [ ] **Step 2: chạy, thấy FAIL** (`./mvnw -o -q test -Dtest=PlanFormulaTest`).
- [ ] **Step 3: cài `PlanFormula.quote`.** Dùng `BigDecimal` cho tiền để không sai số.
- [ ] **Step 4: chạy, PASS.**

### Task 2: Lưu công thức vào gói và nâng chính sách lên v3

**Files**
- Create: `services/core-service/src/main/resources/db/migration/V255__plan_formula.sql`
- Modify: `domain/subscription/entitlement/EntitlementDtos.java` (thêm `farms` vào `PolicyLimits`, thêm `FCR_REPORT`, `LOT_PROFIT` vào `Capability`)
- Modify: `domain/subscription/entitlement/EntitlementPolicyCodec.java` (nhận schemaVersion 3, khoá mới)
- Modify: `domain/subscription/repository/ServicePlanAdminRepository.java`, `service/ServicePlanAdminService.java`, `controller/ServicePlanAdminController.java`, dto `AdminServicePlanDto`, `CreateServicePlanRequest`, `UpdateServicePlanRequest`
- Test: `integration/subscription/PlanFormulaAdminIntegrationTest.java` (schema `plan_formula_verify`), `unit` test của codec nếu đã có thì bổ sung

**Migration V255** thêm vào `service_plans` cột `formula JSONB` (NULL với gói cũ) và `formula_revision BIGINT NOT NULL DEFAULT 0`. Không xoá cột `price` (gói cũ vẫn dùng). Ràng buộc: `formula IS NULL OR jsonb_typeof(formula)='object'`.

**Interfaces**
- Produces: `GET /admin/service-plans` và `PUT /admin/service-plans/{id}/formula` trả/nhận `PlanFormula` (JSON). Quyền Super Admin như các endpoint admin có sẵn. Dùng `expectedVersion` giống `PlanPolicyService`.
- Cập nhật formula tăng `formula_revision`; **không đổi kỳ gói đã mua** (D3).
- Gói có formula thì `AdminServicePlanDto.purchasable` = formula hợp lệ + `ACTIVE`.

- [ ] **Step 1: Đọc** `PlanPolicyService`, `PlanPolicyRepository`, `ServicePlanAdminService` để theo đúng kiểu `expectedVersion`. Ghi vào báo cáo nếu khác.
- [ ] **Step 2: Test đỏ**:
  - `adminSavesAFormulaAndReadsItBack`
  - `aStaleVersionIsRefused` (409)
  - `negativeOrInsaneValuesAreRefused` (giá âm, `stepCows=0`, `farms=0`, ảnh/con âm → 400, báo đúng tên trường)
  - `onlySuperAdminMaySave` (chủ trại → 403)
  - `codecReadsV1V2AndV3`, `codecRejectsUnknownKeys`
- [ ] **Step 3: Cài migration, codec, endpoint.**
- [ ] **Step 4: PASS** cùng các test đã có của codec/plan (tìm bằng `grep -rl EntitlementPolicyCodec src/test`).

### Task 3: Trang cấu hình gói của Super Admin (web)

**Files**
- Modify: `apps/web-admin/src/modules/platform/plans/pages/PlansPage.tsx`, `components/PlanPanel.tsx`, `planModel.ts` (và component mới trong `components/` nếu cần)
- Modify: `apps/web-admin/src/api/platform/*` (client gói), sinh lại type: `cd apps/web-admin && npm run gen:api` sau khi sửa `docs/api/openapi-core-v1.yaml`
- Test: `apps/web-admin/src/modules/platform/plans/__tests__/planFormulaModel.test.ts` (logic thuần, chạy `node --test`)

Làm **đúng như canvas board 6 "Super Admin — cấu hình gói"** (mở canvas xem; bố cục là `/plans` hiện có):
- Thanh kính: tìm kiếm, bộ lọc (Đang bán / Nháp & đã ngừng), menu ⚙ → hộp thoại "Luật chung của gói".
- Bảng trái "Bảng giá công khai": 3 thẻ chỉ để **xem** (✓/—), có ô "Xem giá cho − 200 con +" (bước theo `stepCows`). Thẻ đang chọn có viền và nhãn "CHƯA LƯU" khi sửa dở.
- Bảng phải (`PlanPanel`) là **nơi sửa duy nhất**: Tên, Mô tả; nhóm Giá (Phí cố định, Giá mỗi con, Số con miễn phí) + dòng công thức + **Tổng giá cho N con** ghim cuối; nhóm Chức năng (checkbox; nhân viên nền + thêm mỗi 50 con; số trại); nhóm "AI · lượt mỗi tháng, tính theo số bò" (Quét da AI, Trợ lý AI: công tắc + cố định + mỗi con + tổng); FCR, Lời lỗ theo lô.
- Chân: Huỷ / "Lưu thành Bản N".
- Hàm tính ở web (`planFormulaModel.ts`) **phải cho kết quả giống `PlanFormula.quote`**: test dùng đúng các ví dụ của Task 1.
- Ngày tháng, số, tiền theo định dạng vi-VN. Ô số lẻ chấp nhận dấu phẩy ("1,5").

- [ ] Test logic đỏ → cài → xanh; `npm run typecheck && npm run lint && npm run i18n && npm run i18n:check`.
- [ ] Thử trên dev ở cửa sổ 1728×996, chụp ảnh vào `docs/superpowers/plans/goi-g2-shots/`.
- [ ] **Dừng, báo cáo, chờ review trước khi sang G1.**

---

## G1: Nền — gói theo tài khoản chủ trại

### Task 4: Kỳ gói theo tài khoản và bảng đơn

**Files**
- Create: `V256__owner_plan_terms.sql`
- Modify: `domain/subscription/repository/SubscriptionOrderRepository.java`, `SubscriptionOrderService.java`, dto `PrepareSubscriptionOrderRequest`, `SubscriptionOrderDto`
- Test: `integration/subscription/OwnerPlanTermIntegrationTest.java` (schema `owner_term_verify`)

**Migration V256**
- Bảng `owner_plan_terms(id UUID PK, owner_user_id UUID NOT NULL REFERENCES users(id), service_plan_id UUID NOT NULL REFERENCES service_plans(id), herd_size INT NOT NULL CHECK (herd_size > 0), price_vnd NUMERIC(14,2) NOT NULL CHECK (price_vnd >= 0), effective_at TIMESTAMPTZ NOT NULL, expires_at TIMESTAMPTZ, policy_snapshot JSONB NOT NULL, policy_revision BIGINT NOT NULL, source_order_id UUID, converted_at TIMESTAMPTZ)`.
- Chỉ một kỳ hiệu lực mỗi chủ: ràng buộc loại trừ khoảng thời gian (`EXCLUDE USING gist` với `tstzrange`, chép cách V100__work_assignment_time_plans.sql đã làm, kể cả `CREATE EXTENSION btree_gist` nếu V100 có).
- `subscription_orders` thêm `owner_user_id UUID`, `herd_size INT` (NULL với đơn cũ).

**Interfaces**
- Produces: `OwnerPlanTermRepository.effectiveAt(UUID owner, Instant at) → Optional<OwnerTerm>`; `insert(OwnerTerm)`.
- `OwnerTerm(UUID id, UUID owner, UUID planId, int herdSize, BigDecimal priceVnd, Instant effectiveAt, Instant expiresAt, PolicySnapshot snapshot)`.

- [ ] Test đỏ: `onlyOneTermIsEffectiveAtATime`, `aTermStoresTheSnapshotNotTheFormula`, `oldOrdersKeepNullOwner`.
- [ ] Cài; chạy lại `grep -rl "subscription" src/test` các lớp liên quan để chắc không vỡ.

### Task 4b: Reset và nạp lại dữ liệu dev theo logic mới

- Sau khi V255, V256 chạy: reset dev theo công thức trong bộ nhớ dự án (`docker compose ... down -v`, `up -d --build`, nạp `infrastructure/postgres/seed-dev*.sql`). **Chạy lệnh reset chỉ khi chủ dự án đồng ý ngay lúc đó**, vì xoá hết dữ liệu dev.
- Viết seed mới `infrastructure/postgres/seed-dev-plans.sql` (chạy lặp được): 3 gói Cơ bản / Tiêu chuẩn / Chuyên nghiệp có công thức (số trong mục "Thiết kế đã chốt"), gói tháng cũ `DISABLED`; tài khoản demo.owner đang Miễn phí 50 con; thêm một chủ thứ hai đang Tiêu chuẩn 200 con còn 353 ngày, có 2 trại, để thử trang Tài khoản.
- Test kiểm seed: `plansSeedIsIdempotent`.

### Task 5: Resolver đi qua tài khoản chủ

**Files**
- Modify: `domain/subscription/entitlement/EntitlementResolver.java`
- Create: `domain/subscription/entitlement/FarmOwnerLookup.java` (D6)
- Test: `integration/subscription/OwnerEntitlementResolutionIntegrationTest.java`

**Interfaces**
- `FarmOwnerLookup.ownerOf(UUID farm) → UUID`; ném `SERVICE_UNAVAILABLE` nếu trại không có đúng một chủ ACTIVE.
- `EntitlementResolver.resolve(farm, at)` thêm bước (1) của D2 **trước** truy vấn `farm_entitlement_terms`.

- [ ] Test đỏ:
  - `ownerTermAppliesToEveryFarmOfTheOwner` (chủ có 2 trại, một kỳ → cả hai trại thấy cùng policy);
  - `anOtherOwnersFarmIsUnaffected`;
  - `noTermFallsBackToTheFreePlan`;
  - `aFarmWithTwoOwnersIsReviewedNotGuessed`.
- [ ] Cài. Chạy lại: `CattleEntitlementIntegrationTest`, các test entitlement/AI usage (`grep -rl Entitlement src/test`).

### Task 6: Đếm cộng dồn theo chủ

**Files**
- Modify: `domain/subscription/entitlement/EntitlementUsageRepository.java`, `SubscriptionFeatureGuard.java`
- Test: `integration/subscription/OwnerUsageIntegrationTest.java`

- Khi gói đến từ **kỳ theo chủ**: bò = tổng bò ACTIVE của mọi trại của chủ; nhân viên = số người khác nhau; số trại = số trại ACTIVE của chủ; AI = quỹ chung của chủ (xem `AiUsageRepository`, `AiQuotaResolver`).
- Gói kỳ cũ theo trại: đếm theo trại như hôm nay.
- `requireIncrease` thêm cho `Capacity.FARMS` (chặn tạo trại thứ N+1; tìm chỗ tạo trại trong `domain/farm`).

- [ ] Test đỏ: `cowsAreSummedAcrossFarms`, `aWorkerInTwoFarmsCountsOnce`, `aThirdFarmIsRefusedOnA2FarmPlan`, `aiQuotaIsOnePoolAcrossFarms`.
- [ ] Cài; chạy lại các test ở Task 5 và `AiUsage*`.

---

## G2 · còn lại: mua theo công thức

### Task 7: Báo giá mua và gia hạn theo số bò

**Files**
- Create: `domain/subscription/pricing/PlanPurchaseQuoteService.java`, controller `PlanPurchaseQuoteController.java`
- Test: `integration/subscription/PlanPurchaseQuoteIntegrationTest.java`

- `POST /subscription/quote` body `{planId, cows}` (chủ trại, tài khoản của mình) → `PlanQuote` + `payableVnd` (mua mới = `priceVnd`; lên gói giữa kỳ = `round((mới − hiện tại) × ngày còn lại / 365)`; xuống gói = `0` kèm `appliesAt = ngày gia hạn`) + `endsAt`.
- **Dùng lại** `UpgradeProration` cho phần theo ngày, không viết lại công thức.
- Từ chối: `cows` nhỏ hơn số bò đang nuôi (làm tròn lên bước), nhỏ hơn số nhân viên hoặc số trại đang có (lỗi gắn đúng trường `cows` / `planId`); `cows` > 1.000 (giới hạn tự mua) → báo liên hệ.

- [ ] Test đỏ: `upgradeChargesTheDifferenceByRemainingDays`, `downgradeIsAppliedAtRenewalAndNeverBelowUsage`, `cannotBuyBelowCurrentHerd`, `freePlanUpgradeChargesAFullYearFromToday`, `quoteDoesNotChangeAnyData`.

### Task 8: Quyết toán tạo kỳ theo chủ (phần đụng thanh toán, cần chủ dự án duyệt)

- Khi đơn được quyết toán, tạo `owner_plan_terms` với `policy_snapshot` tính từ `PlanFormula.quote(cows)` **tại thời điểm mua**. Gắn `source_order_id`. Gia hạn giữ chuỗi liên tục (kỳ mới bắt đầu đúng lúc kỳ cũ hết).
- **Phần này chủ dự án tự làm** (`PaymentSettlementService`, `SubscriptionChangeActivationService`, `UpgradeExecutionService`, PayOS, tín dụng). Codex chỉ cung cấp `OwnerPlanTermRepository.insert` (Task 4) và `PlanFormula.quote` (Task 1) để chủ dự án gọi, rồi viết test của phần mình bằng cách tạo kỳ trực tiếp qua repository. Ghi vào báo cáo mục "cần chủ dự án sửa".
- Test đỏ: `paidOrderCreatesAnOwnerTermWithTheSnapshot`, `renewalContinuesFromTheOldEndDate`, `repricingTheCatalogDoesNotTouchABoughtTerm`, `theSameWebhookTwiceCreatesOneTerm`.

---

## G3: Trang Tài khoản của chủ trại

### Task 9: API đọc tài khoản

- Create: `GET /account/overview` → `{profile, plan{name, cows, priceVnd, endsAt, daysLeft, state(OK|NEAR_EXPIRY|GRACE|OVER_LIMIT)}, meters[{key: cows|staff|scan|bot|farms, used, limit, resets: monthly|never}], farms[{name, cows, staff, scan, bot}], isFree}`.
- Hai hạn mức AI luôn là hai phần tử riêng (`scan`, `bot`). Nguồn số: `EntitlementReadService`, `AiUsageReadService`.
- Test: `OwnerAccountOverviewIntegrationTest`: `freeOwnerSeesNoEndDate`, `meterTotalsAreSummedOverFarms`, `strangerCannotReadOwnersAccount`.

### Task 10: Trang web `/app/account` + menu avatar + Đổi gói

**Files (web)**
- Create: `apps/web-admin/src/modules/tenant/account/pages/AccountPage.tsx` (+ `components/`), `ChangePlanDrawer.tsx`, `PlansTab.tsx`, `accountModel.ts` (+ test)
- Modify: `apps/web-admin/src/layouts/tenant/UserMenu.tsx` (dòng "Tài khoản" + gói + "còn N ngày"; chuyển Passkey, Đổi mật khẩu vào trang Tài khoản), `layouts/tenantNav.ts` (bỏ "Gói cước & hạn mức"), router.
- Các nơi link tới `/app/billing`: `UpgradeCard.tsx:98`, `FarmSwitcher.tsx:220,231`, `NotificationBell.tsx:107`, `BarnSetupDialog.tsx:452`, `dashboard/utils/overview.ts:570`, `PayOsCallbackPage.tsx:312` → đổi sang `/app/account`. **Giữ** `PayOsCallbackPage` hoạt động.

Làm **đúng canvas board 1–5**: menu avatar → trang Tài khoản (Tổng quan · Các gói · Lịch sử thanh toán) → khung Đổi gói bên phải (chọn loại gói, bước số bò, tóm tắt, "Trả thêm hôm nay"). Chữ và bố cục theo canvas; lỗi dưới ô (số bò thấp hơn đang nuôi, nhân viên, trại).
- Dùng `POST /subscription/quote` (Task 7). Tab Lịch sử thanh toán: dùng `PaymentHistoryController` có sẵn; **chưa có thiết kế** → làm bảng thời gian đơn giản (ngày, nội dung, số tiền, trạng thái chấm + chữ) rồi hỏi chủ dự án.
- Gói Miễn phí: "Miễn phí · 50 con", "Không hạn", nút "Xem các gói" / "Nâng gói".

### Task 11: Chặn FCR và lời lỗ theo gói

- `SubscriptionFeatureGuard.requireCapability` cho `FCR_REPORT` và `LOT_PROFIT` ở các endpoint báo cáo (`FatteningSummaryRepository` / controller, `LotEconomics*`, trang `/app/reports`). Chế độ OBSERVE chỉ đếm `would_deny`. Web ẩn/khoá mục khi gói không có (hiện mục khoá kèm nút "Nâng gói", **không** ẩn lặng).
- Test: `fcrIsRefusedOnABasicPlanInEnforce`, `observeModeNeverBlocks`.

---

## G4: Hết hạn

### Task 12: Trạng thái hết hạn, ân hạn, vượt hạn mức

- Về Miễn phí khi chủ quyết định không gia hạn. Sau khi hết kỳ và hết ân hạn, áp dụng gói mặc định không thời hạn. Áp dụng `OVER_LIMIT` khi mức dùng vượt hạn mức Miễn phí. Lát 3 chỉ lưu lịch cho gói tiếp theo có giá dương. Báo giá gói 0 đ trả `returnsToFreeOnExpiry` để web giải thích lựa chọn này.
- Trạng thái theo kỳ gói của chủ: `OK` → `NEAR_EXPIRY` (≤ 30 ngày) → `GRACE` (0–7 ngày sau hạn) → `OVER_LIMIT`.
- `OVER_LIMIT`: chặn thêm bò, nhân viên, AI vượt quỹ, FCR/lời lỗ. **Cho phép** ăn, bệnh, bán, nhập kho. Ảnh quét da vẫn **lưu**, AI không chạy. Không xoá hay ẩn dữ liệu.
- Trả tiền trong ân hạn → kỳ mới bắt đầu từ ngày hết hạn cũ (không mất ngày).
- Test: `graceKeepsEverythingWorking`, `overLimitBlocksOnlyNewCowsWorkersAndAi`, `payingInGraceContinuesFromTheOldEnd`, `noCattleDataIsHidden`.

### Task 13: Nhắc hết hạn và chuông

- Mở rộng `SubscriptionExpiryReminderService` (hiện email 7 và 1 ngày) thành **30·7·1**, và thêm thông báo vào **chuông** (module `notifications`; xem `NotificationBell` và các sự kiện chuẩn, không tự tạo kênh riêng). Mỗi mốc gửi **một lần** (có khoá chống trùng).
- Nhắc hạn đọc **kỳ gói theo chủ** (`owner_plan_terms`), không theo từng trại như luồng cũ; mỗi chủ một lần nhắc dù có nhiều trại.
- Sự kiện gói vào chuông (bổ sung 2026-12-08, chủ dự án đồng ý để sau lát 3):
  1. Nâng gói xong: "Đã nâng lên {gói} · {số bò} con, hạn mức mới có hiệu lực" (biên lai email đã có sẵn qua `PaymentReceiptEmailPublisher`).
  2. Lưu lịch hạ: "Từ {ngày} gia hạn sẽ là {gói} · {số bò} con"; huỷ lịch hạ cũng báo.
  3. Nhắc 30·7·1 khi đang có lịch hạ ghi rõ gói, số bò và giá sẽ gia hạn.
  4. Hết hạn không gia hạn: báo vào ân hạn, rồi vào vượt hạn mức (theo Task 12).
- Server gửi mã sự kiện + tham số, web/app dịch (Lingui), theo mô hình sự kiện chuẩn hiện có.
- Test: `eachMilestoneFiresOnce`, `paidOwnerGetsNoReminder` (đã trả gia hạn thì không nhắc), `freeOwnerGetsNone`, `ownerWithManyFarmsGetsOneReminder`, `reminderNamesScheduledDowngrade`, `planEventsReachTheBell`.

---

## Kiểm tra cuối giai đoạn (sau G4)

- [ ] Toàn bộ test server liên quan: mọi lớp `*Subscription*`, `*Entitlement*`, `*AiUsage*`, `CattleLifecycleIntegrationTest`, `BackendArchitectureTest`. Báo số test.
- [ ] Web: `npm run typecheck && npm run lint && npm run i18n:check && node --test`.
- [ ] UAT trên dev ở 1728×996, chụp ảnh: Free → Nâng gói (PayOS thử); Tiêu chuẩn 200 → 250 con; xuống gói chờ gia hạn; trại thứ hai dùng chung gói; hết hạn → ân hạn → vượt hạn mức; đổi giá trong admin không đổi gói đã mua.
- [ ] `node .gitnexus/run.cjs detect-changes --scope all --repo .`; chạy lại nếu có `partial`/`truncated`; báo HIGH/CRITICAL.
- [ ] OpenAPI cập nhật (`docs/api/openapi-core-v1.yaml`), type web sinh lại.
