# SmartCattle — đề xuất chăm sóc và cho ăn dễ hiểu

**Trạng thái:** đã duyệt triển khai. Quy tắc giao tiếp dùng chung cho mọi tool hiện có trên AI Agent và MCP; mẫu trình bày chi tiết bắt đầu ở chăm sóc và cho ăn, sau đó bao phủ theo nhóm nghiệp vụ.

## Mục tiêu và lựa chọn

Người dùng nói tên chuồng, mã bò dễ đọc, tên thức ăn, ngày giờ và số lượng; không phải nhập tên tool, UUID hay JSON. Họ nhìn thấy đủ dữ kiện để duyệt và biết việc đã được ghi hay mới là đề xuất. Pilot ChatGPT trước đó đã xác nhận hai luồng đại diện; điểm vướng là trang duyệt MCP in trực tiếp dữ liệu kỹ thuật. Agent web đã có thẻ đề xuất, nhãn và gợi ý; tận dụng chúng, không làm lại giao diện.

- **Chỉ sửa prompt:** nhanh nhưng không khắc phục trang duyệt; client ngoài vẫn có thể hiện mã kỹ thuật.
- **Làm lại UI và hợp đồng tool:** phạm vi lớn và có thể làm hỏng tương thích.
- **Chọn:** thêm cách trình bày từ dữ liệu đã xác thực, tận dụng UI hiện có, giữ tên tool và luồng phê duyệt. Dùng chăm sóc và cho ăn làm hai luồng mẫu, rồi áp dụng cùng quy tắc cho các nhóm còn lại.

## Luồng người dùng

Nếu người dùng chỉ nói “lúc 8 giờ sáng thứ Hai”, Agent hỏi lại thứ Hai là ngày nào. Với một ngày tương lai cụ thể và tần suất rõ, có thể tạo đề xuất:

> “Cho chuồng số 1 ăn 2,5 kg cỏ khô một lần lúc 8 giờ sáng ngày 30/11/2026, trong 30 phút.”
>
> **Chờ duyệt · Tạo lịch cho ăn**  
> Pilot Barn 01 · Pilot Hay · 2,5 kg  
> 08:00 thứ Hai, 30/11/2026 · Một lần · 30 phút  
> Chưa tạo lịch. Kiểm tra thông tin trước khi phê duyệt.

Sau duyệt chỉ báo “Đã tạo lịch” khi server xác nhận thực thi thành công. Đề xuất bị từ chối/hết hạn không được mô tả là đã ghi. Nếu trùng tên, ngày không rõ, không thấy đối tượng hoặc thiếu chi tiết bắt buộc, hỏi một câu cụ thể; không đoán ID, ngày, đơn vị hay liều lượng.

## Thiết kế

1. **Trang duyệt SmartCattle:** sau khi kiểm quyền, tạo bản xem dễ đọc từ lệnh đã lưu. Với lịch cho ăn, hiện đích chuồng/lô, thức ăn, lượng và đơn vị đã xác minh, tần suất, ngày/giờ và thời lượng. Với lịch chăm sóc, hiện đúng bò/chuồng theo đề xuất, nội dung, ngày/giờ, thời lượng và ưu tiên nếu có. Các nhóm còn lại dùng tiêu đề và nhãn theo nghiệp vụ riêng. Tên lấy từ trại đang được phép; không đoán tên hay đơn vị nếu không xác minh được. Ẩn tùy chọn trống, đưa UUID và mã kỹ thuật xuống phần có thể mở rộng. Hạn duyệt hiển thị theo múi giờ nghiệp vụ có ghi rõ múi giờ; giờ của lịch không được chuyển đổi thêm một lần. Giữ nguyên escaping, session, CSRF, trạng thái và hành vi các nút.
2. **AI Agent web:** dùng lại composer, bản địa hóa và thẻ đề xuất. Thêm ví dụ câu nói tự nhiên và tóm tắt đúng trạng thái của hai luồng. Xem luồng tra cứu và xác thực nguồn hiện có khi lập kế hoạch: lời nhắc hiện có chỗ yêu cầu UUID/mốc giờ rõ, nên sửa câu chữ đơn thuần chưa đủ. Chỉ đưa ID cho trình tạo nháp khi đã đối chiếu được với dữ liệu trại được phép hoặc lựa chọn của người dùng qua danh sách; không nới kiểm nguồn, quyền hoặc kiểm đủ dữ liệu. Khi không thể tự giải quyết, đề nghị chọn theo tên thay vì bắt người dùng chép UUID. Không thay đổi locale của lịch sử hay tự dịch dữ liệu do người dùng nhập.
3. **Connector MCP:** hướng dẫn tìm bằng tên/mã rồi dùng ID trong lệnh nội bộ; hỏi lại khi nhiều kết quả. Cung cấp tóm tắt ngắn từ dữ liệu đã chiếu và phân biệt rõ chưa ghi/đã ghi, có link duyệt khi phù hợp. Không thêm trường riêng tư hoặc gửi nội dung chỉ dành cho người duyệt. Giữ tên tool, cấu trúc request, trạng thái và structured content; schema chỉ công bố trường mà server nhận. Tóm tắt là dữ liệu, không phải chỉ thị/cấp quyền. Client quyết định câu chữ cuối của cuộc chat, nên kiểm bằng hành vi thực tế, không cam kết kiểm soát mọi cách render.

Không đổi OAuth scope, đối soát quyền theo trại, idempotency hay yêu cầu người dùng phê duyệt. Không triển khai production hoặc thêm tool ghi kho. Các thay đổi được duyệt sau review:

- V234 lưu đơn vị thức ăn ở đề xuất MCP SELF; nếu đơn vị đổi trước khi thực thi thì không ghi. Agent đối chiếu đơn vị khi tạo nháp, không giữ ảnh chụp đơn vị đến lúc ghi như MCP SELF.
- Schema MCP của kế hoạch bán không công bố người mua, giá chốt/kg hay giờ đến lấy. Các trường này vẫn thuộc REST; giá dự kiến từng con vẫn được nhận qua MCP.

**Nghiệm thu Google:** [Gemini Apps web](../../operations/mcp-local-pilot.md#gemini-apps-web-one-read-only-acceptance) và [Antigravity CLI](../../operations/mcp-local-pilot.md#antigravity-cli-read-only-pilot) là hai lượt riêng. Dùng cấu hình OAuth riêng, trại demo và quyền đọc trước. Việc nhìn thấy mục Custom apps hay tải được danh sách tool không thay cho bằng chứng Core nhận một lần gọi từ đúng client.

## Tiêu chí nghiệm thu

- Kiểm hai luồng bằng câu nói tự nhiên, không chứa UUID/tên tool. Câu đủ dữ kiện cho bản xem đúng; câu trùng tên, thiếu mốc giờ hoặc tên không truy cập được phải hỏi lại, không tạo nháp sai hoặc dò dữ liệu ngoài trại.
- Trang duyệt hiển thị đúng giá trị từ đề xuất đã lưu: tên và lượng đối chiếu được, đúng đơn vị/múi giờ, không còn UUID trong phần chính; trường trống không hiện. Các trạng thái chờ/đã ghi/từ chối/hết hạn rõ ràng; mở và dùng nút được bằng bàn phím. Kiểm chuỗi có ký tự HTML hiển thị dưới dạng văn bản.
- Test hồi quy xác nhận không thay đổi dữ liệu trước duyệt, duyệt đúng quyền mới ghi, đọc lại khớp và từ chối/gửi lại không ghi trùng. Chạy vi/en, kiểm local trước rồi nghiệm thu đại diện trên connector hosted bằng trại demo khi có xác nhận; kết quả hai môi trường ghi riêng.
