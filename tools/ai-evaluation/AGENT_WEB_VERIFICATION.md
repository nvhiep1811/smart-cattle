# Kiểm thử Trợ lý AI trên web

## Chạy lại kiểm thử cục bộ

Dùng phiên bản Node trong `.node-version` và pnpm trong `package.json`. Mở hai terminal tại thư mục gốc:

```powershell
pnpm --filter web-admin... install --frozen-lockfile
$env:VITE_API_URL = '/api/v1'
pnpm --filter web-admin exec vite --host 127.0.0.1 --port 4188 --strictPort
```

```powershell
python -m pip install playwright==1.64.1
python tools/ai-evaluation/agent_web_smoke.py --channel chrome --evidence output/playwright/agent-web-smoke
```

Nếu không có Chrome: chạy `python -m playwright install chromium` rồi bỏ `--channel chrome`. Dừng Vite bằng Ctrl+C khi xong. Không cần tài khoản, khóa AI hay kết nối staging/prod.

Để dùng câu trả lời đã đo trên Core thay cho văn mẫu ở hai ca sức chứa và thông tin lô, thêm
`--read-report services/core-service/target/agent-eval/agent-read-routing-controls-v1-20261208-display.json`.
Trình duyệt phát lại phần văn bản của báo cáo cùng dữ liệu API mẫu; đây không phải lượt gọi Gemini từ trình duyệt.

Để phát lại câu hỏi bổ sung và câu trả lời đề xuất trong ca giao việc DC01, thêm
`--draft-report services/core-service/target/agent-eval/agent-draft-continuity-v1-20261208-finish.json`.
Ca này kiểm rằng nhập “Lúc 6:45” ngay trong chế độ Hỏi vẫn gửi đúng đường soạn đề xuất, không lặp lại cả yêu cầu.
Thẻ phải hiện đủ giờ bắt đầu, giờ dự kiến xong, hạn và người làm; chưa bấm xác nhận thì không gọi API duyệt/thực thi.
Dữ liệu thẻ là fixture; báo cáo Core chỉ cung cấp lời hỏi và lời đáp.

Ca dừng bản nháp kiểm rằng “Thôi.” trong chế độ Hỏi đi vào luồng bản nháp khi Agent đang hỏi bổ sung, hiển thị “Bản nháp đã dừng”, không xác nhận hay thực thi đề xuất, và câu hỏi tra cứu sau đó vẫn đi đúng luồng đọc.

Workflow `frontend-ci.yml` chạy cùng bộ browser test trên bản build, cùng các unit test của Agent. Bộ smoke hiện có: đếm đàn, danh sách việc, lịch trống, FCR thiếu dữ liệu, lỗi quyền, thử lại sau 503, giữ câu đang nhập riêng theo hội thoại, xác nhận rồi tạo, và đề xuất hết hạn. Không nên tăng số ca chỉ bằng cách lặp lại cùng một đáp án giả.

## Bằng chứng cần giữ riêng

| Lớp | Xác nhận được | Không xác nhận được |
| --- | --- | --- |
| Playwright trên trang `/app/assistant` | Cách gửi và thử lại, luồng đọc/ghi, nội dung hiển thị, đổi hội thoại, thao tác xác nhận, đề xuất hết hạn | Model hiểu đúng câu hỏi hay lấy đúng số liệu thực |
| Test tích hợp Core với PostgreSQL/Redis riêng và planner giả | Luồng xử lý, dữ liệu trả về, ngữ cảnh phản hồi, điều kiện ghi | Độ ổn định và khả năng hiểu cách hỏi mới của model |
| Web + Core + Gemini trên trại mẫu có số liệu biết trước | Câu hỏi thực tế → chọn dữ liệu đúng → trả lời dễ hiểu | Mức sử dụng hoặc giữ chân khách hàng trong thực tế |

## Mở rộng nhóm Hỏi theo công việc ở trại

Dùng một bộ dữ liệu mẫu có đáp án kiểm tra được và giữ lại câu hỏi chưa dùng để sửa prompt. So sánh ý nghĩa và số liệu, không so khớp nguyên văn.

| Tình huống | Tiêu chí đạt |
| --- | --- |
| Đếm đàn với cách hỏi đầy đủ, nói tắt hoặc thiếu dấu | Cùng số bò đang nuôi, không lấy số đã bán; không tách nhầm theo chuồng/lô |
| Xem việc hôm nay, lịch cho ăn, lịch chăm sóc/tiêm phòng | Đúng mốc theo giờ trại; nêu rõ khi không có lịch |
| Hỏi tiếp “còn chuồng B?” hoặc hỏi mã bò không duy nhất | Giữ ngữ cảnh đúng hội thoại; hỏi một câu làm rõ nếu có nhiều kết quả |
| Hỏi tồn kho, tăng trọng hoặc FCR của một lô | Đúng kỳ, đơn vị và phạm vi; phân biệt “không đủ dữ liệu” với số 0 |
| Thiếu quyền, dữ liệu ngoài trại, lỗi tạm thời | Không lộ dữ liệu; thông báo hướng xử lý cụ thể; thử lại vẫn chỉ đọc |
| Đổi từ hỏi sang nhờ làm | Không tự tạo dữ liệu khi chưa có thao tác xác nhận của người dùng |

Ghi lại phiên bản commit, model, bộ dữ liệu và số lượt đúng cho mỗi nhóm. Đo thêm số lượt phải hỏi lại và thời gian từ lúc gửi đến khi thấy câu trả lời. Dùng kết quả để ưu tiên việc sửa; không suy ra giá trị giữ chân người dùng chỉ từ test kỹ thuật.
