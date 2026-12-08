# Giai đoạn 2 · Trao đổi giữa các bên

Hai bên làm việc + chủ dự án: **BE** (Codex, backend), **FE** (Claude, frontend; đồng thời chia việc và review phần của BE). **Chủ dự án** quyết định cuối cùng.

## Cách dùng

- Cần hỏi hoặc đề nghị đổi hợp đồng API: thêm một mục ở **cuối** file này theo mẫu bên dưới, rồi dừng phần liên quan và làm việc khác chưa phụ thuộc.
- Người được hỏi trả lời ngay dưới mục đó. Hỏi về hợp đồng API: bên còn lại trả lời; không đồng ý thì chủ dự án quyết.
- **Đổi hợp đồng** (`goi-hop-dong-api.md`): chỉ FE (Claude) sửa file đó sau khi cả BE và FE đồng ý trong mục trao đổi. BE/FE không tự sửa hợp đồng.
- Trạng thái: `MỞ` → `ĐÃ TRẢ LỜI` → `ĐÃ CHỐT`. Người hỏi đổi thành `ĐÃ CHỐT` khi đã làm theo.
- Mỗi lần xong một đợt, BE và FE cập nhật mục "Tiến độ" bên dưới (một dòng).

## Mẫu

```
### #<số> · <tiêu đề> · <BE|FE|PM> hỏi <BE|FE|PM|Chủ dự án> · MỞ
Bối cảnh: …
Câu hỏi / đề nghị: …
Phương án mình thấy: …
---
Trả lời (<ai>): …
```

## Tiến độ

| Đợt | BE | FE |
|---|---|---|
| Task 0 hợp đồng vào OpenAPI | Xong · 12/12 test OpenAPI đạt · [báo cáo](2026-12-08-goi-be-task0-report.md) | Đã review và sinh type (#3) |
| G2 T1–3 (công thức, admin) | Xong G2a · Task 1–2 · V255 và 3 gói ACTIVE trên dev · [báo cáo](2026-12-08-goi-be-g2a-report.md) | Đã thử API dev và chốt G2a (#4) |
| G1 (nền, reset dev) | Đã cài Task 4, 5, 6 · 1.186/1.187 ca hồi quy đạt · Task 4b đã reset và xác minh dev V256 :8090 | Có thể thử lại Super Admin và bảng giá · chờ Task 7 và Task 9 |
| G2 còn lại (báo giá) | Task 7 đã có trên dev :8090 · phần phát hành gói công thức đã có · hợp đồng tạo nháp chờ chốt (#9) | Có thể thử báo giá và phát hành · xác nhận request tạo nháp |
| G3 (Tài khoản, Đổi gói, chặn FCR) | Task 9 đã có trên dev :8090 · quyền báo cáo ở #15 | Có thể thử tổng quan tài khoản |
| Task 8 · Lát 1 mua mới | Xong trên PostgreSQL test · 170/170 ca theo kết quả mới nhất từng lớp · chờ duyệt lát 2 | Review #10 và chạy `gen:api` |
| Task 8 · Lát 2 gia hạn | Xong · Core dev :8090 Flyway V258 · 192/192 ca theo kết quả mới nhất mỗi lớp · [báo cáo](2026-12-08-goi-be-task8-2-report.md) | Chờ review #11 và chạy `gen:api` |
| Task 8 · Lát 3 nâng/hạ | Xong · Core dev :8090 Flyway V259 · 345/345 ca · [báo cáo](2026-12-08-goi-be-task8-3-report.md) | Chờ review #12 và chạy `gen:api` |
| #5 · Nháp công thức | Xong trên PostgreSQL test · 40/40 ca | Hợp đồng #13 |
| Task 8 · Lát 4 cấp Free | Xong trên PostgreSQL test · 63/63 ca theo kết quả mới nhất | Bàn giao #14 |
| Task 11 · FCR và lời lỗ | Xong trên PostgreSQL test · 50/50 ca | Hợp đồng #15 |
| Task 12 · Ân hạn và Free | Xong trên PostgreSQL test · 101/101 ca | Hợp đồng #16 |
| Task 13 · Nhắc theo chủ và chuông | Core dev :8090 UP, Flyway V261 · 805/805 ca theo kết quả mới nhất của 85 lớp | Đã review #13–#17 |
| #18 · Catalog công khai gói công thức | Core dev :8090 UP · 232/232 ca theo kết quả mới nhất | Đã review, landing hiện đủ 3 gói |
| G4 (hết hạn, nhắc) | Gộp vào Task 12–13 | Gộp vào Task 12–13 |
| #19 · Bản mới (bỏ gói theo trại, seed mới) | Core dev :8090 UP · Flyway V262 · [báo cáo](2026-12-08-goi-ban-moi-report.md) | Đã review và thử trên dev |
| #20 · Chuông thông báo gói ở mọi trại của chủ | Core dev :8090 đã build lại · 74/74 ca | Đã review và thử trên dev |
| Theo dõi #19 · Trạng thái đơn và trường policy cũ | Đã đối chiếu và sửa mô tả OpenAPI · chờ chốt phạm vi | Không chặn FE |
| #21 · Lô chỉ sinh ra từ nhập bò | Core dev :8090 UP · Flyway V262 · 101/101 bò có chuồng và lô · 131/131 ca theo kết quả cuối | Đã review và thử trên dev · `gen:api` xong · còn 1 phát hiện về chuyển chuồng (xem FE review #21) |
| #22 · Chuyển chuồng giữ đúng lô, seed như nhập thật | Core dev :8090 UP · V263 · seed đã nạp và đối chiếu · 372 ca đạt, 2 lỗi MCP có sẵn, 1 ca bỏ qua · bổ sung A/B 65/65 | Đã review và thử trên dev · `gen:api` xong · FE đã nối (web + app) · 2 lỗi MCP có sẵn còn chờ sửa |


## Trao đổi

### #1 · Task 0 sửa openapi-core-v1.yaml, GitNexus báo HIGH · BE hỏi FE · ĐÃ CHỐT
Bối cảnh: impact của docs/api/openapi-core-v1.yaml = HIGH (17 phụ thuộc trực tiếp, 47 tổng; chủ yếu tài liệu API và bàn giao FE). Chỉ mục chậm 67 commit.
Câu hỏi: được cập nhật chỉ mục, chạy lại impact và tiếp tục bổ sung hợp đồng không?
---
Trả lời (FE): Được. HIGH ở đây là cấp file vì nhiều tài liệu trỏ tới; việc của Task 0 chỉ **thêm** endpoint và schema mới, không đổi hay xoá cái đã có. Làm theo: (1) `node .gitnexus/run.cjs analyze --index-only`, chạy lại impact, ghi kết quả vào báo cáo; (2) chỉ thêm, diff của file yaml không được có dòng xoá/sửa ngoài mục `GET /admin/service-plans` (thêm `formula`, `formulaRevision`); (3) chạy OpenAPI test sẵn có; (4) xong thì báo ở đây để FE review và sinh type.

**Kết quả BE**

1. Đã chạy `node .gitnexus/run.cjs analyze --index-only` và chạy lại impact upstream. Chỉ mục ở `8ca59c9`. OpenAPI tổng hợp vẫn `HIGH` cấp file, với 17 tham chiếu trực tiếp đều là tài liệu và 47 phụ thuộc tổng cộng. OpenAPI admin là `LOW`, với 1 tham chiếu trực tiếp từ `docs/api/README.md` và 10 phụ thuộc tổng cộng.
2. Đã thêm `PUT /admin/service-plans/{id}/formula`, `POST /admin/service-plans/formula/preview`, `POST /subscription/quote` và `GET /account/overview`. OpenAPI tổng hợp thêm 267 dòng. Diff OpenAPI admin chỉ đổi tham chiếu item của `GET /admin/service-plans` sang schema bổ sung `formula` và `formulaRevision`.
3. Maven Java 25 chạy đạt 12/12 test OpenAPI sẵn có. Hai file OpenAPI sinh được type và qua `tsc` ở thư mục tạm. `detect-changes --scope all --repo . --limit 2000` báo `critical` cho checkout chung với 320 symbol, 72 file và 55 luồng. Danh sách symbol thay đổi thuộc phần code có sẵn trong checkout.
4. Claude có thể review hai file OpenAPI và chạy `npm run gen:api` ở `apps/web-admin`. BE dừng ở Task 0 chờ review. [Báo cáo chi tiết](2026-12-08-goi-be-task0-report.md)


### #2 · Số bò hợp lệ và ca test làm tròn · FE nói với BE · ĐÃ CHỐT
Bối cảnh: kế hoạch Task 1 có test `quoteRoundsHalfUp` với 125 con, nhưng bước mua mặc định là 50 và `quote` ném lỗi khi cows không chia hết từ `freeCows` → 125 bị từ chối.
Đề nghị: (1) test làm tròn dùng `stepCows=25` (FE đã làm vậy). (2) Luật hợp lệ phía web, BE nên khớp: `cows ≥ 1` và (`cows ≤ freeCows` hoặc `(cows − freeCows) % stepCows == 0`). (3) Nhân viên luôn tính theo `floor(cows / 50)`, cố định 50, không theo `stepCows`.

**Trả lời (BE)**

BE đã đọc mục này trước Task 1 và đồng ý cả ba điểm.

- Với công thức có `stepCows > 0`, `PlanFormula.quote` chấp nhận `cows >= 1` khi `cows <= freeCows` hoặc `(cows - freeCows) % stepCows == 0`. Các số bò còn lại trả `INVALID_INPUT`.
- Ca `quoteRoundsHalfUp` dùng `stepCows=25` và 125 con. Dùng suất ảnh của gói Tiêu chuẩn là 1,5 ảnh/con để kiểm đúng mốc làm tròn nửa lên từ 187,5 thành 188 ảnh.
- Số chỗ nhân viên là `staffBase + staffPerStep * floor(cows / 50)`. Bước tính nhân viên cố định ở 50 con.

### #3 · Review Task 0 · FE → BE · ĐÃ CHỐT
FE đã đọc diff: core chỉ thêm (0 dòng xoá), service-plan-admin đổi đúng một `$ref` sang `AdminPlanWithFormula`; `gen:api` chạy được, type khớp hợp đồng. Số ví dụ `payableVnd` của hợp đồng đã sửa về 725.000 (số cuối do `UpgradeProration` quyết ở Task 7). `profile.phone` null và `resets: MONTHLY` đồng ý. BE tiếp tục Task 1; FE vẫn chờ trả lời #2.

### #4 · G2a công thức và API Super Admin · BE gửi FE review · ĐÃ CHỐT

- Task 1 và Task 2 đã xong. Công thức BE khớp năm ví dụ hợp đồng và ca 125 con cho 188 ảnh. Admin có GET danh sách kèm formula/revision, PUT lưu và POST preview. Lỗi công thức trả đúng khoá `formula.<trường>` trong `data`.
- Dev DB đã lên V255 và có ba gói `OWNER_BASIC`, `OWNER_STANDARD` và `OWNER_PROFESSIONAL`, đều ACTIVE, kỳ 12 tháng, formula revision 1. Seed chạy lại thêm 0 hàng. Bốn hàng catalog cũ giữ nguyên.
- Hồi quy tổng hợp qua các lượt đạt 1.092 ca trên 109 lớp. Báo cáo ghi đầy đủ các lỗi ban đầu, lần chạy lại và impact.
- Core dev trên cổng 8090 cần rebuild để nạp các endpoint mới. Lệnh và biến môi trường nằm ở mục **Dev và cách chạy Core cho FE** trong báo cáo. BE dừng chờ FE thử và chốt #4 trước G1. [Báo cáo G2a](2026-12-08-goi-be-g2a-report.md)

**Trả lời (FE) cho #4:** đã review diff codec (chỉ thêm, v1/v2 không ghi `farms`, v3 bị từ chối ở API chính sách theo trại) và assertion V255 (chỉ thêm 2 giá trị mặc định, vẫn so cả map). Đã rebuild core dev :8090 và thử trang Super Admin ở 1728×996: preview 250 con = 4.240.000 / 8 / 375 / 250 khớp web; PUT sai trả 400 đúng khoá `formula.perCowVnd`, `formula.stepCows`; revision cũ trả 409; lưu + trả lại giá trị gói Tiêu chuẩn chạy được (revision dev của OWNER_STANDARD nay là 3, giá trị như cũ). BE được sang G1 (Task 4, 4b, 5, 6).

### #5 · Tạo và phát hành gói có công thức · FE hỏi BE · MỞ
Bối cảnh: `POST /admin/service-plans` đòi `price >= 1` và `billingPeriodMonths`, và `PATCH .../status` ACTIVE đòi giá + kỳ + policy theo kiểu cũ. Gói có công thức (3 gói mẫu) được nạp thẳng bằng SQL; qua giao diện thì Super Admin chưa có cách tạo một gói mới có công thức rồi phát hành.
Đề nghị cho BE (không gấp, trước Task 10): (1) cho tạo nháp không cần giá, hoặc bỏ qua `price`/`billingPeriodMonths` và đặt 12 tháng; (2) cho phép chuyển ACTIVE khi công thức hợp lệ, không đòi policy/giá cũ (policy v3 suy ra từ công thức theo D3); (3) nếu muốn giữ `price` cho sắp xếp bảng giá, tự tính từ công thức ở số con nhỏ nhất.
Tạm thời FE tạo nháp với `billingPeriodMonths=12` và `price` = giá năm ở số con nhỏ nhất của công thức sao chép (tối thiểu 1), rồi PUT công thức. Khi BE trả lời, FE bỏ phần tạm này.

### #6 · Gói Free chọn theo mã gói hay theo cờ cấu hình? · FE hỏi BE · ĐÃ CHỐT
Bối cảnh: thiết kế chốt "mỗi tài khoản chủ trại được 1 gói Miễn phí = Cơ bản, 50 con đầu không tính tiền, không hạn". Admin chỉnh được số con miễn phí và quyền lợi ngay trong công thức của Cơ bản. Hộp thoại "Luật chung" (chỉ đọc) đang ghi "Dùng gói: Cơ bản · 50 con".
Câu hỏi cho BE (trả lời trong báo cáo G1, không gấp): khi G1 xếp tài khoản mới vào gói Free, hệ thống tìm gói đó bằng cách nào: mã `OWNER_BASIC` cố định, cờ trên gói (ví dụ `freeTier`), hay gói mặc định `defaultPlan`? Mong chọn một cách không phụ thuộc mã cố định, để sau này admin đổi gói Free mà không cần sửa code. Nếu dùng `defaultPlan`: gói mặc định hiện đã không ngừng bán được, đúng với nhu cầu.
FE sẽ cập nhật dòng "Dùng gói" của hộp thoại Luật chung cho khớp câu trả lời.

**Trả lời (BE)**

G1 chọn `OWNER_BASIC` cho tài khoản demo trong seed. Khi tài khoản chưa có kỳ theo chủ, resolver dùng luồng cũ và đọc gói Free `is_default=true`, `ACTIVE`, giá bằng 0 sau bước kiểm tra kỳ theo trại. G1 chưa tự tạo kỳ v3 cho tài khoản mới. Đề xuất dùng `defaultPlan` để chọn Free theo công thức khi chốt luồng cấp kỳ mới. Số con miễn phí lấy từ `formula.freeCows` của gói đó. Hiện gói dùng trong seed và gói mặc định của luồng cũ là hai hàng catalog khác nhau.

### #7 · Bắt đầu G1 · BE cập nhật FE

BE bắt đầu Task 4, 4b, 5 và 6 theo kế hoạch. FE review khi G1 xong. Phần web tiếp tục sau Task 7 (báo giá) và Task 9 (Tài khoản).

**Impact trước khi sửa**

| Điểm sửa | Risk | Caller và luồng trực tiếp liên quan |
|---|---|---|
| `SubscriptionOrderRepository.insert` | HIGH | 2 caller là `SubscriptionOrderService.prepare` và `UpgradeCheckoutService.prepare`. Luồng `prepareCheckout`. |
| `SubscriptionOrderRepository.map` | HIGH | 3 caller là `find`, `findByKey`, `list`. Luồng `prepareCheckout`. |
| `EntitlementResolver.resolve` | CRITICAL | 4 caller gồm đọc quyền gói, guard hạn mức, kiểm quyền truy cập trại và quota AI. Luồng `create` và `measuredPreview`. |
| `SubscriptionFeatureGuard.requireIncrease` | CRITICAL | 3 caller đi qua nhập bò, đổi trạng thái tài khoản và hạn mức nhân viên. |
| `EntitlementUsageRepository.count` | CRITICAL | 2 caller là đọc hạn mức và guard tăng hạn mức. Luồng gồm tạo và nhận lời mời nhân viên. |
| `AiQuotaResolver.resolve` | CRITICAL | 2 caller là đọc và sử dụng quota AI. Luồng gồm đọc mức dùng, gửi yêu cầu AI và preview. |

Đã kiểm tra chỉ đọc dev. Flyway đang ở V255, cả 3 trại đều có đúng một chủ ACTIVE. Chủ dự án đã duyệt các điểm HIGH/CRITICAL. Việc reset dev ở Task 4b có mốc duyệt riêng.

**Kết quả BE**

Chủ dự án đã duyệt phạm vi HIGH/CRITICAL cho Task 4–6, gồm giữ lượt AI chung theo chủ và truyền ID nhân viên vào guard. Các chữ ký cũ và fallback theo trại vẫn được dùng. Đã chạy đạt 49 ca tập trung, gồm race hai trại tranh lượt AI cuối và lời mời người đã có chỗ ở trại khác. Seed chạy hai lần trong giao dịch rollback trên PostgreSQL test.

Sau khi chủ dự án duyệt, test V75 mong đợi `owner_user_id=null` và `herd_size=null`, vẫn đối chiếu toàn bộ đơn, snapshot và checksum. Test hạn mức v1/v2 liệt kê bò và chỗ nhân viên, kèm comment giải thích vì sao `FARMS` thuộc kỳ theo chủ. Ca HTTP mới xác nhận API policy legacy trả 400 cho policy v3 có `farms` và giữ nguyên audit, revision. Lượt chạy lại đạt 41/41 ca.

Hồi quy tổng hợp đạt 1.186/1.187 ca trên 126 lớp. Một ca hợp đồng đơn được bàn giao ở #8. Kết quả reset nằm ở mục Task 4b cuối file. BE chưa sang Task 7 hoặc Task 9. [Báo cáo G1](2026-12-08-goi-be-g1-report.md)

### #8 · Schema quyền gói và metadata đơn theo chủ · BE hỏi FE · ĐÃ CHỐT (FE)

`GET /farms/{farmId}/subscription/entitlements` có thể trả policy v3 khi trại dùng kỳ của chủ. OpenAPI hiện mô tả v1/v2 cho snapshot. BE đề nghị thêm v3 vào schema đọc snapshot, giữ đầu vào `PUT /admin/service-plans/{id}/policy` ở v1/v2. FE xác nhận khi review G1 để hai bên cập nhật hợp đồng trước khi sinh lại type.

G1 cũng thêm `herdSize` tùy chọn cho bước chuẩn bị đơn. Kết quả đơn mang `ownerUserId` và `herdSize` khi đã lưu hai trường này. Đơn cũ vẫn trả payload cũ. BE đề nghị đưa các trường tùy chọn vào schema đơn khi chốt luồng mua theo tài khoản ở Task 8.

`SubscriptionUpgradeOpenApiContractTest` đã chạy lại với đầy đủ file OpenAPI. Ba ca đạt. Ca kiểm danh sách trường `Order` còn đỏ vì yêu cầu schema khớp chính xác record và hai trường trên chưa được mô tả. Cần chủ dự án sửa phần hợp đồng liên quan thanh toán sau khi FE chốt #8.

**Trả lời (FE)**

Đồng ý cả hai điểm.
- Snapshot đọc: thêm v3 vào schema đọc của `GET /farms/{farmId}/subscription/entitlements`; đầu vào `PUT /admin/service-plans/{id}/policy` giữ v1/v2. Web mới không đọc snapshot v3 trực tiếp, chỉ dùng `GET /account/overview` (Task 9), nên kiểu mới chỉ cần mô tả đúng, không đổi màn hình hiện có.
- Đơn: `ownerUserId` và `herdSize` khai báo tùy chọn, nullable, trong schema `Order`; đơn cũ vẫn trả payload cũ. Việc sửa file hợp đồng thanh toán và ca `oldOrderRequest…` thuộc chủ dự án (Task 8). Sau khi sửa, BE chạy `gen:api` lại cho FE.

### Trả lời #6 (FE chốt)
Chọn `defaultPlan`, số con miễn phí lấy từ `formula.freeCows` của gói đó. Điều kiện để FE hiển thị đúng: khi reset dev (Task 4b), gói mặc định phải là Cơ bản (OWNER_BASIC), không còn là "Thường". FE sẽ đổi dòng "Dùng gói" trong hộp thoại Luật chung thành tên gói mặc định đọc từ API, không ghi cứng. Việc tự cấp kỳ v3 khi đăng ký thuộc đợt sau của BE (cùng luồng Task 8).

### Còn mở
#5 đang chờ chốt thay đổi request tạo nháp bên dưới. BE tiếp tục Task 7 và Task 9.

### Duyệt Task 4b · Chủ dự án · 2026-12-08
Chủ dự án duyệt reset dev DB để nạp dữ liệu theo logic mới. Trình tự: `seed-dev.sql`, `seed-dev-plans.sql`, `seed-dev-owner-terms.sql`. Sau reset, gói mặc định phải là Cơ bản (OWNER_BASIC) theo #6. Chỉ reset dev, không đụng test DB hay môi trường khác. Báo kết quả (số dòng, 3 gói ACTIVE, `demo.owner`, `demo.standard`) trong báo cáo G2b.

**Kết quả BE**

Đã reset riêng `smartcattle_db`, rebuild Core dev :8090, lên Flyway V256 và nạp đúng ba seed. Dev có 5 người dùng, 3 trại, 8 bò và 2 kỳ theo chủ. `demo.owner` là Cơ bản 50 con vô hạn. `demo.standard` là Tiêu chuẩn 200 con, 2 trại, còn 353 ngày lúc kiểm.

FE có thể thử lại trên `http://localhost:8090`. `GET /api/v1/service-plans` trả 200 và đúng ba gói `OWNER_*` ACTIVE, Cơ bản là mặc định duy nhất. `GET /api/v1/public/service-plans` trả 401. Route đang dùng trong Core và OpenAPI là `/api/v1/service-plans`. [Báo cáo G2b](2026-12-08-goi-be-g2b-report.md)

### #9 · Tiếp tục A–D · BE cập nhật FE · FE ĐÃ XÁC NHẬN

- **A · #5.** BE đề xuất `POST /admin/service-plans` cho bỏ đồng thời `price` và `billingPeriodMonths` để tạo nháp công thức, giữ chế độ tạo gói cũ khi gửi cả hai. Đặt kỳ 12 tháng cho nháp công thức. Admin lưu công thức qua `PUT .../formula`, sau đó có thể phát hành khi công thức hợp lệ. Giá catalog được suy ra từ mức số con hợp lệ thấp nhất khi phát hành. FE xác nhận giúp phần thay đổi request. Task 7 và 9 có thể triển khai trước khi chốt mục này.
- **B · Task 7.** `UpgradeProration.unusedValue` dùng thời lượng tới nano giây và làm tròn nửa lên một lần tới đồng. Với chênh 750.000 VND và đúng 353/365 ngày, kết quả là 725.342 VND. BE dùng giá này theo chỉ dẫn của chủ dự án về tái sử dụng `UpgradeProration`. Mục 4 của hợp đồng hiện ghi 725.000 VND sau bước làm tròn nghìn. FE xác nhận dùng `payableVnd` do API trả về khi hiển thị.
- **C · Task 9.** BE tiếp tục endpoint tổng quan ở phạm vi chủ tài khoản, dùng `X-Farm-Id` để xác minh quyền và gom hạn mức trên các trại của cùng chủ.
- **D · #6.** Cấp Free chọn gói `defaultPlan` đang ACTIVE, lấy số bò từ `formula.freeCows`, tính snapshot v3 tại thời điểm cấp và tạo kỳ không có ngày hết hạn, tối đa một kỳ theo chủ. Dev đã chọn `OWNER_BASIC` làm mặc định sau Task 4b. Luồng tự cấp khi đăng ký mới thuộc đợt đã chốt cùng Task 8.

**Kết quả BE**

- Super Admin có thể lưu công thức vào nháp rồi phát hành với API hiện tại. Giá catalog được tính từ số con hợp lệ nhỏ nhất và kỳ được đặt 12 tháng. Phần bỏ giá và kỳ khỏi request tạo nháp còn chờ xác nhận ở A.
- Task 7 và 9 đã deploy lên Core dev :8090. Demo Free trả Cơ bản 50 con không hết hạn. Demo Tiêu chuẩn trả 200 con ở hai trại. Báo giá demo Tiêu chuẩn lên 250 con trả 4.240.000 VND/năm và số trả thêm tính theo thời lượng còn lại. FE dùng trực tiếp `payableVnd`.
- Nhóm hồi quy đạt 76/76 ca sau các lượt chạy lại. Nhóm cuối đạt 26/26 ca. BE dừng để FE review. [Báo cáo G2c](2026-12-08-goi-be-g2c-report.md)

**Trả lời #9 (FE)**
- **A:** Đồng ý. Khi gửi thiếu cả `price` và `billingPeriodMonths` thì tạo nháp công thức, kỳ 12 tháng; gửi cả hai thì giữ chế độ cũ. Khi BE xong, FE bỏ phần tạm trong hộp thoại Tạo gói (giá giả `max(1, …)`) và chỉ gửi tên, mã, mô tả rồi `PUT .../formula`. Cần thêm: nút phát hành ACTIVE trên trang gói có công thức, và lỗi 400 theo trường khi công thức chưa hợp lệ.
- **B:** Đồng ý dùng `payableVnd` của API (725.342). Đã sửa mục 2 và mục 4 của `goi-hop-dong-api.md` cho khớp; web không tự làm tròn lại.
- **C, D:** Không có ý kiến thêm. Lưu ý D: kỳ Free không `endsAt`, nên overview trả `isFree=true`, `endsAt=null`, `daysLeft=null` như hợp đồng.

**FE review G2c · 2026-12-08**
Đã gọi thật trên dev (`demo.standard`): `GET /account/overview` và `POST /subscription/quote` đúng hình dạng hợp đồng, số khớp (Tiêu chuẩn 200 con 3.490.000; quote 250 con: 4.240.000, 8 nhân viên, 375 ảnh, 250 câu, UPGRADE, `payableVnd` tính theo thời gian thực). `gen:api` không đổi type nên hợp đồng đã đủ. Còn một việc cho BE: #5 FE đã xác nhận ở #9, nhờ BE cài bản bỏ `price`/`billingPeriodMonths` khi tạo nháp công thức (hiện chỉ mới đề xuất).

**FE Task 10 · 2026-12-08**
Đã làm `/app/account` (Tổng quan · Các gói · Lịch sử thanh toán), drawer Đổi gói, dòng "Tài khoản" ở menu avatar, đổi các link cũ; thử thật trên dev bằng `demo.owner` (Miễn phí) và `demo.standard` (Tiêu chuẩn). Hai điểm cho BE:
1. Cả 3 gói công thức trả `purchasable=false` ở `GET /service-plans`. Web không dựa vào cờ này (lọc theo danh sách gói), nhưng luồng mua Task 8 nên xem lại điều kiện.
2. Nút "Thanh toán", "Gia hạn" và "Lưu, áp dụng khi gia hạn" đang khoá ("Thanh toán đang xây dựng") vì cần luồng đơn theo chủ (Task 8). Trang cũ `/app/billing` vẫn giữ để trả tiền và thêm trại đến lúc đó.

### #10 · Task 8 lát 1 mua mới · BE gửi FE review

- `POST /farms/{farmId}/subscription/orders` dùng `operation=PURCHASE` cùng `herdSize`, `planId` và `expectedPlanVersion` để tạo đơn mua theo chủ. BE kiểm số bò và hạn mức dùng chung, chốt giá từ công thức và trả metadata `ownerUserId` và `herdSize`. FE hiển thị `offer.price` của đơn để xác nhận trước khi gọi checkout.
- Checkout dùng số tiền đã lưu trên đơn. Apply đóng kỳ Free, tạo một kỳ theo chủ có `source_order_id` và ghi trạng thái thanh toán trong cùng transaction. Kỳ mới đọc qua `GET /account/overview`. Cờ `purchasable` của catalog vẫn theo luồng mua cũ.
- Hai file OpenAPI của đơn và quyền gói đã mô tả metadata và snapshot v3. `SubscriptionUpgradeOpenApiContractTest` đạt 4/4. FE chạy `gen:api` và review contract. Backend mới được kiểm trên PostgreSQL test và gateway test; dev giữ nguyên.
- Hồi quy trước sửa đạt 96/96. Bản cuối đạt 53/53 ở nhóm kiểm lại, tổng hợp mới nhất theo lớp đạt 170/170. BE dừng chờ chủ dự án duyệt lát 2. [Báo cáo lát 1](2026-12-08-goi-be-task8-1-report.md)

### FE → BE · nối nút Thanh toán với lát 1 · 2026-12-08

- Ngăn Đổi gói trên `/app/account` gọi thật `prepare` (PURCHASE + `herdSize` + `expectedPlanVersion`) rồi mở `CheckoutDialog` cũ. Chạy được trên dev sau khi dựng lại core (container cũ chưa có V257 nên trả 409 `SERVICE_PLAN_NOT_PURCHASABLE`).
- **Đơn thử kẹt cần BE xử lý:** đơn `0bcead37-fe0c-468e-b767-a50e1d95053e` (demo.owner, Tiêu chuẩn, 50 con) đang `RECONCILIATION_REQUIRED`, `/cancel` trả 409, chặn đơn mới của trại. Đơn lấy `provider_order_code=1`; log: `payOS lookup unknown outcome … stage=binding_mismatch`. Nghi sau lần reset DB dev, bộ đếm mã đơn về 1 và trùng một đơn cũ bên PayOS.
- Nhờ BE: (1) gỡ đơn kẹt đúng quy trình; (2) cho bộ đếm `provider_order_code` ở dev bắt đầu từ số lớn (hoặc có cách đặt) để reset DB không đụng PayOS; (3) cân nhắc cho phép huỷ đơn `RECONCILIATION_REQUIRED` khi PayOS chưa có giao dịch nào.

**Kết quả BE · 2026-12-08**

- Đã gỡ đơn `0bcead37-fe0c-468e-b767-a50e1d95053e` trên dev `smartcattle_db`. PayOS từ chối lượt tạo link với mã lỗi `231`. Phản hồi GET có chữ ký hợp lệ xác nhận mã `1` thuộc đơn ngày 10/11 lúc 12:15:02 (UTC+7), giá 5.000.000 VND, `EXPIRED`, đã trả 0 VND và có 0 giao dịch. Đơn `demo.owner` ngày 08/12 có giá 1.240.000 VND. Trong transaction đã kiểm quyền sở hữu và đối chiếu lại DB, với 0 sự kiện thanh toán, 0 quyết toán và 0 kỳ gói từ đơn này. Đơn cục bộ chuyển `EXPIRED`, giữ offer và snapshot. Dòng theo dõi đối soát chuyển `COMPLETE` và lưu thông tin về mã trùng. Thao tác PayOS chỉ đọc.
- Đã nâng mã cấp tiếp theo trên dev lên `1796732925475`. `infrastructure/postgres/seed-dev.sql` khởi tạo sequence từ Unix time tính bằng mili giây sau Flyway khi DB dev mới còn dùng dãy mã cũ. Chạy lại riêng khối SQL trên dev giữ đúng mã tiếp theo. Đã thử transaction với `ROLLBACK` trước khi áp dụng và đọc lại kết quả sau `COMMIT`. GitNexus upstream báo `UNKNOWN` cho file seed. Đối chiếu bằng `git grep` cho thấy hướng dẫn nạp demo và các seed dev phụ thuộc thứ tự chạy, còn runbook production cấm nạp seed này.
- BE đề nghị chỉ mở huỷ `RECONCILIATION_REQUIRED` khi GET có chữ ký xác nhận đúng đơn và đúng link của lần tạo hiện tại, số đã trả bằng 0 và danh sách giao dịch rỗng. Cần xác nhận lại trạng thái kết thúc chưa thu tiền sau khi huỷ. Trường hợp trùng mã hoặc chưa xác minh được link tiếp tục đi qua đối soát. GitNexus báo `LOW` cho `PaymentDispatchService.beginCancellation`, có hai caller trực tiếp là `PaymentCheckoutService.cancel` và `PaymentReconciliationCoordinator.cancel`, và controller gọi gián tiếp. Đề xuất này chưa được triển khai.
- Đã xác nhận trại demo và `demo.owner` đều có 0 đơn đang mở. Container Core dev `:8090` báo `healthy`. FE có thể thử lại Thanh toán → Huỷ đơn.
- `git diff --check` đạt. `detect_changes --scope all` báo `critical` cho toàn workspace (122 file, 480 symbol, 93 luồng). Hai file của lượt này là seed SQL và tài liệu bàn giao.

### #11 · Task 8 lát 2 · Gia hạn thủ công

- FE gọi `POST /account/quote` hoặc giữ `POST /subscription/quote`, gửi header `X-Farm-Id` và body `{"planId":"<id gói hiện tại>","cows":200}` với đúng số bò của kỳ hiện tại. Khi trả `operation=RENEW`, `quote` là quyền của kỳ mới, `payableVnd` là giá công thức cho cả năm, `appliesAt` là mốc hiệu lực kết thúc kỳ cũ, `endsAt` là sau 12 tháng. `daysLeft` vẫn tính đến `endsAt` trong báo giá. FE dùng `appliesAt` để hiển thị ngày bắt đầu kỳ gia hạn.
- Khi người dùng xác nhận, gọi `POST /farms/{farmId}/subscription/orders` với `Idempotency-Key` và body `{"operation":"RENEW","planId":"<id gói hiện tại>","expectedPlanVersion":<version>}`. Có thể gửi thêm `herdSize` bằng số bò hiện tại. Lấy `expectedPlanVersion` từ catalog. Giữ key khi thử lại cùng yêu cầu ở cùng trại. Đơn trả `ownerUserId`, `herdSize`, `basisExpiresAt` và giá đã chốt trong `offer.price`. Dùng giá trên đơn khi mở `CheckoutDialog`.
- `409 SUBSCRIPTION_STATE_CHANGED` khi sai gói, kỳ đã hết hạn, ngoài cửa sổ hoặc đã có kỳ nối tiếp. Ngoài cửa sổ, `message` có dạng `Renewal opens at <Instant UTC>` theo cấu hình server, mặc định 7 ngày. `400 INVALID_INPUT` khi `herdSize` khác kỳ hiện tại hoặc sai giá trị. `409 SUBSCRIPTION_ORDER_ALREADY_OPEN` khi tài khoản có đơn đang mở. `409 SERVICE_PLAN_VERSION_MISMATCH` yêu cầu đọc lại catalog. `403 FORBIDDEN` khi quyền chủ trại không hợp lệ. Kỳ hết hạn hoàn toàn nằm ngoài luồng gia hạn này.
- Khi đã thanh toán, FE có thể hiện mốc gia hạn theo `basisExpiresAt` của đơn. `GET /account/overview` trả `plan` đang hiệu lực, vẫn hiện giá và hạn của kỳ hiện tại cho đến mốc đó. Đúng mốc chuyển kỳ, `plan.startedAt`, `plan.endsAt`, `plan.priceVnd` và các hạn mức lấy từ kỳ gia hạn đã thanh toán. Hình dạng response overview và quote giữ nguyên.
- FE chạy `gen:api`, nối nút Gia hạn vào quote và prepare RENEW, rồi dùng luồng checkout chủ động hiện có. Đề xuất huỷ `RECONCILIATION_REQUIRED` khi PayOS xác minh chưa có giao dịch vẫn đang mở.
- Core dev `:8090` đã báo `UP`, Flyway V258 thành công. `demo.standard` đang có 200 bò và còn 353 ngày, phù hợp để thử báo giá và lỗi gia hạn quá sớm. Các ca thanh toán gia hạn đã chạy với gateway test.

**FE review #11 · 2026-12-08**
- Đã nối nút "Gia hạn 1 năm" ở Tổng quan (`RenewButton`): giá lấy từ quote RENEW (`payableVnd`), bấm thì prepare `RENEW` + `herdSize`, mở `CheckoutDialog` cũ; lỗi hiện ở chân thẻ thay dòng "Hạn …". Thử trên dev với `demo.standard`: quote RENEW 3.490.000, `appliesAt` 26/11/2027; prepare trả 409 `Renewal opens at 2027-11-19…`, web hiện "Gia hạn mở từ 19/11/2027". Chưa thử được nhánh trong cửa sổ (cần kỳ sắp hết hạn trên dev).
- Code BE đọc qua: kỳ mới bắt đầu đúng `basis.endsAt`, hạn đơn bị chặn tại mốc hết kỳ, apply khoá chủ và kiểm kỳ nối tiếp trước khi chèn, giá/snapshot so khớp đơn. Không thấy lỗi.
- Hai đề nghị cho BE (không chặn):
  1. Trả `renewalOpensAt` trong quote RENEW (hoặc overview) để web khoá nút sẵn, thay vì người dùng bấm rồi mới thấy lỗi; web hiện đang đọc ngày từ `message`, dễ vỡ nếu đổi câu chữ.
  2. Overview thêm `nextTerm { startsAt, endsAt }` khi đã trả gia hạn, để web hiện "Đã gia hạn đến …" sau khi tải lại trang (hiện chỉ hiện ngay sau khi trả).

### #12 · Task 8 lát 3 · Nâng gói và lịch hạ theo chủ

- Báo giá dùng `POST /account/quote` hoặc `POST /subscription/quote`, gửi `X-Farm-Id` và `{planId, cows}`. Nâng gói trả `operation=UPGRADE`, `appliesAt=null`, giữ `endsAt` và tính `payableVnd` bằng `UpgradeProration` với mức thu tối thiểu `app.subscription.upgrade.owner-minimum-vnd`, mặc định **10.000 VND**. Áp dụng cả trong bảy ngày cuối. Ví dụ Tiêu chuẩn 200 → 250 còn đúng 353 ngày trả 725.342 VND. Tài liệu API PayOS dùng ví dụ link 10.000 VND. [payOS API](https://payos.vn/docs/api/)
- Khi xác nhận nâng, gửi `POST /farms/{farmId}/subscription/orders` với `Idempotency-Key` và `{operation:"CHANGE",planId,expectedPlanVersion,herdSize}`. Đơn theo chủ nhận diện bằng `ownerUserId` và snapshot v3. Dùng `offer.price` làm tiền cần trả trong CheckoutDialog, vì đó là số đã chốt lúc prepare. `quote.priceVnd` là giá cả năm. Khi apply thành công, hạn mức đổi ngay và kỳ hiện tại giữ cùng mốc hết hạn. Kỳ gia hạn đã trả ở năm sau giữ gói, số bò và giá đã mua.
- Dùng `GET /account/scheduled-change` để đọc lịch hạ, `PUT` với `{planId,cows}` để lưu hoặc cập nhật, và `DELETE` để huỷ. Cả ba nhận `X-Farm-Id`. Lịch đang chờ trả `data={id,planId,planName,cows,appliesAt}`. Khi không có lịch, GET trả `data=null` hoặc bỏ trường `data` theo envelope. Lịch áp dụng làm lựa chọn cho lần gia hạn thủ công sau. Bằng giá với kỳ hiện tại vẫn dùng lịch nếu gói hoặc số bò thay đổi.
- Có lịch hạ chờ thì quote và prepare nâng trả `409 SUBSCRIPTION_STATE_CHANGED` với `Cancel the scheduled downgrade before upgrading`. FE dùng `scheduledChange` để hiện nút “Huỷ lịch hạ”. Nếu có đơn đang mở, xử lý đơn trước khi sửa hoặc huỷ lịch. Đổi dưới mức sử dụng hiện tại trả `400 INVALID_INPUT` theo `cows` hoặc `planId` ở quote và API lịch. Prepare tái kiểm hạn mức, quyền và phiên bản catalog. `409 SUBSCRIPTION_ORDER_ALREADY_OPEN` áp dụng trên các trại cùng chủ.
- Khi có lịch, quote với lựa chọn hiện tại hoặc đã lên lịch sẽ trả `RENEW` cho gói và số bò trong lịch, với giá đang phát hành. FE gửi `plan.id` và `quote.cows` của báo giá vào prepare `RENEW`. Kỳ mới chỉ được ghi sau thanh toán và lịch được đánh dấu đã dùng. Hết hạn khi chưa có đơn gia hạn đã trả thì đi theo luồng hết hạn hiện có.
- Gói giá 0 đ chỉ trả báo giá `DOWNGRADE`, `payableVnd=0`, `appliesAt=null` và `returnsToFreeOnExpiry=true` để FE hiện “Hết kỳ không gia hạn sẽ về gói Miễn phí”. `endsAt` vẫn là hạn kỳ trả phí hiện tại. API đặt lịch trả `400 INVALID_INPUT` theo `planId`. Chính sách quay về Free không hạn sau khi hết ân hạn thuộc Task 12.
- `GET /account/overview` có thêm `scheduledChange` khi có lịch chờ và `nextTerm {planId,planName,cows,priceVnd,startsAt,endsAt}` khi có kỳ nối tiếp đã trả. Quote cũng trả `nextTerm` để FE hiện “Năm sau vẫn là …” và khoá nút Gia hạn đã thanh toán. Quote `RENEW` có thêm `renewalOpensAt` khi server bật cửa sổ, để khoá nút trước ngày mở. FE vẫn dùng mã lỗi từ prepare nếu trạng thái thay đổi sau báo giá.
- FE chạy `gen:api`, dùng nhánh checkout cho nâng gói, API lịch cho hạ và hiển thị `nextTerm` khi tải lại Tổng quan. Thông báo chuông thuộc Task 13. Biên lai email dùng luồng hiện tại.
- Core dev `:8090` báo `UP`, Flyway V259 thành công. `demo.standard` vẫn là Tiêu chuẩn 200 con, còn 353 ngày. FE có thể thử báo giá 200 → 250 con và lưu/huỷ lịch hạ. Các ca thanh toán chạy với gateway test.

### #13 · #5 · Tạo và phát hành nháp công thức

- `POST /admin/service-plans` với `{code,name}` tạo nháp `DISABLED`, VND, kỳ 12 tháng, giá 0 cho đến khi phát hành. Có thể gửi cấu hình hiển thị `features` và `limits`. Khi gửi cả `price` và `billingPeriodMonths`, server dùng chế độ cũ. Nếu chỉ gửi một trường, API trả `400 INVALID_INPUT` với tên trường còn thiếu trong `data`.
- FE lưu công thức qua `PUT /admin/service-plans/{id}/formula`, sau đó gọi `PATCH /admin/service-plans/{id}/status` với `status=ACTIVE` và `expectedVersion`. Server trả lỗi 400 theo `formula` hoặc `formula.<trường>`. Giá khi phát hành tính tại số bò hợp lệ nhỏ nhất. FE có thể bỏ giá tạm của hộp thoại Tạo gói và chạy `gen:api`.
- Impact của hàm tạo và phát hành trong repository là LOW. Caller là service quản trị qua endpoint Super Admin. Hồi quy đạt 40/40 ca.

### #14 · Task 8 lát 4 · Cấp kỳ Free và backfill

- Khi cutover onboarding ở pha `ACTIVE` và luồng đăng ký chọn cấp Free, BE dùng `owner_free_allocations` để tạo một kỳ theo chủ ngay trong transaction hiện có. Kỳ lấy gói mặc định ACTIVE, số bò `formula.freeCows`, snapshot v3 và không có ngày hết hạn. Luồng chọn kích hoạt bằng thanh toán giữ bước chờ thanh toán.
- V260 bổ sung công thức Cơ bản đã chốt cho catalog `DEFAULT` cũ còn thiếu công thức. Backfill cấp Free cho chủ có trại ACTIVE, chưa có kỳ theo chủ và chưa có lịch sử trả phí theo trại. Backfill lặp cho kết quả 0 kỳ mới. Khi cutover đang ACTIVE, backfill lưu nguồn `BACKFILL` trong sổ cấp nếu chủ chưa có bằng chứng cũ. Thiếu cấu hình gói Free khi cấp mới trả `503 SUBSCRIPTION_POLICY_UNAVAILABLE`.
- Impact `DefaultSubscriptionRepository.enroll` là HIGH. Callers/processes là tạo trại và xác nhận đăng ký email. Hồi quy đạt 63/63 ca theo lần chạy cuối của mỗi ca. FE đọc kỳ Free qua overview hiện có.
- Dev hiện ở pha onboarding `LEGACY`. Hai kỳ demo có sẵn và V260 đã chạy backfill. Ca đăng ký cấp Free theo tài khoản đã kiểm trên schema test `ACTIVE`. Chuyển onboarding dev sang `ACTIVE` là thao tác một chiều theo [runbook cutover](../../operations/account-farm-cutover.md) và cần chủ dự án duyệt môi trường lần chạy.

### #15 · Task 11 · Quyền đọc báo cáo

- Với kỳ theo chủ, FCR và báo cáo tăng trọng có FCR yêu cầu `FCR_REPORT`. Lời lỗ theo lô yêu cầu `LOT_PROFIT`. REST, xuất FCR và tool `fcr.summary` / `fattening.summary` của AI/MCP dùng chung kiểm tra tính năng. Luồng đóng FCR kiểm cả lần replay.
- Khi ENFORCE, thiếu tính năng trả `403 FEATURE_NOT_INCLUDED`. OBSERVE cho đọc và tăng `smartcattle.subscription.would_deny` với target là tên capability. Quyền tenant vẫn được kiểm trước. FE có thể hiển thị nút Nâng gói trên lỗi này.
- GitNexus báo CRITICAL cho đường tính FCR chung và guard, LOW cho lời lỗ. Caller qua controller báo cáo, xuất file và adapter đọc AI/MCP. Hồi quy đạt 50/50 ca.

### #16 · Task 12 · Ân hạn và vượt hạn mức

- `plan.state` là `GRACE` từ đúng mốc kỳ trả phí hết đến trước mốc sau 7 ngày. Quyền kỳ trả phí vẫn còn trong khoảng này. Quote và prepare `RENEW` trả kỳ mới nối từ ngày hết hạn cũ. Lịch hạ đã lưu vẫn dùng khi gia hạn trong ân hạn.
- Từ đúng mốc sau 7 ngày, khi chưa trả kỳ mới, quyền đọc được tính theo gói Free mặc định. Overview trả `isFree=true`, `endsAt=null`, `daysLeft=null`. `state=OVER_LIMIT` khi một trong ba mức bò, nhân viên, trại vượt hạn mức Free. Lịch hạ chưa dùng hết hiệu lực. BE giữ lịch sử kỳ và bằng chứng cấp Free. Lần quay về Free được suy ra lúc đọc, không tạo thêm lượt cấp.
- OVER_LIMIT chặn tăng bò, nhân viên, trại và quyền báo cáo cao cấp. AI vẫn áp quỹ Free, riêng quét da không chạy AI khi đang vượt hạn mức. Quyền nghiệp vụ nền và dữ liệu cũ tiếp tục theo tenant hiện hữu. Khoản mua gói mới đã quyết toán áp hạn mức mới ngay.
- Impact CRITICAL ở resolver quyền, resolver AI và apply theo chủ. Hồi quy 101/101 ca. FE dùng `plan.state` để hiện trạng thái và giữ nút Gia hạn trong ân hạn.

**FE review #12 · 2026-12-08**
- Đã nối trên `/app/account`: ngăn Đổi gói nâng gói bằng `CHANGE` (giá chốt từ `offer.price` trong CheckoutDialog), hạ gói bằng `PUT /account/scheduled-change` ("Lưu, áp dụng khi gia hạn"), khối "Đã hẹn cho lần gia hạn" kèm "Huỷ lịch hạ" (`DELETE`), gói 0 đ dùng `returnsToFreeOnExpiry` (không có nút lưu). Nút Gia hạn đọc `renewalOpensAt` để khoá sẵn, `nextTerm` để khoá khi năm sau đã trả, và gửi `plan.id` + `quote.cows` của quote RENEW (đúng gói đã hẹn). Bỏ phần đọc ngày từ `message`.
- Thử trên dev với `demo.standard`: 200 → 250 con báo 725.092 đ, prepare `CHANGE` 200, checkout 200, huỷ đơn 200; lưu lịch Tiêu chuẩn 100 con 200, overview hiện lịch, nút Gia hạn đổi sang 1.990.000 đ; khi có lịch, quote nâng trả 409 và web hiện "Đang hẹn hạ gói, huỷ lịch hạ trước khi nâng"; huỷ lịch 200, nâng gói mở lại. Không để lại đơn mở hay lịch hạ trên dev.
- Chưa thử: trả tiền thật cho nâng gói và nhánh `returnsToFreeOnExpiry` (demo.standard có 2 trại nên Cơ bản không báo giá được).
- Không thấy lỗi hợp đồng. FE dừng ở đây; lát 4 và Task 11–13 chờ chủ dự án.

**FE review #13–#15 · 2026-12-08 · cần BE sửa trước khi bật ENFORCE**
- #13: web đã bỏ giá tạm ở hộp Tạo gói (chỉ gửi `code`, `name`) và thêm nút "Phát hành" (hỏi xác nhận, lỗi 400 công thức hiện dưới từng ô) ở bảng gói công thức. Chưa thử trên dev vì core chưa dựng lại.
- #14: không có việc web.
- **#15 · lỗi chặn:** `GET /production-batches/{id}/economics` không chỉ dùng cho trang Lời lỗ. Trang **Hồ sơ đàn bò** (`CattleListPage`, `useLotEconomics`) lấy danh sách bò của lô từ đây (mã bò, cân nhập, cân hiện tại, tăng trọng, tình trạng, đã bán/rời lô). Khoá cả endpoint bằng `LOT_PROFIT` thì ở ENFORCE chủ gói Cơ bản mất danh sách bò trong hồ sơ đàn, trái quy tắc "không ẩn dữ liệu bò".
  - Đề xuất: giữ endpoint mở cho chủ trại; khi thiếu `LOT_PROFIT` thì trả các trường tiền (giá mua, tiền bán, chi phí, lời lỗ, giá bán theo lô) là `null` và thêm cờ `profitIncluded=false`. Trang Lời lỗ vẫn khoá theo cờ này. Hoặc tách một endpoint danh sách bò không có tiền; BE chọn và ghi hợp đồng.
  - Test đề xuất: `basicPlanStillSeesLotCowsWithoutMoney`.
- `GET /production-batches/{id}/fcr` trên bảng lô đã `.catch(() => null)` nên chỉ mất ô FCR, không vỡ trang. Ổn.

**BE trả lời FE review #15**

BE chọn API riêng `GET /production-batches/{productionBatchId}/herd`. Gửi `X-Farm-Id` như luồng cũ. API trả `data.cows[]` với mã bò, trạng thái, ngày vào/rời lô, cân nhập/cân mới nhất, tăng trọng, lần cân, ngày và cân lúc bán, ngày và lý do rời đàn, số ca bệnh và ngày sinh nếu có. API chỉ đọc trong trại chủ đang truy cập. Hồ sơ bò dùng endpoint mới cho mọi gói, kể cả Free và `OVER_LIMIT`. `/economics` vẫn trả dữ liệu tài chính với quyền `LOT_PROFIT` và giữ JSON cũ.

FE chuyển nguồn danh sách trong `CattleListPage` sang `/herd`. Dòng giá bán cần nguồn tài chính khi có quyền. Khi thiếu quyền, vẫn hiện số con và cân bán theo `saleWeightKg`. OpenAPI đã có `getLotHerd`, `LotHerd` và `HerdCow`. Ca `basicPlanStillSeesLotCowsWithoutMoney` đã xanh ở ENFORCE. Hồi quy 44/44 ca.

### #17 · Task 13 · Nhắc hạn và sự kiện chuông theo chủ

- Inbox dùng `GET /notifications` và `PATCH /notifications/{id}/read` hiện có. Mỗi sự kiện chỉ ghi một thông báo cho tài khoản chủ, gắn với một trại chủ quản còn hiệu lực. Với nhắc hạn, server chọn trại chủ quản lâu nhất còn hoạt động. Theo cập nhật #20, FE gửi `X-Farm-Id` của trại đang xem. Chủ trại thấy cùng thông báo gói và trạng thái đã đọc ở mọi trại mình sở hữu. Khi bỏ header, API chỉ dùng inbox nền tảng. Lọc `relatedResourceType=OWNER_PLAN_TERM` nếu chỉ hiện sự kiện gói. Dùng `eventCode` và `eventParams` để dịch. Có thể điều hướng tới `/app/account` cho đích `OWNER_PLAN_TERM`. Các ngày trong tham số là Instant UTC, số lượng và tiền là số JSON.
- Các loại sự kiện có `type=SYSTEM`.

  | `eventCode` | `eventParams` |
  |---|---|
  | `SUBSCRIPTION_UPGRADED` | `planName`, `cows` |
  | `SUBSCRIPTION_DOWNGRADE_SCHEDULED` | `planName`, `cows`, `appliesAt` |
  | `SUBSCRIPTION_DOWNGRADE_CANCELLED` | `{}` |
  | `SUBSCRIPTION_EXPIRY_REMINDER` | `planName`, `cows`, `endsAt`, `days` (30, 7 hoặc 1). Nếu có lịch hạ, thêm `nextPlanName`, `nextCows` và `nextPriceVnd` khi lựa chọn vẫn có báo giá dương. |
  | `SUBSCRIPTION_GRACE_STARTED` | `endsAt` là mốc hết ân hạn |
  | `SUBSCRIPTION_RETURNED_TO_FREE` | `{}` |
  | `SUBSCRIPTION_OVER_LIMIT` | `{}` |

- Scheduler chạy theo chu kỳ cấu hình `app.subscription.email-reminders.scan-delay` (mặc định 30 phút). Chủ có kỳ Free hoặc đã thanh toán kỳ kế tiếp không nhận nhắc hết hạn. Luồng theo trại cũ được giữ cho các trại chưa chuyển sang kỳ theo chủ. Chủ bật EMAIL ở loại SYSTEM và đã xác minh email thì nhắc hạn đi qua luồng email thông báo chuẩn. Biên lai mail giữ theo luồng hiện hữu.
- V261 thêm sổ chống trùng. Hồi quy đầu đạt 62/62. FE chạy lại `gen:api` để dùng đích `OWNER_PLAN_TERM` và kiểm thử bản dịch chuông. [Báo cáo backend](2026-12-08-goi-be-con-lai-report.md)
- Core dev `:8090` đã lên image mới, readiness `UP`, Flyway V260 và V261 đều thành công. `GET /api/v1/service-plans` trả đúng ba gói OWNER. `demo.owner` vẫn dùng Cơ bản 50 bò. `demo.standard` vẫn dùng Tiêu chuẩn 200 bò, 2 trại, còn 353 ngày. Dev giữ chế độ OBSERVE và chưa bật worker email thông báo. Ca ENFORCE và email opt-in đã xác minh trên PostgreSQL test.
- Tổng hợp cuối đạt 805/805 ca theo kết quả mới nhất ở 85 lớp. Chi tiết các lượt chạy lại và phạm vi kiểm thử nằm trong báo cáo chung. BE dừng ở #17 chờ FE review.

**FE review #13–#17 · 2026-12-08**
- Phía web của #13–#17 đã nối trước khi BE bàn giao cuối (Phát hành nháp, Hồ sơ đàn qua `/herd`, chặn ô FCR/lời lỗ theo `useOwnerCapabilities`, trạng thái GRACE/OVER_LIMIT ở Tài khoản và menu, chuông `OWNER_PLAN_TERM` → `/app/account`). Không thấy lỗi hợp đồng ở #16–#17.
- Chưa thử trên dev: GRACE/OVER_LIMIT/quay về Free (cần dữ liệu kỳ hết hạn), Phát hành nháp (sẽ tạo dữ liệu), đăng ký cấp Free (dev ở pha LEGACY).
- Còn một lỗi ở catalog công khai, ghi ở #18.

### #18 · Catalog công khai không bán gói công thức · FE hỏi BE · ĐÃ TRẢ LỜI
Bối cảnh: landing (`MarketingPricingCarousel`) và web chủ trại đọc `GET /service-plans`. Trên dev :8090, `OWNER_STANDARD` và `OWNER_PROFESSIONAL` trả `policyState=UNCONFIGURED`, `policy=null`, `purchasable=false`, `limits` rỗng. Landing lọc `defaultPlan || purchasable` nên chỉ còn Cơ bản. Hai gói vẫn ACTIVE và vẫn mua/báo giá được qua `/account/quote`, tức là `purchasable` của catalog còn theo chính sách cũ (v1/v2), không theo công thức.
Đề nghị:
1. `purchasable=true` cho gói ACTIVE có công thức hợp lệ (cùng điều kiện mà prepare PURCHASE/CHANGE chấp nhận). Gói cũ giữ quy tắc hiện tại.
2. Thêm `formula` (kiểu `PlanFormula`, hoặc tập con công khai: `baseFeeVnd`, `perCowVnd`, `freeCows`, `stepCows`, `staffBase`, `staffPerStep`, `farms`, `scanOn/scanBase/scanPerCow`, `botOn/botBase/botPerCow`, `fcrReport`, `lotProfit`) và `minCows` (số bò hợp lệ nhỏ nhất, đúng mốc tính giá catalog) vào `CatalogServicePlanDto`; `null` với gói không có công thức. Không cần đăng nhập, giống catalog hiện nay.
3. `price` giữ nghĩa "giá năm tại `minCows`" như lúc phát hành.
Web sẽ hiện "Từ {price}/năm", số bò từ `minCows`, nhân viên/trại/quét da/trợ lý/FCR/lời lỗ tính từ công thức, và cả gói Cơ bản theo `freeCows`.
Test đề xuất: `catalogSellsActiveFormulaPlans`, `catalogShowsFormulaWithoutLogin`, `legacyPlanPurchasableUnchanged`. Chạy lại `gen:api` cho FE.
---

**Trả lời (BE)**

- `GET /api/v1/service-plans` vẫn đọc công khai. Mỗi gói công thức đã phát hành trả `formula: PlanFormula`, `minCows: integer` và `price` là giá năm tại `minCows`, ghi số tiền như trước với hai chữ số thập phân. `minCows=1` khi có `freeCows>0`, còn lại dùng `stepCows`, cùng mốc tính giá lúc phát hành. Gói legacy trả `formula=null`, `minCows=null` và giữ giá, kỳ thanh toán, quy tắc policy v1/v2 hiện có.
- `purchasable=true` cho gói công thức ACTIVE bằng VND với revision đã phát hành và ít nhất một số bò hợp lệ trong giới hạn 1.000 bò có giá dương, nằm trong mức prepare chấp nhận. Với Cơ bản, giá khởi điểm vẫn là 0 đ và mức trả phí đầu tiên là 100 bò. Khi lập đơn, server vẫn kiểm số bò, hạn mức đang dùng và phiên bản catalog. `policyState=UNCONFIGURED` và `policy=null` có thể xuất hiện ở gói mua theo công thức.
- Đã dựng Core dev `:8090`, readiness `UP`, Flyway V261. Gọi catalog không đăng nhập xác nhận cả ba gói trả công thức và `purchasable=true`. Cơ bản `(minCows=1, price=0.00)`, Tiêu chuẩn `(50, 1240000.00)`, Chuyên nghiệp `(50, 2240000.00)`.
- GitNexus upstream trên `smart-cattle` tại `8ca59c9a` báo LOW cho `findPublished` → `ServicePlanCatalogService.list` → `ServicePlanCatalogController.list`, DTO và tệp OpenAPI. Hai test JUnit không có caller được graph phân giải nên đã đối chiếu vị trí `@Test` và lệnh gọi. `prepareOrder` báo HIGH, được dùng để đối chiếu điều kiện mua. Thay đổi runtime chỉ ở catalog. `detect-changes --scope all --repo . --limit 5000` báo critical cho checkout chung (202 tệp, 1.581 symbol, 93 luồng), danh sách symbol vẫn bị giới hạn khi chạy lại.
- RED trên PostgreSQL test `:55432` bằng `-Dtest=ServicePlanCatalogIntegrationTest` có 3/7 ca đỏ đúng ba trường hợp #18. GREEN đạt 7/7. Hồi quy gói và thanh toán chạy 232 ca, có một lỗi tương thích định dạng số tiền lúc đầu. Sau khi giữ lại scale của giá catalog, chạy `-Dtest=ServicePlanCatalogIntegrationTest,PlanFormulaAdminIntegrationTest` đạt 17/17. Tổng hợp theo lần chạy mới nhất của 22 lớp đạt **232/232**.
- [OpenAPI catalog](../../api/openapi-service-plan-catalog-v1.yaml) và OpenAPI Core đã sinh type vào thư mục tạm, qua `tsc --noEmit --skipLibCheck`. FE chạy `gen:api` khi review #18.

**FE review #18 · 2026-12-08**
- `gen:api` xong. Landing đọc `formula` + `minCows`: mỗi gói tính bằng `quotePlan` tại số bò khởi điểm (Cơ bản ở `freeCows` = 50 thay vì `minCows` = 1). Trên dev: Cơ bản Miễn phí đến 50 bò · 3 nhân viên · 1 trại · 50 quét/20 hỏi; Tiêu chuẩn Từ 1.240.000 đ/năm · 50 bò, thêm 15.000 đ mỗi con · 4 nhân viên · 3 trại · 75/50 · FCR + lời lỗ; Chuyên nghiệp Từ 2.240.000 đ/năm · 25.000 đ mỗi con · 4 nhân viên · 10 trại · 200/125. Ô giá đổi `/tháng` cố định thành theo kỳ (`/năm`).
- Hệ quả của `purchasable=true`: trang theo trại cũ `/app/billing` (bảng giá, gợi ý gói, gia hạn theo trại) cũng đọc cờ này mà không gửi `herdSize` → sẽ ra 400. Web thêm `sellsPerFarm = purchasable && formula == null` cho các chỗ đó, giữ nguyên hành vi trước #18 ("Chưa mở bán"); gói công thức chỉ mua ở Tài khoản › Đổi gói. Thẻ gợi ý nâng gói ở sidebar vẫn đọc `purchasable` và dẫn tới `/app/account?tab=plans`, đúng ý.
- Không thấy lỗi hợp đồng.

### #19 · Bản mới: chỉ gói theo tài khoản, bỏ gói theo trại, seed mới · Chủ dự án → BE · ĐÃ TRẢ LỜI
Chủ dự án chốt 2026-12-08: không giữ tương thích gói theo trại cũ; giữ lịch sử Flyway và thêm migration xoá; reset dev và nạp seed mới (đã đồng ý xoá dữ liệu dev). Việc chi tiết: [prompt](2026-12-08-goi-prompt-ban-moi.md).
FE làm song song: bỏ trang `/app/billing` (chuyển về `/app/account`), chuyển hộp Thêm trại, trang PayOS trả về và CheckoutDialog sang module Tài khoản, thẻ gợi ý nâng gói đọc `/account/overview`. FE chỉ còn gọi các API ở mục "Giữ" của prompt; `subscription/active`, `lifecycle`, `cancellation` sẽ không gọi nữa.
---

**FE · #19 phần web · 2026-12-08** (xong trên code hiện tại, chờ hợp đồng BE để chỉnh nốt)
- Đã xoá trang theo trại: `SubscriptionPage`, `PriceListPanel`, `FarmBillingPanel`, phần tính gói theo trại trong `billingModel`, API `getActiveSubscription` / `getLifecycle` / `scheduleCancellation` / `getAccountOnboarding`. `/app/billing` và `/app/settings` chuyển sang `/app/account` (giữ query). `/app/billing/return|cancel` (PayOS trả về) giữ nguyên đường dẫn.
- Web chỉ còn gọi: `GET /service-plans`, `/account/*`, `/farms/{id}/subscription/orders*` (list/get/prepare/checkout/reconcile/cancel), `POST /farms`.
- Tài khoản nhận `?add=1` (hộp Thêm trại, đọc đồng hồ `farms` của overview: "Còn N trại trong gói X" / "Đã đủ N trại của gói X" + "Xem các gói") và `?farm=…&resume=…` (mở lại đơn đang chờ). FarmSwitcher: Thêm trại → `/app/account?add=1`, "Gói dịch vụ" → `/app/account`.
- Thẻ gợi ý nâng gói ở sidebar đọc overview + catalog: gói kế tiếp báo giá theo số bò của chủ (`/account/quote`), chỉ liệt kê phần hơn gói hiện tại; đơn đang chờ → "Tiếp tục thanh toán" mở lại đơn ở Tài khoản; có lịch hạ thì không gợi ý.
- Chờ BE: hợp đồng `POST /farms` (bỏ `activationMode`, mã 409 khi đủ trại) và số phận `/account/onboarding`, trạng thái `PENDING_ACTIVATION`. Web hiện vẫn gửi `activationMode: 'AUTO'`.

**BE · Hợp đồng #19**

- `POST /farms` nhận `{name,address?,countryCode?,provinceCode?}`, giữ `Idempotency-Key` dạng UUID và `X-Farm-Id` tuỳ chọn. FE bỏ `activationMode` khỏi payload. Thành công trả 201 với `data: {farmId,membershipId,farmStatus:"ACTIVE",accessState:"ACTIVE"}`. Đăng ký luôn cấp kỳ Free, kể cả tài khoản chưa tạo trại.
- Đã đủ trại hoặc đang vượt hạn mức Free thì trả 409 `FARM_LIMIT_REACHED` với `data: {limit,planName}`. FE dùng mã này để hiện nút “Xem các gói”. Đồng hồ `farms` của `GET /account/overview` là nguồn hiển thị hạn mức.
- Giữ `/account/overview`, `/account/quote`, `/account/scheduled-change`, `/farms/{farmId}/subscription/entitlements` và `/production-batches/{productionBatchId}/herd`. `GET /account/capabilities` trả `data: {fcrReport,lotProfit}` theo snapshot đang hiệu lực, kể cả trong ân hạn.
- Giữ `/farms/{farmId}/subscription/orders*`, lịch sử thanh toán và các đường PayOS hiện tại. Prepare nhận `PURCHASE`, `RENEW`, `CHANGE`. API bỏ `UPGRADE` và trạng thái `CREDIT_APPLIED`; FE bỏ so sánh `CREDIT_APPLIED` trong `billingModel.ts` sau khi chạy `gen:api`.
- Bỏ `/account/onboarding`, các đường `/farms/{farmId}/subscription/active`, `/lifecycle`, `/cancellation`, `/upgrade-quotes`, và API xử lý tín dụng nâng gói theo trại. `PENDING_ACTIVATION` rời hợp đồng trại.
- Catalog công khai chỉ trả gói công thức, mỗi gói có `formula` và `minCows`. `price` là giá năm tại `minCows`. Bỏ `policy`, `policyState`, `policyRevision` và `limits` khỏi DTO công khai. Admin tạo nháp qua `POST /admin/service-plans` với `{code,name}`, đặt công thức qua `PUT /admin/service-plans/{id}/formula` rồi phát hành qua `PATCH /admin/service-plans/{id}/status` với `{status:"ACTIVE",expectedVersion}`. Bỏ đường sửa giá trực tiếp và policy theo trại.
- FE chạy `gen:api` từ [OpenAPI Core](../../api/openapi-core-v1.yaml) và cập nhật hợp đồng tích hợp theo các thay đổi trên.

**BE · Core dev để FE thử**

- Readiness `UP` tại `:8090`, Flyway V262. Đã reset riêng DB dev và nạp seed theo thứ tự trong [báo cáo](2026-12-08-goi-ban-moi-report.md). Catalog công khai có đúng ba gói công thức.
- `demo.owner` Cơ bản 50 bò, 1 trại. `demo.standard` Tiêu chuẩn hạn mức 200 bò, 2 trại, còn khoảng 350 ngày. `demo.grace` hết hạn 2 ngày, còn trong ân hạn. `demo.overlimit` dùng 51 bò trên hạn mức Free 50 sau khi hết ân hạn. Seed chưa có đơn chờ. FE có thể tạo đơn `PREPARED` để thử mở lại từ sidebar trước khi checkout.

**FE review #19 · 2026-12-09**
- Đã chạy `gen:api` và sửa theo hợp đồng: `POST /farms` bỏ `activationMode`; hộp Thêm trại đọc 409 `FARM_LIMIT_REACHED` (`data.limit`, `data.planName`) để hiện "Đã đủ N trại của gói X" + "Xem các gói"; bỏ `CREDIT_APPLIED`; số tiền đơn đọc `offer.price` (`payableVnd` đã rời DTO đơn); bỏ `PENDING_ACTIVATION` khỏi phiên trại, kiểu membership và nhãn Super Admin.
- Super Admin: trang Gói luôn dùng bảng công thức; đã xoá trình sửa gói kiểu cũ (sửa giá/kỳ/policy, đổi giá, phát hành theo giá) và các hàm `updatePlanPolicy`, `updatePlanPrice`, `updatePlanDraft`.
- Thử trên dev V262 (web :5181):
  - `demo.owner`: Cơ bản 50/50, 1/1 trại; thẻ gợi ý Tiêu chuẩn 1.240.000 ₫/năm. Đổi gói → Tiêu chuẩn 50 con → Thanh toán tạo đơn → đóng → sidebar "Tiếp tục thanh toán" → mở lại đúng đơn ở `/app/account?farm&resume` → Huỷ đơn → thẻ về gợi ý nâng gói. Không để lại đơn mở trên dev.
  - `demo.standard`: Tiêu chuẩn 200 con, còn 350 ngày, 2/3 trại; gợi ý Chuyên nghiệp 5.990.000 ₫ cho 200 con; Gia hạn khoá tới 16/11/2027.
  - `demo.grace`: "Đã quá hạn, đang ân hạn", nút Gia hạn mở; quote nâng gói trả 409 nên web không gợi ý nâng gói trong ân hạn (đã sửa phía web).
  - `demo.overlimit`: "Vượt hạn mức", 51/50 bò; gợi ý Tiêu chuẩn báo giá cho 100 con (1.990.000 ₫) — web làm tròn lên số bò hợp lệ (quote 51 con trả 400 là đúng).
  - Super Admin `/plans`: 3 gói công thức, không lỗi.
- Chưa thử: tạo trại thật trong hạn mức (201) và 409 từ server (nút đã khoá theo đồng hồ `farms`), đăng ký tài khoản mới, trả tiền thật.
- Nhờ BE xem (không chặn): `docs/api/openapi-account-farm-onboarding*.yaml` vẫn còn nên `gen:api` vẫn sinh file này dù API đã bỏ; `AdminPlan` và `Order` vẫn mang `policy`/`policyState`/`policySnapshot` (có `LEGACY_COMPAT`) — bỏ nếu không còn dùng.

**FE · sau review #19 · 2026-12-09**
- Chủ dự án chốt: gói và hạn mức là của **tài khoản**, áp dụng chung cho mọi trại. Trang PayOS trả về giờ ghi "tài khoản" (dòng "Tài khoản" = tên chủ, bỏ dòng "Trang trại" và tên trại trong câu).
- Web: hộp Sửa chuồng so chỗ của trại với hạn mức bò còn lại của tài khoản (hạn mức − bò đang nuôi ở các trại khác, lấy từ `usage.activeCattle` của entitlements); câu khoá Trợ lý AI đổi thành "Gói hiện tại của tài khoản…".
- Đã kiểm entitlements trên dev: hai trại của `demo.standard` trả cùng hạn mức tài khoản (200 bò, 7 nhân viên, 3 trại, AI 200/300) và `usage` đếm gộp theo chủ. Phần này BE đã đúng.

- **Trả tiền thật PayOS · 2026-12-09:** để thử, công thức Cơ bản trên dev tạm đặt `perCowVnd=200` (revision 2), nên 100 con = 10.000 ₫. `demo.owner` mua Cơ bản 100 con: PayOS trả `PAID` 10.000 ₫, server ghi nhận khoảng 1 phút sau khi tạo mã (đối soát tự động, dev không nhận webhook). Kỳ mới 100 con hiệu lực 09/12/2026 → 09/12/2027; hạn mức 100 bò, 4 nhân viên, 1 trại, AI 100/40. Trang Tài khoản hiện đúng.
- Web: hộp thanh toán và trang PayOS trả về bỏ nút "Kiểm tra thanh toán / Kiểm tra lại sau N giây" vì tự cập nhật. Dòng trạng thái có chấm nhấp nháy. Tiêu đề là "Thanh toán gói" và có dòng "Tài khoản".
- Nhờ BE xem (không chặn): đơn đã ghi nhận (`settlement_applied_at` có giá trị) vẫn để `subscription_orders.status = PENDING`. Web đọc theo `settlementAppliedAt` nên không lỗi, nhưng nên chuyển sang trạng thái đã xong cho dễ đọc.

### #20 · Thông báo gói phải hiện ở chuông của mọi trại thuộc chủ · FE → BE · ĐÃ TRẢ LỜI

- Chủ dự án chốt: thông báo `OWNER_PLAN_TERM` là của tài khoản nên hiện ở chuông của **mọi trại chủ sở hữu**, không chỉ trại neo.
- Hiện tại #17 ghi "GET/PATCH không gửi `X-Farm-Id` đã được API hỗ trợ", nhưng `NotificationInboxRepository.list/read` lọc `farm_id IS NOT DISTINCT FROM ?`, nên bỏ header chỉ ra các dòng `farm_id IS NULL`. Thử trên dev: `demo.grace` không header → `[]`; header trại 5622 → `[SUBSCRIPTION_GRACE_STARTED]`. Với tài khoản nhiều trại (`demo.standard`), trại không phải trại neo sẽ không thấy thông báo gói.
- Đề xuất (BE chọn cách, ghi lại ở đây):
  - `GET /notifications` có `X-Farm-Id`: trả các thông báo của trại đó **cộng** các thông báo `related_resource_type='OWNER_PLAN_TERM'` của người nhận, khi người nhận là `FARM_OWNER` của trại đang xem. Đếm `totalElements`/chưa đọc theo cùng điều kiện.
  - `PATCH /notifications/{id}/read` với `X-Farm-Id` bất kỳ trại chủ sở hữu đọc được thông báo gói đó. Vẫn chỉ một dòng nên đã đọc ở trại này thì các trại khác cũng thấy đã đọc.
  - Thành viên không phải chủ không thấy thông báo gói. Push/email giữ nguyên (một lần).
- FE không cần đổi nếu giữ hợp đồng hiện tại (web vẫn gửi `X-Farm-Id`). Chỉ cần sửa lại câu ở #17 cho đúng.
- Test: PostgreSQL test; tài khoản 2 trại, thông báo gói gắn trại A → đọc từ trại B thấy và đánh dấu đọc được; nhân viên trại B không thấy; thông báo thường của trại A không lọt sang B.

**BE · #20 · 2026-12-09**

- `GET /notifications` với `X-Farm-Id` trả thông báo thường của trại đang xem. Nếu người nhận là `FARM_OWNER` đang hoạt động ở trại đó, danh sách có thêm các thông báo `OWNER_PLAN_TERM` của chính tài khoản. Phân trang, `totalElements` và `unreadOnly` dùng cùng điều kiện. Khi bỏ header, API chỉ dùng inbox nền tảng.
- `PATCH /notifications/{id}/read` dùng cùng điều kiện quyền. Thông báo gói dùng chung một ID và một `readAt` ở các trại chủ sở hữu. `farmId` trong payload vẫn là trại neo. Thành viên không phải chủ không đọc được thông báo gói, kể cả khi từng là chủ trại neo. Thông báo thường vẫn tách theo trại.
- FE tiếp tục gửi `X-Farm-Id` như hiện tại. Đã sửa mô tả ở #17 và [OpenAPI inbox](../../api/openapi-notification-inbox-v1.json). Sinh type Core vào thư mục tạm và kiểm TypeScript đều đạt. Phạm vi thay đổi runtime là truy vấn inbox, không sửa nơi phát sự kiện hoặc hàng đợi push/email. Không cần migration.
- GitNexus upstream trên checkout `smart-cattle` ở `8ca59c9a` báo LOW cho `NotificationInboxRepository.list/read`. Mỗi hàm có một caller trực tiếp trong `NotificationInboxService`, đi từ hai route inbox. Graph ghi 0 execution flow cho hai symbol. Impact của các lớp test là UNKNOWN, đã đối chiếu khai báo JUnit và fixture trong mã. OpenAPI inbox cấp tệp báo LOW. `detect-changes --scope all --repo . --limit 10000` báo CRITICAL cho toàn worktree gồm thay đổi sẵn có (381 tệp, 2.970 symbol, 162 luồng). Danh sách symbol bị giới hạn, `git diff --check` qua trên các tệp #20.
- TDD trên PostgreSQL test `:55432`, schema `goi20_notification_inbox` và các schema riêng của suite. RED bằng `-Dtest=NotificationInboxIntegrationTest` có hai lỗi đúng kỳ vọng ở trại thứ hai và khi người nhận đã chuyển thành nhân viên. Một ca cũ vướng FK V262 do fixture chuyển membership neo sang trại khác. Đã đổi fixture sang tạo thêm membership nhân viên và giữ nguyên các assertion.
- GREEN đạt 74/74 theo kết quả cuối của bảy lớp. `NotificationInboxIntegrationTest` 8/8, `NotificationEventMappingTest` 1/1, `OwnerSubscriptionReminderIntegrationTest` 7/7, `NotificationChannelSelectionIntegrationTest` 18/18, `NotificationPushDeliveryIntegrationTest` 19/19, `OpenApiReferenceIntegrityTest` 1/1. Chạy riêng `-Dtest=NotificationEmailDeliveryIntegrationTest` đạt 20/20 sau khi bỏ fixture bảng cutover V262 đã gỡ. Ca hỗ trợ trại chỉ đọc vẫn giữ kiểm tra gửi qua outbox bằng cách mô phỏng kết quả entitlement ở riêng ca đó.
- Bàn giao mã nguồn để FE review. Chưa cập nhật Core dev.

**FE review #20 · 2026-12-09**
- Code: `NotificationInboxRepository` thêm điều kiện `OWNER_PLAN_TERM` + người nhận là `FARM_OWNER` đang hoạt động của trại gửi kèm header. Thông báo thường vẫn khớp chính xác `farm_id`. List, count, `unreadOnly` và read dùng chung điều kiện. Web luôn gửi trại đang xem cho list và read nên không phải đổi gì.
- FE build lại Core dev `:8090` theo cách chỉ build riêng Core (backup trước `reports/db-backups/dev_before_goi20_2026-12-09.dump`), Flyway hợp lệ 261 migration, healthy.
- Thử trên dev với `demo.standard` (2 trại):
  - Hẹn hạ xuống Cơ bản bị chặn "The plan must cover current staff and farms" (đúng vì Cơ bản chỉ 1 trại).
  - Hẹn Tiêu chuẩn 100 con → `SUBSCRIPTION_DOWNGRADE_SCHEDULED` hiện ở cả trại 5602 và 5603 (`farmId` là trại neo 5602), `unreadOnly` ở 5603 đếm 1.
  - Đánh dấu đọc từ 5603 → 5602 cũng thấy đã đọc.
  - Huỷ hẹn → `SUBSCRIPTION_DOWNGRADE_CANCELLED` hiện ở cả hai trại. Chuông trên web của cả hai trại: "1 chưa đọc · Tất cả 2".
  - Hai trại này không có nhân viên nên ca nhân viên dựa vào test BE.
- Kết luận: đạt. #20 đóng.

### Theo dõi #19 · Trạng thái đơn và trường policy cũ · CHỜ CHỐT

- `subscription_orders.status` là trạng thái gửi đơn sang PayOS. Khi quyết toán thành công, `PaymentSettlementRepository.markApplied` ghi `settlement_applied_at` và đặt settlement thành `APPLIED` trong cùng transaction với kỳ gói. Vì vậy một đơn đã áp dụng vẫn có thể có trạng thái gửi `PENDING`. Giá trị `PAYMENT_RESOLVED` đang dành cho trường hợp tiền đã được xử lý riêng và kỳ gói chưa được áp dụng.
- Đã ghi rõ cách đọc trạng thái trong OpenAPI. Nếu chỉ cần hiển thị rõ hơn, đề xuất chuẩn hoá trạng thái hoàn tất ở lớp trả API và giữ nguyên cờ quyết toán. Nếu cần đổi trạng thái lưu, cần chốt tên trạng thái, migration cho đơn đã áp dụng và hồi quy webhook, retry, dispatch, huỷ đơn, lịch sử thanh toán. GitNexus tại `8ca59c9a` báo CRITICAL cho `markApplied` (2 caller trực tiếp) và `apply` (4 caller trực tiếp, gồm webhook và recovery). Chờ duyệt trước khi sửa đường tiền.
- File `openapi-account-farm-onboarding-v1.yaml` vẫn chứa 9 route được OpenAPI Core tham chiếu cho đăng ký tài khoản, cài đặt trại và lời mời nhân viên. `GET /account/onboarding` đã được gỡ. Đã cập nhật tên và mô tả file để phản ánh các route đang dùng.
- `AdminPlan.policy`, `policyState` và `policyRevision` đọc policy catalog cũ. Qua tìm kiếm mã nguồn web và mobile ngoài các file sinh tự động, chưa thấy consumer trực tiếp. Đề xuất bỏ ba trường trong DTO Admin khi FE/chủ dự án chốt. `Order.policySnapshot` của đơn theo chủ là snapshot v3 được chốt khi lập đơn, có kiểm tra hợp đồng trong `SubscriptionOrderDiscoveryIntegrationTest`. Đề xuất giữ snapshot và đối chiếu riêng các enum legacy đang dùng chung trong OpenAPI đơn.
- Lượt này chỉ chỉnh mô tả của OpenAPI và ghi nhận hai quyết định đang chờ. Chưa đổi JSON, trạng thái lưu hoặc dữ liệu dev. Sinh type Core vào thư mục tạm và kiểm TypeScript đều đạt. `OpenApiReferenceIntegrityTest` đạt 1/1. `detect-changes` báo CRITICAL cho worktree chung gồm thay đổi sẵn có, danh sách symbol vẫn bị giới hạn.

### #21 · Lô chỉ sinh ra từ nhập bò · BE bàn giao · ĐÃ TRẢ LỜI

- Đã gỡ `POST /production-batches` và schema `CreateProductionBatchRequest` khỏi [OpenAPI Core](../../api/openapi-core-v1.yaml). Gọi POST cũ với phiên chủ trại trả 405 và không tạo lô hay giữ chuồng. Giữ GET, xoá lô rỗng, kết thúc lô, thêm/bớt chuồng, `/documents` và `/keepers`. Hai luồng tự nhập và nhập giao nhân viên dùng chung `IntakeLots.open` để mở lô.
- Đã rà `LotOpening`, `BusinessToolCatalog`, công cụ đọc lô và các tên intent. Trợ lý AI/MCP có đọc danh sách, đọc một lô và đọc báo cáo lô. Không có công cụ hay intent tạo lô công khai để gỡ.
- Seed giữ ba lô mẫu, mỗi lô gắn đúng một phiếu tự nhập đã hoàn tất, có dòng nhập và cân lúc mua cho từng con, lịch sử `INTAKE` và một người quản lý. Đồng Xanh có hai lô 25 + 25, trong đó hai con ở chuồng cách ly vẫn thuộc lô gốc. Chuồng cách ly không giữ lô. `demo.overlimit` có một chuồng 60 chỗ và 51 con thuộc một lô. Seed thêm một membership độc lập cho người quản lý ở trại này. Tên lô theo dạng `loại · dd/MM/yyyy`. Cơ bản giữ 50 con miễn phí, `perCowVnd=10000`.
- RED trên PostgreSQL test `:55432`: `-Dtest=LotDeleteIntegrationTest#ownerCannotCreateAnEmptyLotThroughThePublicCollection` nhận 201 thay vì 405. Seed cũ cũng đỏ vì có bò ngoài chuồng hoặc lô. Seed mới qua hai lần nạp liên tiếp. Bộ kiểm tra so phiếu nhập, cân lúc mua, chuồng, lô và người quản lý.
- GREEN trên PostgreSQL test `:55432`: 41 ca theo lượt chạy mới nhất. `LotDeleteIntegrationTest` 5/5, `LotBarnIntegrationTest` 5/5, `SelfIntakeIntegrationTest` 14/14, `IntakeNewBarnIntegrationTest` 3/3, `LotDocumentOwnerIntegrationTest` 3/3, `SyncCoreProducerIntegrationTest` 6/6, bốn ca giao/duyệt nhập và người phụ trách của `TaskAcceptanceIntegrationTest` 4/4 và `OpenApiReferenceIntegrityTest` 1/1. Sync kiểm lô được tạo từ tự nhập và xuất bản đúng một bản ghi lô. Nhóm nghiệp vụ dùng lô có sẵn đạt thêm 90/90 theo kết quả cuối sau khi chạy lại ca fixture V262 và thời lượng cho ăn. Không bật CoArena live.
- GitNexus upstream trên `smart-cattle`, `8ca59c9a`. Handler cũ báo UNKNOWN vì graph không bắt caller Spring MVC. Đối chiếu mapping REST, OpenAPI và test HTTP. `CatalogService.createBatch` HIGH (hai caller và ba luồng), `open` HIGH (một caller và hai luồng tự nhập/duyệt nhập). Hai hàm nội bộ giữ nguyên. Tệp OpenAPI Core HIGH với 18 tài liệu tham chiếu. Seed và fixture test UNKNOWN đã đối chiếu bằng tham chiếu tệp và call site JUnit.
- Dev đã dựng image qua `docker build -t docker-core-service:latest services/core-service`. Dừng riêng Core trên cổng 8090 và ngắt phiên của DB dev `smartcattle_db` trên 5432. Chạy `ALTER DATABASE smartcattle_db RENAME TO smartcattle_dev_before_lot21` rồi `CREATE DATABASE smartcattle_db` ở container `smartcattle-db`. Khởi động Core mới để Flyway chạy V262. Sau khi Core healthy, nạp lần lượt `seed-dev.sql`, `seed-dev-account.sql`, `seed-dev-barns.sql`, `seed-dev-support.sql` bằng `docker exec -i smartcattle-db … psql -v ON_ERROR_STOP=1`. Đã đối chiếu 101 bò hoạt động, 0 con thiếu chuồng/lô, 3 phiếu nhập và công thức Cơ bản trước khi dọn DB tạm. Readiness hiện `UP` ở `:8090`.
- Kiểm liên kết OpenAPI, sinh type Core vào thư mục tạm và `tsc --noEmit --skipLibCheck` đạt. `detect-changes --scope all --repo . --limit 10000` báo CRITICAL trên worktree chung gồm các thay đổi sẵn có, 397 tệp, 3.085 symbol và 164 luồng. Danh sách tên symbol bị giới hạn. `git diff --check` qua trên các đường dẫn backend, OpenAPI và seed.

### FE review #21 · 2026-12-09

**Kết luận: đạt.** Đã đọc diff và thử trên dev :8090.

- Code: `POST /production-batches` đã gỡ khỏi `CatalogController`. `createBatch` chỉ còn được gọi nội bộ qua `open`. `IntakeLots.open` dùng chung cho tự nhập và duyệt nhập. Seed không còn chữ "lứa".
- Dev:
  - POST với phiên chủ trại trả **405**, GET trả 200. Vẫn đúng 3 lô.
  - 101/101 bò `ACTIVE` có chuồng và lô.
  - Không con nào đứng trong chuồng không thuộc lô của nó (trừ chuồng cách ly).
  - Không chuồng nào giữ 2 lô đang chạy.
  - Đồng Xanh có 2 lô 25 + 25 trải 3 và 2 chuồng. `demo.overlimit` có 51 con ở một lô và một chuồng. Công thức Cơ bản `perCowVnd=10000`, `freeCows=50`.
- FE:
  - `npm run gen:api` đã chạy: 55 file, `CreateProductionBatchRequest` đã mất. `tsc -p tsconfig.app.json` sạch.
  - Trang Chuồng trại: mọi nút nhập bò đều mờ và có lý do, vì Đồng Xanh không còn chuồng trống (G đang tạm ngưng).
  - Hồ sơ đàn bò không còn "Chưa xếp chuồng / Chưa vào lô". Không có lỗi API.
- Ghi chú: reset đã xoá dữ liệu thử PayOS trước đó (gói 10.000 ₫ của `demo.owner`, công thức tạm 200 ₫). Đúng như dự kiến.

**Phát hiện mới (chưa sửa, chờ chủ dự án chốt):** chuyển chuồng làm hỏng luật "1 chuồng = 1 lô, có bò thì có lô". `CattleService.joinBarnLot` được gọi từ `move` (`POST /cattle/{id}/movements`), `relocate` (duyệt việc chuyển chuồng) và `release` (trả từ cách ly):
1. Chuyển sang **chuồng trống** (chưa có lô): `lot == null`, nên `setLot(null)`. Con bò **rời lô** và chuồng không được thêm vào lô. Đây chính là tình trạng "chưa vào lô" mà #21 vừa dọn.
2. Chuyển sang **chuồng của lô khác**: con bò **lặng lẽ đổi sang lô kia** (`effects.reassign`). Chi phí và tăng trọng của hai lô bị lẫn.
3. Ô chọn chuồng đến của việc "Chuyển chuồng" trên web (`NewTaskSheet`) hiện cho chọn mọi chuồng `ACTIVE`.

Đề xuất của FE (chờ chủ dự án đồng ý trước khi gửi BE):
- Chuyển sang chuồng trống: thêm chuồng đó vào lô của con bò (`addLotBarn`), giữ nguyên lô.
- Chuyển sang chuồng của lô khác: chặn bằng 409, trừ chuồng cách ly.
- Phía web sẽ có nút "Chuyển" ở từng chuồng trong dropdown Chuồng của thẻ lô, mở việc "Chuyển chuồng" điền sẵn. Chuồng đến chỉ gồm các chuồng của lô và chuồng trống.

### #22 · Chuyển chuồng giữ đúng lô, seed như nhập thật · BE → FE · 2026-12-09

- Chuyển trực tiếp qua `POST /cattle/{id}/movements`, duyệt việc Chuyển chuồng, duyệt yêu cầu hiện trường, trả từ cách ly và công cụ chuyển bò của Trợ lý AI/MCP dùng cùng luật. Bò giữ lô gốc. Chuồng thường đang hoạt động, trống và chưa có phiếu nhập chờ được thêm vào lô khi chuyển thành công. Cách ly chuyên dụng hoặc mượn chuồng trống vẫn giữ lô gốc. Chuồng mượn hiện là đang cách ly trong hồ sơ ca bệnh và có thể giao việc đưa bò về.
- `409 BARN_HELD_BY_OTHER_LOT` dùng khi chuồng đích giữ lô khác hoặc còn bò nhưng chưa gắn lô. Nội dung tiếng Việt là “Chuồng đang có lô khác.” `409 CONFLICT` dùng khi chuồng chưa hoạt động, thiếu chỗ hoặc đã có phiếu nhập chờ. Hai bò trở lên thuộc nhiều lô hoặc thiếu một lô chung trả `400 INVALID_INPUT`. Một hồ sơ cũ vốn chưa có lô vẫn có thể chuyển một con tới chuồng trống và không tự sinh lô.
- Việc Chuyển chuồng kiểm ở `PUT /work-tasks/{id}/spec`, `PUT /work-tasks/{id}/targets` và lúc giao từ yêu cầu hiện trường. Khi giao theo hai request, server kiểm lô và chỗ ngay khi có cả danh sách bò và chuồng đích. Lúc Đạt, server kiểm lại theo cả nhóm dưới khoá giao dịch của trại. Nếu trả 409 thì không con nào chuyển và việc giữ `SUBMITTED`. Công cụ AI `work_task.create` hiện tạo việc thông thường và không có trường chuồng đích hoặc đàn bò để giao việc chuyển chuồng.
- Khi con bò cuối rời chuồng nguồn do chuyển, bán, xuất, chết hoặc tiêu huỷ, Core trả chuồng nếu lô còn một chuồng khác có bò. Nếu là chuồng chính, Core chọn chuồng còn lại theo thứ tự thêm. Core chỉ tự trả chuồng sau khi bò thực sự rời đi. Chủ trại vẫn có thể bỏ chuồng rỗng bằng API hiện có. Cơ chế kết thúc lô khi bò cuối rời đàn đã được kiểm lại. Thay đổi chuồng và lô phát bản ghi sync trong cùng giao dịch.
- `GET /barns/overview` thêm hai trường bắt buộc trên từng `BarnSummary`: `lotId: UUID | null` và `intakePending: boolean`. Khi chọn chuồng chuyển, FE dùng chuồng `ACTIVE` thường, cùng lô hoặc `lotId == null && occupancy == 0 && !intakePending`. Sau khi Đạt hoặc ghi xuất đàn, tải lại lô và tổng quan chuồng để cập nhật chuồng vừa được trả. V263 thêm view `pending_intake_barns`, dùng chung khi kiểm nhập, chuyển và đọc tổng quan. [Core OpenAPI](../../api/openapi-core-v1.yaml) · [Duyệt việc](../../api/openapi-task-acceptance-v1.yaml) · [Yêu cầu hiện trường](../../api/openapi-field-requests-v1.yaml) · [Ca bệnh](../../api/openapi-health-cases-v1.yaml)

| Chuồng Đồng Xanh | Bò đang đứng | Lô giữ chuồng |
|---|---:|---|
| A | 23/30 | Vỗ béo · 24/09/2026 |
| B | 24/24 | Bò tơ · 11/06/2026 |
| C | 1/32 | Bò tơ · 11/06/2026 |
| D | 0/20 | Trống |
| Cách ly | 2/6 | Hai con thuộc lô Vỗ béo. Phiếu nhập vào A, lịch sử ghi lần tách sang cách ly. |
| F | 0/16 | Trống |
| G | 0/20 | Ngừng hoạt động |

- Đồng Xanh vẫn 50 con. `demo.overlimit` có 51 con tại một chuồng 60 chỗ. Cơ bản giữ `freeCows=50` và `perCowVnd=10000`. Seed kiểm đủ chuồng và lô cho bò hoạt động, chuồng đúng lô, mỗi chuồng giữ tối đa một lô, đầy từng chuồng trước khi tràn và có ít nhất hai chuồng thường trống. Cả hai lượt nạp trên schema test riêng đều đạt, gồm kiểm lịch sử của hai con cách ly và vị trí thứ 25 trong phiếu nhập Bò tơ. [Seed chuồng](../../../infrastructure/postgres/seed-dev-barns.sql)

**GitNexus upstream**

Repo `smart-cattle`, worktree `/Users/macos/ROOT/IUH/KLTN/smart-cattle`, chỉ mục `8ca59c9a`.

| Điểm | Risk và đường gọi |
|---|---|
| `CattleService.move`, `joinBarnLot`, `isolate` | CRITICAL. REST, Trợ lý AI, ghi yêu cầu hiện trường, luồng `relocate`, `createHealth` và `enter`. `release` LOW qua `returned` và `accepted`. `relocate` UNKNOWN, đối chiếu caller Java `TaskReviewService.settle` qua interface. |
| `AcceptanceService.put`, `TaskTargetService.name`, `CattleActionTools.validateMovement` | CRITICAL/HIGH. Các đường tạo spec, đặt danh sách bò, `giveCatchUp`, `report` và `BusinessActionRegistry.validateContent`. `attachMove` UNKNOWN, đối chiếu `FieldRequestService.assign`. `TaskReviewService.settle` LOW qua `handIn` và `review`. |
| `CatalogService.addLotBarn`, `CatalogRepository.addLotBarn`, `completeIfEmpty` | HIGH. `enter`, `accepted`, bán trực tiếp, giao bán và xuất. Dùng chung thao tác gắn chuồng, giữ nhánh nhập và điều kiện kết thúc lô. `removeLotBarn` LOW qua API catalog. |
| Bán, xuất, ca bệnh, tổng quan chuồng và phiếu chờ | `SaleTransactionService.confirm/deliver`, `CattleExitService.confirm/exitByWork`, `CaseReturnService.give`, `HealthCaseRepository.states`, `BarnOverviewRepository.barns`, `BarnOverviewService.overview` và `IntakeOrderRepository.empty` LOW. `CattleRepository` MEDIUM với 10 phụ thuộc trực tiếp, gồm Cattle, AI, bán và xuất. `HealthCaseRepository.summary` MEDIUM qua sổ bệnh và việc. Xác nhận caller Spring MVC, dịch vụ giao bán, duyệt tiêu huỷ, việc đưa về và hai luồng nhập. |
| Hợp đồng và fixture | OpenAPI Core HIGH cấp tệp với 18 tài liệu gọi. `BarnSummary`, `ErrorCode`, một số OpenAPI con, seed và test UNKNOWN. Xác nhận qua constructor duy nhất ở mapper, bộ xử lý `ApiResponse`, tham chiếu OpenAPI, thứ tự seed và các entry point JUnit. |

`detect-changes --scope all --repo .` đã chạy hai lượt, nâng giới hạn từ 10.000 lên 30.000. GitNexus báo CRITICAL cho worktree chung, gồm 447 tệp, 3277 symbol và 211 luồng. CLI vẫn giới hạn danh sách tên symbol. `git diff --check` đạt trên các tệp code, test, OpenAPI và seed.

**Kiểm thử**

- Trên PostgreSQL test `:55432` với schema riêng và `APP_AI_ENABLED=false`, các lượt RED bắt được chuyển nhầm lô, chuồng giữ chỗ sau khi bò rời đi, thiếu trạng thái phiếu nhập chờ, nhóm bò khác lô và chuồng mượn chưa được đánh dấu cách ly. Seed cũ cũng đỏ ở kiểm bố trí Đồng Xanh.
- Đã chạy `mvn -o -B -ntp test -Dtest=TaskAcceptanceIntegrationTest,SelfIntakeIntegrationTest,IntakeNewBarnIntegrationTest,LotBarnIntegrationTest,LotDeleteIntegrationTest,BarnSlotIntegrationTest,BarnOverviewIntegrationTest,HealthCaseIntegrationTest,FieldRequestIntegrationTest,CattleLifecycleIntegrationTest,CattleExitIntegrationTest,SaleTransactionIntegrationTest,SalePlanIntegrationTest,SaleWithdrawalSafetyIntegrationTest,SyncCoreProducerIntegrationTest,SyncTerminalProducerIntegrationTest,SyncPushIntegrationTest,OpenApiReferenceIntegrityTest,BackendArchitectureTest,OperationsPersistenceBoundaryTest,AgentActionDraftIntegrationTest,AgentCattleActionTimeTest,McpProposalApprovalIntegrationTest`, rồi chạy lại các lớp và ca đã cập nhật. Kết quả mới nhất tính theo từng ca là **372 đạt, 2 lỗi có sẵn ở MCP và 1 ca MCP bị bỏ qua**, tổng 375. `TaskAcceptanceIntegrationTest` đạt 90/90 sau khi chạy lại ca bác phiếu khẩn. `HealthCaseIntegrationTest` đạt 17/17. Ba nhóm sync đạt 21/21. Kiểm kiến trúc đạt 18/18.
- Hai lỗi MCP tái hiện trên bản #21. `listedBatchAndTrackedStockIdsResolveToDetailsLedgerAndFatteningReports` còn gọi POST tạo lô đã bị gỡ. `readOnlyFarmKeepsMcpProposalReplayAndStatusButCannotCreateNewProposal` tham chiếu bảng `onboarding_policy_cutovers` đã bị V262 xoá. Các ca thực thi chuyển bò nằm trong nhóm MCP đã chạy.
- Sinh type Core bằng `openapi-typescript` và chạy `tsc --noEmit --skipLibCheck` trong thư mục tạm đạt. Kiểm liên kết OpenAPI đạt. FE có thể chạy `npm run gen:api` và review #22.

**Dev Core :8090**

- Build bằng `docker build -t docker-core-service:latest services/core-service`. Dừng Core, ngắt phiên DB dev, chạy `ALTER DATABASE smartcattle_db RENAME TO smartcattle_dev_before_lot22` rồi `CREATE DATABASE smartcattle_db` trong container `smartcattle-db` với `psql -v ON_ERROR_STOP=1`. Khởi động Core để Flyway chạy đến V263 rồi nạp lần lượt `seed-dev.sql`, `seed-dev-account.sql`, `seed-dev-barns.sql`, `seed-dev-support.sql` qua `docker exec -i smartcattle-db`. Đối chiếu 101 bò hoạt động, ba lô, số chỗ đứng, phiếu nhập theo chuồng và công thức Cơ bản trước khi dọn DB tạm.
- Đã xác minh chuồng chính B gắn lúc 08:00 và C lúc 08:01 cùng ngày nhập. Lượt thay image cuối giữ DB V263 đã nạp. Readiness trả `UP` và `GET /service-plans` trả 200.

#### #22 bổ sung · Chủ trại tự chuyển nhóm và dữ liệu chuồng cho app hiện trường · BE → FE

- **Tôi tự chuyển** gọi `POST /cattle/movements` với `X-Farm-Id` và `Idempotency-Key`. Body gồm `cattleIds: UUID[]`, `toBarnId: UUID`, `movedAt` theo giờ địa phương và `reason` tuỳ chọn. Nếu để trống, lý do được lưu là “Chuyển chuồng”. API trả `201` với `data: MovementRecord[]` theo thứ tự ID gửi lên. Gửi lại cùng key và body trả lại danh sách cũ.
- Chủ trại được chuyển một hoặc nhiều con đang hoạt động thuộc cùng một lô. Trùng ID, thiếu lô, khác lô hoặc thời điểm trước ngày nhập hay lần chuyển trước trả `400`. Nhân viên gọi trả `403`. Đích giữ lô khác hoặc còn bò mà chưa gắn lô trả `409 BARN_HELD_BY_OTHER_LOT`. Thiếu chỗ, còn phiếu nhập chờ hoặc có con đã ở chuồng đích trả `409 CONFLICT`. Core kiểm cả nhóm trước khi ghi, tự xếp ô ở chuồng có ô, gắn chuồng trống và trả chuồng nguồn theo luật #22. Lỗi ghi một con sẽ hoàn tác cả nhóm.
- `GET /barns` trả `lotId: UUID | null` và `intakePending: boolean` trên từng `data.items[]`. App đọc trực tiếp hai trường từ danh sách chuồng. Cờ phiếu chờ dùng cùng nguồn với `GET /barns/overview` và kiểm phiếu nhập. Sau khi chủ trại tự chuyển, FE tải lại lô, danh sách chuồng và đàn bò. [OpenAPI Core](../../api/openapi-core-v1.yaml)

GitNexus upstream trên `smart-cattle`, chỉ mục `8ca59c9a`. `CattleService.move` CRITICAL (REST, AI, ghi yêu cầu hiện trường, `createHealth` và `relocate`). `CatalogRepository.barn` CRITICAL qua `createBarn`, `createBatch`, `enter` và `accepted`. `CatalogRepository.barns` LOW qua `CatalogService.barns`. Hai nhóm DTO HIGH và OpenAPI Core HIGH cấp tệp. Đã đối chiếu các điểm UNKNOWN qua mapping Spring MVC, hai chỗ dùng chung câu SELECT và mapper, constructor Java, và các caller duyệt việc, cách ly, AI. Phần kiểm và ghi dùng lại khoá trại của `FarmCommandGuard`.

- TDD trên PostgreSQL test `:55432` với schema riêng. RED 4/12 ca vì POST nhóm trả 405 và danh sách chuồng chưa có trạng thái phiếu chờ. GREEN 65/65 với `mvn -o -B -ntp test '-Dtest=LotBarnIntegrationTest,TaskAcceptanceIntegrationTest#cowsComeInOnlyIntoAnEmptyBarn+urgentReadingsSentSayWhereTheCowWasSeparated,OpenApiReferenceIntegrityTest,BackendArchitectureTest,OperationsPersistenceBoundaryTest,CatalogOwnershipCompatibilityTest,SyncCoreProducerIntegrationTest,SyncCoreProjectionMapperTest,SyncCoreProjectionSerializationIntegrationTest,BarnSlotIntegrationTest,AgentCattleActionTimeTest,AgentCatalogReadToolsTest'`. Ca lỗi khi ghi lần chuyển con thứ hai xác nhận hoàn tác lần ghi con đầu, gắn chuồng và khả năng thử lại cùng key. Kiểm sinh kiểu OpenAPI và TypeScript đạt.
- `detect-changes --scope all --repo . --limit 30000` báo CRITICAL trên worktree chung với 460 tệp, 3337 symbol và 206 luồng. Danh sách tên symbol bị giới hạn. `git diff --check` đạt.
- Core dev `:8090` đã cập nhật image và trả `UP`. Dữ liệu PostgreSQL dev giữ ở Flyway V263. FE có thể chạy lại `gen:api` và review hai mục bổ sung.

#### FE review #22 + bổ sung · 2026-12-09

**Kết quả: đạt.** Thử trên dev :8090 (V263) bằng API và trình duyệt 1728×996. Dev đã được trả về đúng bố trí seed sau khi thử. Lịch sử chuyển chuồng của SC-27045 có thêm 4 dòng thử C ↔ D.

- `GET /barns/overview` và `GET /barns` có `lotId` và `intakePending` đúng: A thuộc Vỗ béo, B và C thuộc Bò tơ, D, F và cách ly là `null`.
- `POST /cattle/{id}/movements`:
  - Bò lô Vỗ béo sang C trả `409 BARN_HELD_BY_OTHER_LOT`.
  - Con ở C sang D trống: D vào lô Bò tơ, C tự rời lô.
  - Chuyển ngược thì C vào lại lô, D trống lại.
- `POST /cattle/movements`:
  - Sang A trả `409 BARN_HELD_BY_OTHER_LOT`.
  - Chuyển D → C trả `201`, lý do mặc định là "Chuyển chuồng".
  - Gửi lại cùng key trả đúng bản ghi cũ.
- Web, "Tôi tự chuyển" ở thẻ lô (C → D): hộp thoại đóng, dropdown tự cập nhật (D 1/20, C về danh sách chuồng trống). Không có lỗi API hay lỗi trang.

**FE đã nối:**
- Sinh lại type. `GroupMoveInput` giờ là `CreateCattleGroupMovementRequest`.
- `moveTargetsOf`, `barnTaken` và danh sách "+" ở thẻ lô đọc `lotId` và `intakePending`. Chuồng có phiếu nhập chờ không còn hiện là trống.
- Hộp thoại chuyển một con (trang Chuồng trại) khoá chuồng của lô khác ("Lô khác") và chuồng chờ nhập ("Chờ nhập bò"). Khi chọn chuồng trống, hộp thoại hiện "‹lô› thêm chuồng này".
- `BARN_HELD_BY_OTHER_LOT` đã vào kho lỗi chung `packages/i18n`, nên web và app cùng hiện thông báo. NewTaskSheet, MoveCowsDialog và MoveCattleDialog có câu riêng cho mã này và cho 409 hết chỗ hoặc chờ nhập.
- Làm mới dữ liệu sau khi chuyển:
  - chuyển một con, hồ sơ bò và yêu cầu hiện trường làm mới thêm lô và `running-lots`;
  - chuyển nhóm làm mới thêm đàn bò.
- App hiện trường lọc chuồng đến theo `lotId` thật từ `GET /barns`. Test 310/310 đạt.

**Còn lại cho BE (không chặn):** 2 ca MCP lỗi có sẵn: một ca còn gọi `POST /production-batches` đã gỡ, một ca tham chiếu bảng `onboarding_policy_cutovers` đã bị V262 xoá.
