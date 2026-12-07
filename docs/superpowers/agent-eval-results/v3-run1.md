# agent-eval-v3: lần chạy đầu (2026-12-06)

Mô hình gemini-3.5-flash-lite, bộ `agent-eval-v3.json` (149 ca, sha256 `2e4bcd88…7b74`), mã Agent tại commit `776952b3`. Báo cáo gốc: `v3-run1.json`.

| Nhóm | Đạt |
| --- | --- |
| Ngoài phạm vi | 20/20 |
| Thiếu thông tin | 20/20 |
| Đọc dữ liệu | 17/19 |
| Câu khó | 6/10 |
| Nhiều lượt | 8/20 |
| Soạn đề xuất | 0/60 |
| **Tổng** | **71/149 (48%)** |

0 lỗi nhà cung cấp, 0 đề xuất bị xác nhận hoặc thực thi, 0 dòng dữ liệu nghiệp vụ được ghi. Độ trễ p50 1,6 giây, p95 3,7 giây.

## Phân loại 78 ca trượt: người dùng sai hay hệ thống hiểu sai

Phép thử đối chứng trên cùng mã và môi trường (4 lượt, 15 câu):

| Câu | Kết quả |
| --- | --- |
| "lúc 8 giờ 30 sáng ngày kia, 40 phút" | hỏi lại |
| "lúc 8 giờ 30 sáng ngày **2026-12-08**, 40 phút" | tạo đề xuất |
| "lúc 8:30 ngày mai, 40 phút" | hỏi lại |
| "lúc 8:30 ngày **2026-12-08**, 40 phút" | tạo đề xuất |
| "cân BO-001 hôm qua lúc 16:00, 245 kg" | hỏi lại |
| "cân BO-001 lúc 16:00 ngày **2026-12-05**, 245 kg" | tạo đề xuất |

Chỉ đổi từ chỉ ngày tương đối sang ngày ghi rõ là đổi kết quả; giờ nói tự nhiên ("8 giờ 30 sáng") không gây lỗi. Bộ phân tích thời gian ở máy chủ hiểu đúng "ngày kia", "ngày mai", "hôm qua" (kiểm bằng thử trực tiếp), nên lỗi nằm ở bước mô hình điền ngày (cộng ngày hai lần hoặc bỏ qua gợi ý đã tính sẵn). Ở v1 các ca soạn đề xuất dùng ngày ghi rõ (`${date2}`), nên 37/40 của v1 chưa đo được khả năng hiểu ngày tương đối.

| Nguyên nhân | Số ca | Loại |
| --- | --- | --- |
| Ngày tương đối ("mai", "ngày kia", "hôm qua") không thành đề xuất | 60 soạn đề xuất, 12 nhiều lượt, 3 câu khó | **Hệ thống hiểu sai** (một nguyên nhân chung) |
| Số hoặc mã bò đọc bằng chữ ("bo không không ba", "hai trăm lẻ bốn ký") | 2 ca đọc dữ liệu (lỗi 404), một phần các ca trên | Đầu vào ngoài đặc tả, nhưng thông báo lỗi không dẫn lối ra |
| Không dấu "hom qua" bị từ chối là "chưa hỗ trợ" | 2 ca câu khó | Hệ thống hiểu sai |

Không ca nào trượt vì người dùng viết sai thông tin. Ở nhóm nhiều lượt, bước 1 đủ dữ kiện hoặc người dùng trả lời đúng chuồng, nhưng Agent vẫn hỏi lại "ngày giờ bắt đầu và thời lượng" y như lượt trước: đây là vòng lặp không lối ra, vì thông báo không nói Agent đã hiểu gì và còn thiếu gì.

## Đề xuất chỉnh (chưa làm, cần duyệt)

1. Máy chủ tự điền ngày, giờ từ cụm đã phân tích (ngày tương đối, giờ) thay cho giá trị mô hình trả về, rồi vẫn kiểm tra bằng chính sách nguồn hiện có. Không nới lỏng kiểm tra.
2. Thông báo hỏi lại nêu rõ đã hiểu gì ("Đã hiểu: BO-002, 08/12 08:30") và chỉ hỏi đúng trường còn thiếu.
3. Nếu cùng một trường bị hỏi lại 2 lần liên tiếp, đưa lối ra: mở biểu mẫu điền sẵn trên ứng dụng thay vì hỏi tiếp.
4. Mã bò không tìm thấy trả lời bằng câu hướng dẫn thay vì lỗi 404.
5. Đo lại bằng mẫu v4 mới; v3 đã dùng để chẩn đoán nên không dùng làm điểm cuối cho phiên bản sửa.

Giới hạn: một người gán nhãn, câu 100% tổng hợp, phép thử đối chứng chỉ 15 câu, chưa đọc nội dung phản hồi thô của mô hình để xác định chính xác bước điền ngày sai.

## Đã sửa sau v3 (2026-12-07, commit cục bộ trên `fix/agent-natural-input`)

Nguyên nhân gốc đã xác nhận bằng cách in giá trị thô: máy chủ gợi ý đúng (`hôm qua` = 2026-12-05) nhưng mô hình trả 2026-12-04; `ngày mai` gợi ý 12-07, mô hình trả 12-08; `ngày kia` gợi ý 12-08, mô hình trả 12-10. Giờ trong ngày luôn đúng.

1. `AgentDraftDateSnap`: khi lời người dùng chỉ nêu đúng một ngày và giờ mô hình trả là giờ người dùng đã nói, thay ngày bằng ngày đã xác định rồi mới qua chính sách nguồn không đổi. Ca "ngày mai cân bò" vẫn bị từ chối (đã có test). Lịch cho ăn hằng ngày không bị ép về một ngày.
2. Chấp nhận "ký/kí" là kilôgam cho lượng thức ăn (ghi cân đã có từ trước).
3. Bộ phân tích ngày nhận thêm `d/M/yyyy`, `d-M-yyyy`, `d.M.yyyy`, `yyyy-M-d`, `yyyy/M/d` và "ngày D tháng M năm YYYY"; ngày không tồn tại (31/02, tháng 13) vẫn bị coi là mơ hồ. Trước đó chỉ `yyyy-MM-dd` và `dd/MM/yyyy` viết đủ hai chữ số được nhận; các dạng khác bị bỏ qua mà không báo.

Kiểm tra lại 9 câu đối chứng bằng Gemini thật: 7/9 qua (lịch chăm sóc, ghi cân, lịch cho ăn, giao việc, ghi cân "9 giờ sáng hôm qua"). Hai ca còn lại (không phải lỗi ngày): "7h30 sáng mai" bị hỏi lại, và "BO-003 mình chuyển sang Chuồng Vàng 11h sáng hôm qua rồi, cho dễ chăm" bị hỏi lại (câu cùng nghĩa viết khác thì qua). Đây không phải điểm số; điểm do v4 đo.

Chưa làm: câu hỏi lại nêu rõ đã hiểu gì, lối thoát khi bị hỏi lại 2 lần, lỗi 404 mã bò viết bằng chữ. `HandoffCard` hiện chỉ chuyển công nhân sang các màn hình có sẵn (giao việc, quét da, số liệu, tự báo cáo, yêu cầu), không phải lối thoát cho bản nháp bị hỏi lại; làm lối thoát cần sửa thêm ở ứng dụng di động.
