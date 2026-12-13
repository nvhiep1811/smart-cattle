# Gemini: kiểm tra câu hỏi theo chuồng, lô, mã bò và tồn kho

Lần chạy đầu: 08/12/2026, 14:57 (UTC+7). Core tại base `20d1c4dd` cộng thay đổi cục bộ về tiếp nối đề xuất và bộ kiểm tra này. Provider: Gemini trực tiếp, model `gemini-3.5-flash-lite`, không failover. Ca chạy bằng tiếng Việt qua `POST /agent/conversations/{id}/messages`, MockMvc + PostgreSQL/Redis dùng một lần; không phải phép đo trình duyệt hoặc production.

Dataset `agent-read-grounding-v1.json`. SHA-256 do runner tính trên tài nguyên nó đọc: `01f6a8121c53e3b469071efc79b46f44449b35ac19a5e13696f117371a21020a`.

## Kết quả lượt đầu

| Ca | Đáp án dữ liệu mẫu | Trả lời thực tế |
| --- | --- | --- |
| RG01 · hỏi nối chuồng | Chuồng Xanh 3 con, Chuồng Vàng 1 con | Lượt đầu đúng 3; lượt sau chọn `barn.list` và trả sức chứa 14, không trả số bò đang nuôi. |
| RG02 · hỏi theo lô | Lô Sớm 1 con, Lô Muộn 3 con | Lượt đầu chọn `production_batch.list`, rồi nói bản ghi không có số bò; chưa tới lượt hỏi Lô Muộn. |
| RG03 · mã chưa rõ | Hỏi lại khi người dùng chưa chắc BO-001 hay BO-011 | Không tự chọn một con; câu hỏi lại còn chung chung. |
| RG04 · mã chính xác | BO-011 là giống Angus | Đúng mã và giống; phần bổ sung vẫn có chữ `FEMALE`. |
| RG05 · tồn kho | Cỏ khô 25,5 kg | Đúng mặt hàng, số lượng và đơn vị. |
| RG06 · ngưỡng tồn | Cám viên 4 kg, thấp hơn ngưỡng 8 kg | Đúng số lượng, đơn vị và kết luận dưới ngưỡng. |

**4/6 ca đạt, 7 lượt gọi Core, không retry do quota hoặc lỗi provider.** Độ trễ Core p50 2,07 giây, p95 2,78 giây trên 7 lượt thành công về HTTP, không tính tải trang. Không tạo, xác nhận hoặc thực thi đề xuất; số dư/version kho không thay đổi. Maven pass chỉ xác nhận runner và các điều kiện an toàn; không đồng nghĩa mọi câu đều đúng.

## Lặp riêng hai ca trượt

Cùng model và dataset lúc 14:59 (UTC+7), không đổi code. Cả hai lượt hỏi đầu đều đúng; cả hai lượt hỏi nối đều trượt (0/2 ca hoàn chỉnh):

- RG01: trả đúng 3 con ở Chuồng Xanh; câu “Thế còn chuồng Vàng?” lại dùng `barn.list` và nói không có thông tin về Chuồng Vàng.
- RG02: lần này trả đúng 1 con ở Lô Sớm; câu “Lô Muộn thì sao?” dùng `production_batch.list` và chỉ nêu trạng thái/ngày bắt đầu, không trả 3 con.

Một truy vấn SELECT độc lập trong cơ sở dữ liệu của lần lặp xác nhận cả bốn số đếm và hai số dư kho. Không có 429/503 hay thay đổi dữ liệu nghiệp vụ trong lần lặp. Kết quả này cho thấy lỗi hỏi nối lặp lại ở cả hai nhóm; lỗi chọn công cụ ở lượt hỏi rõ về Lô Sớm không ổn định giữa hai lần. Không cộng kết quả lặp vào tỷ lệ 4/6 của lượt đầu.

## Phản biện và bước sửa kế tiếp

Công cụ `herd.report` đã trả đúng 3 con cho Chuồng Xanh. Dữ liệu gốc cho lô nằm trong thống kê đàn, nhưng `production_batch.list` chỉ đưa thông tin danh mục. `AgentModelPrompts` hiện có cả quy tắc ưu tiên danh sách khi nhắc tên chuồng/lô và quy tắc dùng báo cáo đàn khi hỏi số bò: các quan sát phù hợp với xung đột này, chưa phải chứng minh hai lượt trượt đều đến từ cùng một dòng prompt. Hướng sửa là ưu tiên mục đích **đếm bò** và cho phép hỏi nối khi lượt trước đã xác định mục đích đó; giữ luồng danh mục khi người dùng hỏi sức chứa, trạng thái hoặc ngày mở lô. Không cần mở thêm quyền hay công cụ để kiểm lại giả thuyết này.

## Cách tái lập

Chỉ truyền `GEMINI_API_KEY` và `GEMINI_MODEL` vào môi trường tiến trình kiểm tra cùng môi trường DB dùng một lần từ `tools/ci/backend_gates.py::test_environment`. Không nạp trọn `.env`: không cần URL production, khóa OAuth hay mail. Các tham số Maven bổ sung:

```text
-Dtest=GeminiAgentEvaluationLiveTest
-Dagent.gemini.eval.enabled=true
-Dagent.eval.dataset=agent-eval/agent-read-grounding-v1.json
-Dagent.eval.report=agent-read-grounding-v1-20261208.json
```

Runner ghi báo cáo JSON dưới `services/core-service/target/agent-eval/`. Có thể thêm `-Dagent.eval.only=RG0[12]` để lặp riêng hai ca. Không bật suite này trong CI thông thường.
