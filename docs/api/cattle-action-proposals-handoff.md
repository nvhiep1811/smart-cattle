# Ghi cân / điều chuyển bò qua Agent và MCP

Phạm vi nghiệp vụ nhóm B, 17/10/2026. Hai thao tác mới chỉ tạo đề xuất SELF; không mở rộng Worker → Owner delegation. Các số liệu/hash B bên dưới là checkpoint lịch sử; nhóm D đã có [gate BE/artifact cuối ngày 18/10](mcp-session-apps-handoff.md#gate-cuối-nhóm-d--18102026). Không phải quyền triển khai production.

| Thao tác | Internal Agent | MCP | Quyền hiện tại |
| --- | --- | --- | --- |
| Ghi nhận cân thực tế | `growth_record.create` | `growth_record.propose_create` | Owner hoặc Worker cùng trại |
| Điều chuyển bò | `cattle_movement.create` | `cattle_movement.propose_create` | Owner cùng trại |

## Input và luồng

MCP dùng envelope hiện có: `idempotencyKey` UUID, `approvalMode` bỏ trống hoặc `SELF`, `arguments` như dưới. `OWNER` bị từ chối. Không nhận farm/user/role, `fromBarnId`, `cattleCode`, `movementCount` hoặc `executionBasis` từ client.

```json
{"cattleId":"00000000-0000-0000-0000-000000000001","measuredAt":"2026-02-03T08:00:00","weightKg":234.567,"note":"Đã cân bằng cân trại"}
```

```json
{"cattleId":"00000000-0000-0000-0000-000000000001","toBarnId":"00000000-0000-0000-0000-000000000002","movedAt":"2026-02-03T08:00:00","reason":"Phân đàn"}
```

UUID ví dụ không phải dữ liệu sẵn có. Thời gian là giờ nghiệp vụ địa phương, không `Z`/offset; quá khứ hoặc hiện tại, không trước ngày nhập trại. Điều chuyển không trước lần chuyển cuối. Khối lượng phải là JSON number dương, tối đa 9 chữ số nguyên và 3 chữ số thập phân; không nhận chuỗi số/NaN/Infinity. Ghi chú tùy chọn ≤1000 ký tự; lý do điều chuyển bắt buộc ≤1000 ký tự.

Agent cần người dùng nêu rõ bò, thời điểm tuyệt đối, khối lượng kèm kg hoặc chuồng đích/lý do; không tự suy đoán dữ liệu quan sát. Agent trả proposal → người dùng xác nhận → thực thi qua API hiện có. MCP trả locator/status đã lọc → mở Secure Approval Link → người khởi tạo đăng nhập SmartCattle và POST với CSRF. GET/preview/confirm không ghi cân hoặc điều chuyển; không có MCP approve/execute tool. MCP không gọi LLM hoặc trừ quota inference; Agent giữ admission/quota hiện tại.

## Preview và kiểm tra lại

- Máy chủ chụp basis dưới khóa farm, lưu riêng `agent_action_proposals.execution_basis`, không nhập vào payload/hash và không cho sửa. Proposal cũ giữ nguyên payload/fingerprint, basis NULL.
- Ghi cân hiện bò/mã bò, thời điểm, khối lượng, ghi chú. ADG vẫn do nghiệp vụ tính khi đọc, không đóng băng vào preview.
- Điều chuyển hiện bò/mã bò, chuồng trước → chuồng đích, thời điểm và lý do. Basis giữ số bản ghi chuyển để nhận ra cả A→B→A với cùng timestamp. Không tự cập nhật basis cũ khi mở lại preview hoặc xác nhận.
- Quyền/actor/farm/grant/client/TTL hiện tại và trạng thái bò được kiểm lại. Chuồng đích phải cùng trại, hoạt động và còn chỗ; điều kiện được kiểm dưới cùng khóa với lệnh domain.
- Basis cũ trả conflict, không thực thi; người dùng cần tạo và xem lại proposal mới. Grant mới không hồi sinh proposal thuộc grant cũ.
- Thực thi dùng `CattleService` và command key `agent-proposal:<proposalId>`, giữ receipt/audit/Sync trong transaction. Gửi lại cùng quyết định hoặc mất ACK không tạo tác động lần hai. Lỗi domain/audit rollback; proposal đã xác nhận có thể thử lại trong TTL gốc. Replay không kéo dài TTL. Không xóa hay ghi đè bản ghi cũ.

## Triển khai và rollback

V110 additive, không sửa V61/V107–V109, không backfill. Chỉ áp dụng migration qua quy trình operator; test dùng schema riêng. Trước khi cho phép hai lệnh mới, phải đưa toàn bộ instance có thể đọc proposal lên bản hỗ trợ V110; không chạy hỗn hợp binary cũ/mới khi bắt đầu tạo các lệnh mới.

Rollback an toàn trước tiên tắt creation/approval qua kill switch hiện có, không xóa proposal hoặc history. Khi đã có proposal mới (kể cả terminal), binary cũ không hiểu kiểu lệnh/basis: **không đơn thuần hạ binary**. Giữ reader tương thích và roll forward, hoặc chuẩn bị bản tương thích chỉ đọc rồi drain lệnh đang chờ. Không có tự động down-migration/xóa dữ liệu để hợp thức hóa rollback.

## Bằng chứng

Hồi quy liên quan nhóm B: **550/550 thực thi đạt, 0 lỗi/skip**, runner `extensions-b-affected`, kết thúc 17/10/2026 21:46 +07:00 (11:55). Bao gồm internal Agent (47 ca), official HTTPS SDK/delegation (17 ca), browser approval (41 ca), nâng V109 → V110, quyền/CSRF/thu hồi grant, decimal chính xác, replay/mất ACK, A→B→A, cạnh tranh quyết định và rollback domain/audit. BYOK/Hybrid, quota, các read tools và tám write tools cũ cùng nằm trong lựa chọn hồi quy này.

Ca bổ sung `twoMovementApprovalsCannotOverfillTheLastDestinationPlace` đạt **1/1**, runner `extensions-cattle-capacity`, kết thúc 18/10/2026 10:27 +07:00. Hai đề xuất cho hai con bò cùng nhắm chuồng còn một chỗ: một yêu cầu 303, một yêu cầu 409; chỉ một movement, receipt, audit, Sync và sự kiện EXEC_OK. Ca này được thêm sau lần compile của 550 ca nên được báo riêng. Kiểm tra kiến trúc **10/10** và runner safety **23/23** cũng đạt ngày 18/10.

Review độc lập theo hai lát cắt read/write không còn finding actionable sau sửa và hồi quy; không phải review cuối toàn roadmap. Các lượt unit/read cũ có giao nhau, không cộng tổng. Đây chưa phải bare full Core, kiểm chứng chạy JAR mới, nhóm C/D hoặc nghiệm thu FE/provider/production. Ledger: `.superpowers/sdd/2026-10-17-ai-mcp-extension-completion-roadmap/progress.md`.

Build `extensions-b-package` với `-DskipTests package` đạt ngày 18/10 (2:24); không tính là một lần chạy test mới. Core JAR SHA256: `1b851c27284aeae32f04d4b8fa2ceb30708b056296e3623c5baa9a251f699805`. Chưa chạy startup artifact này. Shade có cảnh báo trùng MANIFEST/LICENSE/NOTICE/DEPENDENCIES ở artifact attachment-validator; không phải lỗi test hoặc bằng chứng xung đột class runtime.
