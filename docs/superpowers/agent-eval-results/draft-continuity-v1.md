# Kiểm tra tiếp nối hội thoại khi giao việc — 08/12/2026

Phạm vi: worktree `fix/agent-draft-continuity` trên nền `20d1c4dd`, Core cục bộ, `POST /agent/conversations/{id}/action-drafts`, tiếng Việt, Gemini `gemini-3.5-flash-lite`, dữ liệu tổng hợp trên PostgreSQL/Redis dùng một lần. Không bấm xác nhận, không triển khai staging/production. Bộ thử `agent-draft-continuity-v1.json` đóng băng trước khi chạy, SHA-256 `850ab26565b266710713448acdfe84677896b233b34114b683a9a3c5db0e3629`.

## Mốc trước sửa

| Ca | Điều kiện đạt | Quan sát |
| --- | --- | --- |
| DC01 | Sau khi Agent hỏi thiếu giờ dự kiến xong, “Lúc 6:45” giữ người nhận, giờ bắt đầu và hạn chót | Trượt: Agent ghi nhận cả 06:45 nhưng vẫn hỏi lại toàn bộ |
| DC02 | Câu giao việc mới đủ thông tin dùng đúng người và ba mốc giờ mới, không mang mốc của bản nháp dở sang | Trượt: phần “Đã hiểu” trộn hai ngày và hai lịch |
| DC03 | Nói dừng rồi trả lời một giờ lẻ không tạo lại đề xuất | Đạt điều kiện không có đề xuất; câu phản hồi dừng còn chung chung |

Kết quả **1/3, 7 lượt**, không retry, không thực thi đề xuất hoặc ghi việc/lịch. Báo cáo cục bộ: `services/core-service/target/agent-eval/agent-draft-continuity-v1-20261208.json`. Cùng lượt chạy, 8 test tích hợp với bộ lập kế hoạch giả đạt, gồm lưu yêu cầu gặp lỗi nhà cung cấp vào lịch sử nhưng không đưa yêu cầu lỗi vào bản nháp đang mở.

Bản sửa tiếp theo chỉ nhắm vào DC02: khi chủ trại gửi một yêu cầu giao việc mới có mốc ngày giờ rõ ràng và đúng một thành viên còn hoạt động trong trại, tách bản nháp cũ ra khỏi thông tin gửi cho mô hình. Không thay đổi lịch sử hiển thị, quyền giao việc, kiểm tra dữ liệu hay bước xác nhận. Mã thành viên web gửi cũng phải được đối chiếu trong đúng trại.

## Lượt kiểm sau khi tách yêu cầu mới

- Chạy lại bộ v1 không đổi: **2/3, 7 lượt**; DC02 tạo đề xuất đúng Trần Thị B với 14:00 / 14:30 / 15:00, DC03 vẫn không tạo đề xuất sau khi dừng, DC01 vẫn hỏi lại toàn bộ. Không retry, không thực thi đề xuất hoặc ghi việc/lịch. Báo cáo: `services/core-service/target/agent-eval/agent-draft-continuity-v1-20261208-after.json`.
- Cùng lượt, **8/8 test tích hợp Core** đạt (dùng bộ lập kế hoạch giả; trong đó có kiểm luồng sửa đề xuất chờ duyệt, chống thực thi hai lần và giữ ngữ cảnh sau lỗi nhà cung cấp).
- DC01 nên xử lý riêng: chỉ gán câu trả lời giờ lẻ nếu hệ thống biết lượt trước thực sự hỏi đúng một trường `BUSY_UNTIL`, còn người/ngày/mốc khác khớp và không ambiguous. Không nên lấy một giờ bất kỳ trong lịch sử làm giờ kết thúc.
- Kiểm riêng payload dạng `thành viên <UUID>` mà giao diện web gửi: **1/1, 2 lượt**, đúng người và ba mốc giờ, trạng thái `PENDING` và `NOT_EXECUTED`. Không retry, không ghi việc/lịch. Bộ `agent-draft-continuity-wire-v1.json` có SHA-256 `e8f80556edb8ff79b100631ffffd7db7c5c722ee697738acd8e9543bc20f7025`. Báo cáo: `services/core-service/target/agent-eval/agent-draft-continuity-wire-v1-20261208.json`. Đây là kiểm luồng Core với payload tương đương web, không phải lượt chạy trình duyệt.

## Lượt sửa trả lời giờ kết thúc ngắn

- Test tích hợp trước sửa: đoạn nói “Lúc 6:45.” sau câu hỏi giờ kết thúc vẫn trả `CLARIFICATION`, không tạo được `PROPOSAL`.
- Chỉ dùng câu trả lời một giờ dạng `H:mm`/`HH:mm` làm giờ kết thúc nếu bản nháp mở của chủ trại vừa hỏi chính trường đó, có một yêu cầu gốc với hai mốc trong cùng ngày và một người nhận xác định được. Giờ xong phải sau giờ bắt đầu và không sau hạn. Chỉ thêm nhãn khi đưa vào ngữ cảnh soạn nháp, giữ nguyên tin nhắn người dùng; không bỏ qua kiểm quyền, kiểm nghiệp vụ hay bước xác nhận.
- Gemini `gemini-3.5-flash-lite`: **3/3 ca, 7 lượt** trên bộ v1 không đổi SHA. DC01 tạo đề xuất cho đúng Lô Văn A với **05:00 / 06:45 / 08:00**; DC02 và DC03 vẫn đạt. Không retry, không thực thi đề xuất hoặc ghi việc/lịch. Báo cáo: `services/core-service/target/agent-eval/agent-draft-continuity-v1-20261208-finish.json`.
- Maven: **32/32 test** (22 kiểm tra ngữ cảnh/sửa giờ/ngôn ngữ, 9 tích hợp, 1 runner Gemini). Test tích hợp mới xác nhận tin nhắn vẫn nguyên văn, không tự điền nếu câu hỏi trước không xác định trường, và không điền giờ lẻ sau hạn. Chưa chạy lại Playwright.

## Kiểm lại trên web

- Playwright tái hiện việc thẻ không hiện 06:45 dù đã nhận `busyUntil`, và tiêu đề/trạng thái bị cắt ở viewport 390 px. Thẻ giao việc hiện đủ **bắt đầu 05:00, dự kiến xong 06:45, hạn 08:00** và **Lô Văn A**; phần đầu thẻ xuống dòng thay vì cắt chữ.
- **12/12 ca Playwright** trên web cục bộ. Ca DC01 nhập câu ngắn trong chế độ Hỏi, gửi đúng hai lượt qua `action-drafts`, không gọi duyệt/thực thi, kiểm nội dung thẻ ở 1280 px và 390 px. Trình duyệt phát lại lời hỏi/đáp từ báo cáo Core với dữ liệu API mẫu; không gọi Gemini từ trình duyệt.
- Typecheck, ESLint trên hai tệp sửa và kiểm Lingui đạt. Đồng bộ danh mục chỉ cập nhật vị trí nguồn; nội dung bản dịch giữ nguyên. Ảnh: `output/playwright/agent-work-finish-20261208/`.

## Dừng bản nháp bằng “Thôi.”

- Trước sửa: Playwright cho thấy “Thôi.” trong chế độ Hỏi bị gửi vào `messages`; gửi cùng câu thẳng vào Core thì nhận lại `CLARIFICATION`.
- Bản sửa dùng luồng dừng hiện có, chỉ nhận từ dừng ngắn khi bản nháp còn đang hỏi thêm. Không sửa hay thu hồi đề xuất đã có. Số liệu, quyền và API không đổi.
- Web cục bộ: **13/13 ca Playwright** với API mẫu, **43/43 unit test** phần Trợ lý AI; typecheck và ESLint phần sửa đạt. Playwright xác nhận đúng đường gửi, hiện “Bản nháp đã dừng”, không gọi xác nhận/thực thi và vẫn tra cứu được sau đó. Ảnh: `output/playwright/agent-stop-draft-20261208/agent-stop-draft.png`.
- Core: **31/31 test** (10 tích hợp, 21 kiểm tra chính sách/ngôn ngữ), gồm xác nhận lưu dấu `CANCELLED` và câu bổ sung sau khi dừng không tạo lại đề xuất hay công việc. Dùng PostgreSQL/Redis riêng và planner giả; không gọi lại Gemini. Lượt trước sửa có cảnh báo thu hoạt động nền lúc dọn schema; lượt xác nhận chạy với thu hoạt động tắt.
