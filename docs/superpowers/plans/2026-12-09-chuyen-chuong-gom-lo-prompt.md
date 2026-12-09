# Prompt gửi Codex · #22 Chuyển chuồng giữ đúng lô, seed như nhập thật · 2026-12-09

Chủ dự án muốn xong trọn trong lần này để đẩy cho đồng đội. Làm hết các mục dưới, không để lại phần dở.

## Luật đã chốt (chủ dự án, 2026-12-09)
- **1 lô = 1 lần nhập. 1 chuồng giữ đúng 1 lô đang chạy. 1 lô có thể trải nhiều chuồng. Có bò là có chuồng và lô.**
- Nhập bò lấp đầy chuồng đầu rồi mới tràn sang chuồng sau. `SelfIntakeService` đã làm đúng (từ chối chuồng thừa bằng "Every barn named takes some of the cows"), không sửa.
- Lô vơi dần theo thời gian (bán, chết, xuất, chuyển), nên chủ trại phải **gom bò về ít chuồng hơn** được, và chuồng rỗng phải được trả lại để nhập lô mới.
- **Cách ly không đổi:** đưa sang chuồng cách ly hoặc bất kỳ chuồng trống nào, hoặc điều trị tại chỗ. Bò cách ly **vẫn thuộc lô gốc** (chi phí, tăng trọng, doanh thu tính cho lô gốc). Chuồng trống mượn để cách ly **không** gắn vào lô. `CattleService.isolate` hiện đã đúng, giữ nguyên.

## Lỗi hiện tại (FE review #21)
`CattleService.joinBarnLot` được gọi từ `move` (`POST /cattle/{id}/movements`), `relocate` (duyệt việc chuyển chuồng / yêu cầu chuyển bò) và `release` (trả từ cách ly):
1. Chuyển sang chuồng chưa có lô thì `setLot(null)`: bò **rời lô**, chuồng không vào lô.
2. Chuyển sang chuồng của lô khác thì bò **lặng lẽ đổi lô** (`effects.reassign`).
3. Chuồng đến của việc "Chuyển chuồng" (`PUT /work-tasks/{id}/spec` `toBarnId`) và của yêu cầu chuyển bò (`FieldRequestService.assign` → `AcceptanceService.attachMove`) không kiểm tra lô.

## Việc BE

### 1. Luật chuyển chuồng (một chỗ dùng chung cho `move`, `relocate`, `release` và Trợ lý AI/MCP `CattleActionTools`)
Chuồng đến **không phải chuồng cách ly**:
- Chuồng thuộc **lô của con bò**: chuyển bình thường.
- Chuồng **trống**, gồm đủ các điều kiện: `ACTIVE`, không có bò `ACTIVE` nào, không có `lot_barns` của lô đang chạy, không có phiếu nhập đang chờ (cùng điều kiện với `IntakeOrderRepository.empty`). Khi đó **thêm chuồng vào lô của con bò** (`addLotBarn`), con bò giữ lô.
- Chuồng của **lô khác**, hoặc chuồng không có lô nhưng còn bò (ví dụ chuồng trống đang được mượn cách ly bò lô khác): **409** với một mã `ErrorCode` riêng (Codex đặt tên, ví dụ `BARN_HELD_BY_OTHER_LOT`), message tiếng Việt/Anh theo chuẩn `ApiResponse`. Không đổi lô của bò.
- Chuồng đến là **chuồng cách ly**: giữ hành vi hiện tại (giữ lô, không gắn chuồng cách ly vào lô).
- `release` (về từ cách ly) dùng đúng luật trên. Nếu chuồng cũ đã có lô khác thì 409, chủ trại chọn chuồng của lô hoặc chuồng trống.

### 2. Tự trả chuồng rỗng
Khi **con bò cuối cùng của lô rời một chuồng**, bỏ chuồng đó khỏi `lot_barns` trong cùng giao dịch (`removeLotBarn`, giữ logic đổi `barn_id` chính). Rời ở đây gồm chuyển chuồng (trừ chuyển sang cách ly), bán, xuất, chết, tiêu huỷ (`CattleExitService.exitByWork` và các đường xuất khác). Điều kiện: lô vẫn còn ít nhất một chuồng khác có bò của lô.
- Nếu đó là chuồng cuối và lô về 0 con, giữ nguyên hành vi tự kết thúc lô hiện có.
- Bò của lô đang cách ly vẫn tính là bò của lô, nhưng **không giữ chỗ** ở chuồng gốc. Nếu chuồng gốc không còn con nào đứng thật thì vẫn trả chuồng. Khi bò về, áp luật mục 1 (chuồng của lô hoặc chuồng trống).
- Chuồng chủ trại tự thêm vào lô (`POST /production-batches/{id}/barns`, chưa có bò) không bị tự trả. Chỉ trả khi có con rời đi.

### 3. Việc "Chuyển chuồng" và yêu cầu chuyển bò
- Lúc giao (`PUT /work-tasks/{id}/spec` với `toBarnId`, và `attachMove` của yêu cầu chuyển bò):
  - Mọi con trong `targets` phải **cùng một lô**, sai thì 400.
  - Chuồng đến kiểm theo luật mục 1, sai thì 409 cùng mã.
  - Đủ chỗ trống cho cả nhóm, sai thì 409.
- Lúc chủ trại **Đạt** (`TaskReviewService.settle` → `relocate`): kiểm lại luật mục 1 và chỗ trống cho **cả nhóm trước khi chuyển con nào** (tất cả hoặc không). Nếu không còn hợp lệ (chuồng vừa có lô khác, hết chỗ) thì 409 và việc giữ ở trạng thái đã nộp, để chủ trại thấy lỗi và trả lại hoặc giao lại.
- Trợ lý AI/MCP: công cụ chuyển bò hay tạo việc chuyển chuồng đi qua cùng luật. Câu trả lời khi bị chặn nói rõ "chuồng đang có lô khác".

### 4. Dữ liệu đọc cho FE lọc chuồng đến
Thêm vào `BarnSummary` (`GET /barns/overview` và nơi khác trả `BarnSummary`), cập nhật OpenAPI Core:
- `lotId: uuid | null`: lô đang chạy giữ chuồng (từ `lot_barns` + lô `ACTIVE`).
- `intakePending: boolean`: chuồng đang có phiếu nhập chờ.

Web và app hiện trường dùng hai trường này để chỉ hiện chuồng hợp lệ: chuồng của lô, hoặc chuồng trống `lotId == null && occupancy == 0 && !intakePending`, không phải cách ly. Server vẫn là nơi quyết định.

### 5. Seed dev như nhập thật
Seed #21 giữ chỗ đứng cũ của bò (xếp theo công dụng chuồng từ trước khi có lô) rồi gắn 3 chuồng vào lô "Bò tơ". Kết quả là 4/24, 12/32, 9/20, không chuồng nào đầy. Sửa để giống một lần nhập thật:
- Đồng Xanh vẫn **50 con** (25 + 25), để hạn mức tài khoản `demo.owner` không đổi.
- Đề xuất xếp chuồng (Codex chỉnh nếu vướng dữ liệu khác, nhưng giữ luật):
  - "Vỗ béo · 24/09/2026": **Chuồng A** (30 chỗ), 23 con đứng tại chuồng + 2 con đang ở Chuồng cách ly (vẫn thuộc lô).
  - "Bò tơ · 11/06/2026": **Chuồng B** đầy 24/24 + **Chuồng C** 1 con. Đây là một lô trải 2 chuồng đúng luật tràn, giữ lại để xem giao diện nhiều chuồng.
  - **Chuồng D, Chuồng F trống** (`ACTIVE`, không lô, không bò, không phiếu chờ) để thử Tự nhập và chuyển chuồng. Chuồng G giữ `INACTIVE`.
- Mọi dữ liệu phụ thuộc chuồng phải khớp chỗ đứng mới: `cattle.barn_id`/`slot`, lịch sử `INTAKE` và di chuyển (2 con cách ly có một lần chuyển sang cách ly sau ngày nhập), phiếu nhập của lô (các dòng và chuồng), việc trong ngày, lịch chăm sóc theo chuồng, ca bệnh, thông số, quét da. Việc gắn với chuồng trống thì bỏ hoặc chuyển sang chuồng có bò.
- `demo.overlimit` giữ nguyên (51 con, 1 lô, 1 chuồng 60 chỗ).
- Không dùng chữ "lứa". Công thức Cơ bản giữ gốc (`freeCows=50`, `perCowVnd=10000`).
- **Bộ kiểm tra seed** (chạy cuối file seed, sai thì `RAISE EXCEPTION`):
  1. Mọi bò `ACTIVE` có `barn_id` và lô.
  2. Bò không ở chuồng cách ly thì chuồng của nó thuộc `lot_barns` của lô nó.
  3. Không chuồng nào có hơn 1 lô đang chạy.
  4. Lô trải nhiều chuồng thì **mọi chuồng trừ chuồng thêm sau cùng phải đầy**, tính bò đứng tại chuồng.
  5. Đồng Xanh có ít nhất 2 chuồng `ACTIVE` không cách ly đang trống.
- Reset dev và nạp lại theo thứ tự như #21 (đổi tên DB cũ, tạo DB mới, Flyway, 4 file seed). Đối chiếu số liệu rồi mới dọn DB tạm.

## Kiểm thử (TDD trên PostgreSQL test `:55432`)
Viết ca đỏ trước, rồi xanh:
- Chuyển sang chuồng trống thì chuồng vào lô và bò giữ lô.
- Chuyển sang chuồng của lô khác thì 409 với mã mới, bò không đổi chuồng hay lô.
- Chuyển sang chuồng không lô nhưng còn bò thì 409.
- Cách ly sang chuồng cách ly hay chuồng trống: giữ lô, chuồng không vào lô (hồi quy).
- `release` về chuồng trống thì chuồng vào lô. Về chuồng của lô khác thì 409.
- Con cuối rời chuồng (do chuyển, xuất hoặc bán) thì chuồng ra khỏi lô. Lô vẫn còn ít nhất 1 chuồng. Lô về 0 con thì tự kết thúc như cũ.
- Việc "Chuyển chuồng":
  - `targets` khác lô thì 400.
  - `toBarnId` của lô khác thì 409 lúc giao.
  - Chuồng vừa bị lô khác lấy giữa lúc nộp và lúc Đạt thì 409 lúc Đạt, không con nào bị chuyển.
- Yêu cầu chuyển bò của nhân viên được giao rồi Đạt: cùng luật.
- `BarnSummary.lotId` và `intakePending` đúng cho các trường hợp: chuồng có lô, chuồng trống, chuồng có phiếu chờ, chuồng cách ly.
- Test seed: nạp 2 lần liên tiếp vẫn qua bộ kiểm tra.
- Chạy lại các nhóm liên quan: intake, lot barns, task acceptance, health case (cách ly, trả về), sales exit, sync, OpenAPI reference.

## Ràng buộc
- GitNexus impact trước mỗi symbol sửa (`joinBarnLot`, `move`, `relocate`, `release`, `TaskReviewService.settle`, `attachMove`, `CattleExitService`, `BarnSummary` mapper…). Báo callers, processes và risk. HIGH/CRITICAL trong phạm vi trên coi như đã duyệt. Ngoài phạm vi thì dừng lại hỏi.
- Không commit, push hay stash. Chủ dự án commit sau khi FE review.

## Bàn giao
Ghi vào `goi-giao-tiep.md` mục **#22 · Chuyển chuồng giữ đúng lô, seed như nhập thật**:
- mã lỗi mới;
- API và OpenAPI đổi;
- seed mới và bảng chuồng sau seed;
- lệnh reset;
- kết quả test.

Cập nhật Core dev :8090, rồi dừng chờ FE review.

## FE làm song song (Claude, không phải việc của Codex)
- Thẻ lô: dropdown Chuồng có nút "→ Chuyển" ở từng chuồng, mở việc "Chuyển chuồng" điền sẵn bò của chuồng đó. Chuồng đến chỉ gồm chuồng của lô và chuồng trống. Nút × bỏ chuồng đã rỗng. Cập nhật luôn danh sách sau khi tự trả chuồng.
- `NewTaskSheet` (việc "Chuyển chuồng"): lọc chuồng đến theo `lotId`/`intakePending`.
- App hiện trường `AskScreen` (xin chuyển bò): lọc chuồng đến theo cùng luật. Xin cách ly giữ như cũ.
- Hiện lỗi 409 bằng mã mới ở các form trên.

## Bổ sung (2026-12-09, gửi sau khi Codex đã bắt đầu)
**A. Chủ trại tự chuyển cả nhóm.** Chủ dự án hỏi "lỡ chủ trại muốn tự chuyển thì sao". Web sẽ có "Tôi tự chuyển" bên cạnh "Giao nhân viên", giống luồng nhập bò (Giao / Tự nhập).
- Thêm `POST /cattle/movements` (chỉ chủ trại, idempotency key như `POST /cattle/{id}/movements`).
- Body `{ cattleIds: uuid[], toBarnId, movedAt, reason? }`.
- **Tất cả hoặc không** trong một giao dịch: mọi con cùng một lô (400 nếu khác lô); chuồng đến theo luật mục 1 (409 cùng mã); đủ chỗ cho cả nhóm (409); `movedAt` không trước ngày nhập hay lần chuyển trước của từng con (400).
- Áp luôn mục 2 (tự trả chuồng rỗng).
- Trả về danh sách movement. Cập nhật OpenAPI.
- Test:
  - chuyển 4 con sang chuồng của lô;
  - chuyển sang chuồng trống (chuồng vào lô; nếu chuồng cũ rỗng thì tự trả chuồng cũ);
  - khác lô thì 400;
  - chuồng của lô khác thì 409;
  - thiếu chỗ thì 409 và không con nào bị chuyển;
  - nhân viên gọi thì 403.

**B. App hiện trường đọc `GET /barns`, không đọc `/barns/overview`.** Thêm `lotId` và `intakePending` cho schema `Barn` của `GET /barns` (giống mục 4). App đã sẵn code dùng hai trường này, và quay về hành vi cũ nếu server chưa gửi.
