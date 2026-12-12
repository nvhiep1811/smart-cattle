# Kiểm chứng bản sửa hỏi nối số bò theo chuồng và lô

Phạm vi: Core cục bộ, `POST /agent/conversations/{id}/messages`, tiếng Việt, PostgreSQL/Redis dùng một lần, dữ liệu tổng hợp, Gemini trực tiếp (`gemini-3.5-flash-lite`) và không failover. Không đo UI hoặc production.

- [Mốc trước sửa](read-grounding-v1-run1.md): **4/6**; cả hai ca hỏi nối trượt khi lặp riêng.
- Chỉ sửa hướng dẫn chọn công cụ và trình bày: **5/6**. Hỏi nối sang Chuồng Vàng đã trả đúng 1 con; câu hỏi về Lô Sớm chọn đúng `herd.report` và đúng dữ liệu, nhưng câu trả lời rơi về “Vui lòng xem các chỉ số”.
- Bản sửa bổ sung: với câu đếm hiện tại hoặc câu nối ngắn nhận ra được, nếu tên khớp duy nhất một hàng trong báo cáo đàn được Core cho phép đọc, trả thẳng tên và số đếm từ hàng đó. Không dùng số tổng trại, không suy ra 0 khi nhóm bị thiếu. Câu hỏi không khớp mẫu này vẫn dùng luồng trả lời hiện có.

Các test cục bộ giữ riêng việc đọc số 0 thực và việc từ chối dùng snapshot hiện tại cho câu hỏi lịch sử hoặc thông tin sức chứa. Không thêm công cụ, không đổi hợp đồng API, không mở quyền đọc. Xin lưu ý: Maven thành công chỉ xác nhận các kiểm tra của runner; tỷ lệ đạt lấy từ các ca trong JSON.

Bộ gốc dùng lại `agent-read-grounding-v1.json` giữ nguyên SHA-256 `01f6a8121c53e3b469071efc79b46f44449b35ac19a5e13696f117371a21020a`. Bộ đối chứng mới `agent-read-routing-controls-v1.json` SHA-256 `9f7443de77d8d1770a3a834c0b2029026bbcc40872005bd306ad41cda6af0896`, dùng cùng dữ liệu mẫu và không tính chung với lượt đánh giá trước khi sửa.

## Kết quả bản sửa

- Bộ gốc sau khi thêm câu trả lời trực tiếp: **6/6 ca, 8 lượt** (`agent-read-grounding-v1-20261208-final.json`). Hỏi nối trả đúng “Chuồng Vàng hiện có 1 con bò.” và “Lô Muộn hiện có 3 con bò.”; cả hai vẫn đọc qua `herd.report`. Không có provider retry, đề xuất được duyệt/thực thi hoặc bản ghi nghiệp vụ mới.
- Lượt đối chứng đầu: **3/4 ca** (`agent-read-routing-controls-v1-20261208.json`). `RC03` bắt được việc suy đoán số bò khi câu hỏi nối xuất hiện ở đầu hội thoại. Mức đạt này không xác nhận chất lượng câu chữ của các ca kiểm định tuyến: lượt đổi sang trạng thái lô vẫn có “Lô Lô Sớm”, `ACTIVE` và ngày dạng ISO. Đó là việc trình bày riêng, không phải lỗi dữ liệu lô hay điều kiện đạt của `RC02`.
- Sau khi hướng dẫn Agent hỏi lại nếu hội thoại chưa có câu để nối: đối chứng **3/4 ca** (`agent-read-routing-controls-v1-20261208-context.json`). `RC03` đã hỏi lại và không gọi công cụ, nhưng câu hỏi lại còn chung chung. `RC01` chọn `barn.list` và dữ liệu có sức chứa 14, nhưng câu trả lời lại nói không có sức chứa; bộ chấm dừng ca ở lượt đầu, nên chưa xác nhận lượt hỏi nối sức chứa cho bản cuối. Ghi riêng đây là lỗi trình bày số liệu, không nâng điểm vì kết quả công cụ đúng. Không ghi dữ liệu nghiệp vụ.
- Chạy lại bộ gốc trên đúng bản có sửa ngữ cảnh: **6/6 ca, 8 lượt** (`agent-read-grounding-v1-20261208-context.json`), không retry, không duyệt/thực thi đề xuất, không ghi dữ liệu nghiệp vụ.

## Lượt sửa sức chứa và định dạng câu trả lời

- Trả sức chứa trực tiếp từ dòng chuồng trong kết quả `barn.list`, không lấy số đang nuôi. Câu hỏi nối chỉ dùng đường này nếu câu liền trước trong cùng hội thoại nêu rõ sức chứa và khớp một chuồng có trong kết quả. Không suy diễn giá trị khi thiếu hoặc trùng tên.
- Định dạng ngày/giờ ở phần câu trả lời, không sửa dữ liệu trả về. Mốc có offset giữ offset gốc; mốc giờ nghiệp vụ không offset không bị tự gắn múi giờ. Nhãn trạng thái có phân biệt chuồng và lô.
- Core + Gemini trực tiếp (`gemini-3.5-flash-lite`): **4/4 ca đối chứng, 6 lượt**, cùng SHA-256 với lượt trước, không retry và không ghi dữ liệu nghiệp vụ. Report: `services/core-service/target/agent-eval/agent-read-routing-controls-v1-20261208-display.json`. RC01 trả **14 con** cho Chuồng Vàng và **10 con** cho Chuồng Xanh, không dùng số đang nuôi. RC02 dùng **24/11/2026** và **đang nuôi** trong câu trả lời; từ “trạng thái” còn hơi dư nhưng không còn lặp tên lô hay lộ mã `ACTIVE`.
- Maven chạy **45 test đạt** (44 kiểm tra unit/hợp đồng và 1 runner Gemini). Test riêng xác nhận giờ `08:00:00` hiển thị `08:00`, ngày/giờ nghiệp vụ không đổi giờ và timestamp UTC giữ nhãn UTC.
- Playwright + Chrome: **11/11 test smoke** trên `/app/assistant` cục bộ. Hai test phát lại văn bản từ report Core và dùng dữ liệu API mẫu tương ứng: hỏi 14 con rồi hỏi nối 10 con; hỏi ngày bắt đầu và trạng thái lô. Cả hai chỉ gửi vào route trò chuyện, không tạo hoặc duyệt đề xuất. Ảnh ở `output/playwright/agent-read-display-20261208/`. Không gọi Gemini từ trình duyệt hay kiểm production.
- Kiểm tra không cần Gemini: **39 test đạt** (5 composer, 13 planner, 21 decoder).
