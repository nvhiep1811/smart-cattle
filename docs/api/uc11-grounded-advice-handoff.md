# UC11 — Tư vấn dựa trên dữ liệu và tra cứu danh mục

Lát cắt bổ sung cho hội thoại hiện có; không mở thêm write tool.
Follow-up 06/10 mở FCR READ/grounded ADVICE cho worker theo [bàn giao tác nghiệp](worker-profile-fcr-handoff.md), không mở export/finance/confirmation.
Giữ JWT, `X-Farm-Id` và `Idempotency-Key` của [contract Agent](phase3a-agent-contract.md).
Contract chi tiết: [OpenAPI](openapi-agent-v1.yaml). Không có migration riêng cho tư vấn.

## FE cần xử lý

`POST /api/v1/agent/conversations/{id}/messages` giữ payload `{ "content": "..." }`.
Gửi `Accept-Language: vi` hoặc `en`; ngôn ngữ khác được chuẩn hóa về `vi`.
Nếu bỏ header, locale mặc định do ứng dụng/MVC chọn; FE nên gửi header rõ ràng.

ADVICE mới vẫn có `kind=ADVICE`, `toolName=null` và `content` dùng được cho FE cũ.
`data` có `generation`, `contextStatus`, `contextTool`, `locale`, `groundedAt`,
`facts`, `truncated`, `limitations`; nguồn nằm trong `sources` của message.

| Giá trị | Cách hiển thị |
| --- | --- |
| GENERATED | Lời giải thích được sinh; giữ cảnh báo tham khảo trong content. |
| FALLBACK | Chưa sinh được lời giải thích an toàn; chỉ có tóm tắt dữ liệu/cảnh báo do server tạo. |
| GENERAL | Không đọc dữ liệu trang trại; không có facts/sources/thời điểm grounding. |
| RECORDED | Snapshot từ một read tool đã kiểm quyền; không phải toàn bộ dữ liệu trang trại. |
| NO_DATA | Không có fact trong phạm vi tra cứu có giới hạn; không suy ra trang trại không có dữ liệu. |

ADVICE cũ có `data=null` vẫn đọc được, không gán nhãn GENERATED hay backfill.
Không dùng nội dung sinh làm số liệu: hiển thị giá trị đã ghi nhận từ `facts`.
`truncated=true` báo chỉ dùng một phần dữ liệu; `groundedAt` là thời điểm snapshot,
không tự cập nhật khi hồ sơ được chỉnh sửa sau đó.

## Quyền, quota và lỗi

- Thêm `barn.list/get`, `production_batch.list/get`; không đưa description/note của danh mục vào grounding.
- Tư vấn ngữ cảnh gọi đúng một read adapter hiện có, trang đầu tối đa 10 hàng.
  Giữ quyền riêng của từng nghiệp vụ: lịch/công việc theo phân công, bản ghi thực tế theo quyền đọc hiện hành,
  chi phí theo creator/current-task, thông báo đúng người nhận; báo cáo/tài chính/bán hàng owner-only,
  ngoại trừ FCR tác nghiệp dành cho owner/worker. Khi owner xuống worker, snapshot FCR vẫn được phép,
  snapshot finance không được; revoke/disabled vẫn chặn save/replay/history.
- Không gửi raw DTO, nguồn UUID, khóa lưu trữ hay văn bản nghiệp vụ tự do cho generator.
  Tối đa 30 fact, 10 nguồn, 12 KiB grounding UTF-8; response provider 64 KiB, mỗi call 10 giây.
- Một ADVICE có tối đa planner + generator, nhưng chỉ một admission/dispatch và một đơn vị Agent.
  Fallback đã lưu được cũng tính một lượt; timeout/429/circuit/schema lỗi ở generator không tự retry.
- Retry đúng key và payload gốc; replay trả đúng message đã lưu, không gọi provider hay tính lại quota.
  Cùng key khác payload trả 409; cùng key đang chạy trả pending/409.
- Kiểm lại actor và nguồn hiện tại trước generator, trong giao dịch lưu, trên replay và GET lịch sử.
  Quyền/nguồn không còn hợp lệ trả 403, không trả fact cũ hoặc âm thầm bỏ message khỏi lịch sử.
  Kiểm theo ID đã lưu, không yêu cầu nguồn vẫn ở trang đầu.
  GET lịch sử giữ chung transaction kiểm quyền cho mọi ADVICE mới, không thả khóa giữa các message.
- Lỗi planner, not-found, DB, quyền, quota hay deadline không chuyển thành 201 fallback.
  Kết quả chưa rõ sau dispatch được giữ để đối soát; không đổi key để gọi lại provider.
- Không giữ transaction/khóa farm trong lúc gọi Gemini. Lưu exchange và hoàn tất quota cùng transaction.

## Giới hạn thú y

Mọi câu trả lời đều là tham khảo, không phải chẩn đoán hay kê thuốc.
HEALTHY không bảo đảm bò khỏe; confidence không phải xác suất lâm sàng.
NEEDS_REVIEW và NOT_ASSESSED cùng lý do đánh giá được giữ trong dữ liệu/cảnh báo.
Validator số liệu, placeholder và cụm từ nguy hiểm chỉ là defense-in-depth:
không chứng minh mọi suy luận của LLM đúng. Người dùng vẫn cần đối chiếu và hỏi thú y.

## Kiểm chứng

Checkpoint liên quan trước review: **25 suite / 186 test, 0 failure/error/skip, exit 0**
(`task3-linked-final-green.log`). Bao gồm 14 ca DB/orchestration mới, local HTTP,
429/circuit, body stall, declared/streamed oversize, UTF-8 và canary riêng tư;
nguồn bị thu hồi, đổi role/phân công, nguồn chuyển trang, SQL grant fence,
NO_DISPATCH/UNKNOWN, mất acknowledgement sau commit và replay không tính lại quota.
Test parse OpenAPI Agent/Core và local refs đạt; không gọi Gemini thật.
Evidence mới được ghi trong ledger `2026-10-05-uc11-grounded-advice-catalog-implementation`.

Review cuối đã hoàn tất; hai góp ý có test RED tái hiện rồi GREEN trên bản sửa.
Checkpoint sau review: **7 suite / 32 test, 0 failure/error/skip, exit 0**
(`task3-final-focused.log`), gồm test race xuyên nhiều snapshot, các test legacy/danh mục
và decoder/renderer/generator/OpenAPI. Lượt full đầu đã dừng khi phát hiện hai regression;
đây không phải full PASS. Giữ log `task3-full-core.log` để truy vết.

Hồi quy toàn Core trên bản sửa cuối: **338 suite / 2.229 test: 2.206 PASS,
23 opt-in skip, 0 failure/error; exit 0** (`task3-full-final.log`).
Package sau hồi quy đạt (`task3-package-final.log`, exit 0).
Các skip thuộc provider/smoke/workload, gateway/scanner/storage thật,
validator artifact, demo seed và retention benchmark; không tính chúng là đã nghiệm thu.
Mô tả OpenAPI đã phân biệt planner lỗi với generator fallback, header locale và ADVICE mới/cũ;
schema có ví dụ RECORDED, GENERAL và NO_DATA để FE tham chiếu.
Contract cuối đạt riêng **3 test, exit 0** (`task3-contract-final.log`), gồm parse/local refs,
bounds/legacy-null và ví dụ typed; chỉ YAML/test/tài liệu thay đổi sau full/package, runtime giữ nguyên.

Còn nghiệm thu FE/mobile và provider thật opt-in cho lát cắt tư vấn mới.
Không coi passing sandbox fixtures là nghiệm thu production, toàn bộ 41 UC hay UI.
