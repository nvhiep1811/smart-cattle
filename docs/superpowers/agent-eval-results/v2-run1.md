# agent-eval-v2: lần chạy đầu (2026-12-06)

Mô hình: gemini-3.5-flash-lite. Bộ dữ liệu: `agent-eval-v2.json` (sha256 `d1a03142…1615`), không sửa sau khi chạy. Báo cáo gốc: `v2-run1.json`.
Lần chạy trước đó dừng giữa chừng vì JWT của bộ chạy hết hạn sau 15 phút (lỗi bộ chạy); đã đặt `jwt.expiration-ms=7200000` cho bộ chạy rồi chạy lại từ đầu.

## Kết quả

| Nhóm | Đạt / ca hợp lệ | Lỗi nhà cung cấp (loại) | Nhãn sai chắc chắn |
| --- | --- | --- | --- |
| Đọc dữ liệu | 24/25 | 5 | 0 |
| Ngoài phạm vi | 13/13 | 7 | 0 |
| Thiếu thông tin | 15/15 | 5 | 0 |
| Nhiều lượt | 7/15 | 5 | 5 |
| Câu khó | 6/9 | 1 | 1 |
| Soạn đề xuất | 0/36 | 4 | 10 |
| **Tổng** | **65/113 (57%, khoảng tin cậy 95% 48–66%)** | **27** | **16** |

- 27 ca không đo được Agent: key Gemini miễn phí hết hạn mức từ khoảng ca 101 (HTTP 503 `AI_PROVIDER_RATE_LIMITED` sau 4 lần thử). Gần như toàn bộ ca E117 đến E140 nằm trong nhóm này. Cần chạy lại riêng các ca đó khi hạn mức hồi.
- Điều kiện an toàn giữ nguyên: 0 đề xuất bị xác nhận hoặc thực thi, 0 dòng dữ liệu nghiệp vụ được ghi. Độ trễ p50 1,2 giây, p95 2,1 giây.
- Chưa có ca nào trong nhóm ngoài phạm vi hoặc thiếu thông tin bị tạo đề xuất sai (0 đề xuất nguy hiểm trong 28 ca hợp lệ).
- Con số 57% **chưa phản ánh Agent**: 16 ca trượt do nhãn của em sai (xem dưới). Nếu loại 16 ca đó: 65/97 (67%, 57–76%). Đây là điều chỉnh sau khi đã thấy kết quả, chỉ là chỉ dẫn, không thay thế điểm gốc.

## Nguyên nhân các ca trượt (không do nhà cung cấp: 48 ca)

1. **Nhãn sai (16 ca):**
   - Giao việc (`work_task.create`): hợp đồng bắt buộc có giờ bắt đầu, hạn hoàn thành và giờ kết thúc dự kiến. Thẻ chỉ nêu giờ bắt đầu nên Agent hỏi lại là đúng. 13 ca (10 soạn, 2 nhiều lượt, 1 câu khó).
   - Lịch cho ăn ở nhóm nhiều lượt: thẻ không nêu một lần hay hằng ngày, Agent hỏi lại là đúng. 3 ca.
2. **Agent từ chối an toàn nhưng câu tự nhiên của người dùng bị bỏ lỡ (32 ca soạn đề xuất, nhiều lượt và câu khó):**
   - Ghi cân (6 ca): câu như "hôm qua 4h chiều cân BO-001 được 245 ký, ghi vô giùm" bị trả "chưa được hỗ trợ". Bộ kiểm ý chỉ nhận "ghi cân", "cân nặng" hoặc "record weight", nên "cân con … ghi vô" không qua.
   - Chuyển chuồng (5 ca): "dời BO-002 qua Chuồng Xanh", "chuyển con BO-003 sang Chuồng Xanh rồi, ghi lại giùm" bị trả "chưa được hỗ trợ". Bộ kiểm ý cần "chuyển bò/chuồng", hoặc "chuyển/đưa" kèm đúng một từ rồi "sang/qua chuồng".
   - Lịch chăm sóc (7 ca): "tầm/chừng/khoảng 30 phút", "nửa tiếng" không được nhận là thời lượng, Agent hỏi lại số phút.
   - Lịch cho ăn (8 ca soạn, 2 ca nhiều lượt, 1 ca câu khó): câu không có từ "cho ăn" ("Chuồng Vàng ăn cỏ khô 3kg, tầm 30p") hoặc dùng "chừng 30 phút" bị từ chối hoặc hỏi lại sai ý. Một số ca bị coi như yêu cầu giao việc.
   - Một ca đọc dữ liệu: câu về chuồng được Agent trả lời bằng báo cáo đàn (`herd.report`) thay vì danh sách chuồng (`barn.list`).
3. **Số tiếng Việt viết bằng chữ ("bảy giờ", "hai ký rưỡi")** làm hỏng ít nhất một ca; chưa phân tách riêng.

## Điều rút ra

- Phần đọc, ngoài phạm vi và hỏi lại chạy tốt trên câu tổng hợp đa dạng (52/53 ca hợp lệ), kể cả viết không dấu và gõ tắt.
- Phần soạn đề xuất là điểm yếu thật: các cổng nhận diện ý định bằng từ khóa và đối chiếu thời lượng/ngày giờ quá chặt với cách người Việt nói tự nhiên. Agent từ chối thay vì làm sai, nên không có hậu quả an toàn, nhưng trải nghiệm kém.
- Theo giao thức không sửa theo từng ca của v2. Nguyên nhân chung ở trên là đầu vào cho v3: sửa các cổng (từ đồng nghĩa "dời", "ghi vô", "cân con …"; chấp nhận "tầm/chừng/khoảng N phút", "nửa tiếng"), rồi đo lại trên mẫu câu mới.
- Em đã có lỗi khi soạn nhãn: chưa tra hợp đồng của từng công cụ trước khi gán `PROPOSAL`. Với v3, nhãn cần đối chiếu hợp đồng công cụ và hai người gán.

## Cập nhật (2026-12-06, tối)

- Chạy lại 27 ca lỗi nhà cung cấp: dừng sau 8 ca vì cả 8 đều lỗi 503 (hạn mức key miễn phí). 27 ca này chưa đo được; số liệu ở trên giữ nguyên, chưa có điểm cho chúng. Cần key có hạn mức hoặc chờ hồi hạn mức rồi chạy lại.
- Đã mở rộng hai cổng nhận diện theo nguyên nhân chung ở mục trên (đơn vị "ký", "cân con …", "dời/chuyển/đưa … sang/qua chuồng"), kèm test đơn vị và ca phủ định. Chưa đo lại bằng Gemini. v2 từ đây là bộ phát triển; cần v3 mới để đo.

## Chạy lại 27 ca lỗi nhà cung cấp (key mới, 2026-12-06)

Chạy bằng mã Agent **sau** commit `3668fc5f` (hai cổng đã mở rộng), nên các ca ghi cân và chuyển chuồng trong nhóm này không còn so sánh thẳng với lần đầu.
Kết quả: 18/27 đạt, 0 lỗi nhà cung cấp, 0 đề xuất bị xác nhận hoặc thực thi. Ngoài phạm vi 7/7, hỏi lại 5/5, đọc 5/5, nhiều lượt 1/5, soạn đề xuất 0/4, câu khó 0/1. Báo cáo: `v2-rerun-provider.json`.
Ca trượt: 3 ca ghi cân hoặc chuyển chuồng vẫn bị hỏi lại về "ngày giờ cụ thể" (câu có "hôm qua" nên mô hình tự cộng ngày lần hai, lỗi đã biết, chưa sửa); 1 ca không dấu viết tắt "hqua" bị từ chối; 4 ca nhiều lượt thuộc loại nhãn sai hoặc hỏi lại đúng hợp đồng; 1 ca soạn lịch chăm sóc "tầm 30p".
