# Kiểm thử Trợ lý AI trên app hiện trường

Worktree `fix/agent-draft-continuity`, nền `20d1c4dd`. `eslint . --quiet --format stylish` trả exit 0 (không có lỗi, không đếm cảnh báo). Expo export Android offline trả exit 0, tạo một bundle Hermes 8,4 MB cùng 36 asset. Kết quả export chỉ xác nhận đóng gói JS và asset, không tạo APK và không xác nhận hành vi trên thiết bị.

## Kịch bản nghiệm thu trên thiết bị

Dùng bản mobile kết nối môi trường test, tài khoản nhân viên và trại mẫu có một bò, một mục thức ăn và một việc cho ăn đang mở. Thay `B11` bằng tên chuồng trong dữ liệu mẫu. Không dùng tài khoản production, không gửi phiếu thật.

| Ca | Thao tác trong Trợ lý AI | Điều kiện đạt trên thiết bị |
| --- | --- | --- |
| MF01 | Gửi `Đã cho ăn chuồng B11 chưa` rồi hỏi lại với dấu `?` | Cả hai là câu hỏi tra cứu, không hiện nút mở việc để nộp số liệu. Nếu có kết quả, đối chiếu trạng thái với chi tiết việc trong app. |
| MF02 | Gửi `Tồn kho chuồng B11 sắp hết cám loại nào` | Không hiện phiếu xin vật tư. Đối chiếu câu trả lời với dữ liệu mẫu trong phạm vi quyền nhân viên; nếu không có quyền hoặc thiếu dữ liệu, không được suy ra là tồn kho bằng 0. |
| MF03 | Gửi `Xin thêm cám được không?`, rồi bấm **Mở phiếu vật tư** | Ban đầu chỉ hiện thẻ gợi ý. Bấm nút mở đúng loại phiếu cấp vật tư; thoát mà không gửi và kiểm rằng danh sách yêu cầu không có phiếu mới. |
| MF04 | Gửi `Đã cho ăn chuồng B11 5 bao` khi có đúng một việc cho ăn đang mở | Thẻ mở đúng việc được giao. Không tự ghi lượng thức ăn hoặc đánh dấu hoàn thành. |
| MF05 | Gửi `Xem ảnh lần quét da gần nhất`, sau đó gửi `Mở quét da giúp tôi nhé?` | Câu đầu không hiện thẻ mở camera; câu sau hiện nút **Mở Nhận diện AI**. Không cần chụp ảnh hay gửi dữ liệu để chấm ca này. |

Ghi phiên bản build, thiết bị/hệ điều hành và kết quả từng ca. Chụp phần thẻ hoặc câu trả lời đã ẩn thông tin tài khoản. Nếu có log mạng, ca hỏi đi qua `POST /agent/conversations/{id}/messages`; việc mở thẻ không gọi `action-drafts`, `confirm`, `execute` hay API gửi phiếu. Đây là kiểm thử tương tác trên thiết bị; unit test và việc xuất được bundle không thay thế lượt này.

## Kết quả trên Pixel 7 giả lập — 08/12/2026

**5/5 ca tương tác đạt** trên Android 15 (API 35), Expo Go SDK 58, chạy mã trong worktree. Dùng API mẫu loopback trả phản hồi xác định trước và không cho phép ghi nghiệp vụ. Đây là kiểm thử định tuyến câu hỏi và thao tác thực trên Android, không phải nghiệm thu mô hình AI, số liệu Core/staging, APK phân phối, camera hoặc push.

| Ca | Quan sát thực tế |
| --- | --- |
| MF01 | Có và không có `?` đều đi qua `/messages`, hiển thị việc cho ăn B11 còn chờ thực hiện, không sinh thẻ mở việc. |
| MF02 | Hiện phản hồi tồn kho mẫu `2 kg` trong chat, không mở phiếu vật tư. |
| MF03 | Thẻ mở đúng form **Xin vật tư**; không bấm **Xin làm**. Quay lại tab **Yêu cầu** vẫn hiện **Chưa xin việc nào**. |
| MF04 | Mở đúng chi tiết **Cho ăn chuồng B11** qua thẻ việc được giao; nút **Bắt đầu làm** vẫn còn, không thao tác vào nút. |
| MF05 | Câu hỏi lịch sử đi qua `/messages`; câu yêu cầu quét mở màn **Quét da cho con nào?**. Không cấp quyền camera, không chụp hay tải ảnh. |

Ảnh chụp từng bước nằm trong `tmp/agent-android-clipboard/` ở workspace chính. Bốn câu tra cứu đi đúng `/messages`; các thao tác mở form không tạo đề xuất hay gửi yêu cầu nghiệp vụ. Ở lần khởi động đầu, Expo Go có lỗi `OkHttp … IllegalStateException: closed`; bản chạy kết nối Metro trực tiếp qua địa chỉ host của emulator đã cho phép hoàn thành bộ ca.

Phát hiện UX: thẻ mở phiếu hiện **Chờ chủ trại duyệt** dù chưa tạo yêu cầu. Nên đổi nhãn trước khi gửi thành **Chưa gửi**, chỉ dùng trạng thái chờ duyệt khi backend xác nhận có yêu cầu chờ duyệt.

Lượt sửa nhãn: test hồi quy bắt được nhãn cũ, sau sửa kiểm đủ sáu nhánh mở phiếu/nhập liệu và toàn bộ **326/326 test mobile** qua. Chạy lại MF03 trên Pixel 7 với API mẫu: thẻ hiện **Chưa gửi**, bấm **Mở phiếu vật tư** vẫn vào **Xin vật tư**, không gửi form. Ảnh sau sửa: `tmp/agent-android-clipboard/MF03-supply-card-unsent.png`.

Lượt sửa câu chữ: kịch bản MF03 trên Pixel 7 tái hiện tiêu đề **Chuyển sang đúng màn duyệt** và nút **Xin làm**. Sau sửa xác nhận chat hiện **Tiếp theo**, thẻ vẫn **Chưa gửi**, form hiện **Gửi yêu cầu**; không bấm gửi. Tái sử dụng bản dịch đã có; kiểm đồng bộ và thiếu bản dịch đều đạt. Ảnh trước/sau: `tmp/agent-android-clipboard/MF03-request-copy-{card,form}-{before,after}.png`.

Lượt sửa nút nổi: ảnh trước sửa cho thấy biểu tượng Trợ lý đè lên mép phải nút **Gửi yêu cầu**. Sau khi ẩn nút nổi trên `/ask`, MF03 trên Pixel 7 xác nhận nút gửi không còn bị che, và quay lại vẫn mở được Trợ lý AI. Không gửi phiếu. Test quy tắc route bắt được lỗi trước sửa; toàn bộ **327/327 test mobile** qua sau sửa. Ảnh: `tmp/agent-android-clipboard/MF03-request-form-unobstructed.png`.

MF04 mở rộng: hai việc cho ăn cùng ngày, việc chuồng A đứng trước việc chuồng B11 trong API mẫu. Test hồi quy trước sửa cho thấy Trợ lý mở thẳng chi tiết việc đầu tiên. Sau sửa, test với hai thứ tự đều mở danh sách; vẫn mở thẳng khi chỉ còn một việc cùng loại đang mở. Trên Pixel 7, gửi **Đã cho ăn chuồng B11 5 bao** rồi bấm **Mở danh sách việc**: app hiển thị cả hai việc, không tự mở chi tiết hay chuyển sang báo việc ngoài lịch. Không bắt đầu việc và không ghi dữ liệu nghiệp vụ. **329/329 test mobile**, typecheck và lint hai tệp thay đổi đều đạt. Ảnh: `tmp/agent-android-clipboard/MF04-multiple-choose-task.png` và `tmp/agent-android-clipboard/MF04-multiple-task-list.png`.

MF04 — vùng chạm danh sách việc: trước sửa, chạm phần bên phải hàng B11 trên Pixel 7 mở Trợ lý thay vì mở chi tiết việc. Sau khi chuyển lối mở Trợ lý lên thanh đầu màn **Việc**, chạm mép phải hàng B11 mở đúng chi tiết và vẫn hiện **Bắt đầu làm** (không bấm). Nút trên thanh đầu mở chat cùng lời nhắc của ca; nút nổi ở tab **Bò** vẫn mở được chat. **329/329 test mobile**, typecheck, lint tệp thay đổi và kiểm tra bản dịch đều đạt. Ảnh trước/sau: `tmp/agent-android-clipboard/MF04-launcher-overlap-before.png` và `tmp/agent-android-clipboard/MF04-launcher-header-after.png`.

## Chạy lại sau các chỉnh sửa Android — 08/12/2026

**MF01–MF05: 5/5 đạt** trên Pixel 7, API 35, Expo Go với API mẫu loopback. MF01 và MF02 hiển thị đúng phản hồi mẫu trong chat; MF03 mở phiếu **Chưa gửi** và khi thoát, danh sách yêu cầu vẫn rỗng; MF04 mở đúng chi tiết B11 với một việc phù hợp; MF05 phân biệt tra cứu lịch sử với yêu cầu mở màn chọn bò để quét da. Không bấm gửi phiếu, bắt đầu việc hay chụp ảnh. `329/329` test mobile đạt. Không kiểm mô hình AI, staging/prod hay camera vật lý.

Tệp chạy lại và ảnh: `tmp/agent-android-clipboard/rerun-five.ps1` và `tmp/agent-android-clipboard/rerun-MF*.png` trong workspace chính. Điểm cải thiện tiếp theo: câu **Xin thêm cám được không?** mở đúng phiếu nhưng tên vật tư còn trống. Có thể chuyển nội dung người dùng đã nêu sang ô có thể sửa; không tự chọn loại cụ thể, số lượng hoặc đơn vị thay họ.

MF03 — điền sẵn tên vật tư: sau khi gửi **Xin thêm cám được không?** và mở thẻ **Chưa gửi**, phiếu trên Pixel 7 có sẵn **cám** trong ô tên. Số lượng và đơn vị vẫn trống; nhãn **Đơn vị** không bị cắt. Sửa thử tên thành `cámQA`, bấm quay lại và kiểm tra danh sách yêu cầu vẫn rỗng. Test đối chứng giữ nguyên phiếu trống khi câu có nhiều lựa chọn hoặc tên chưa nhận diện chắc; câu hỏi tồn kho vẫn đi luồng tra cứu. **331/331 test mobile** đạt; typecheck, lint tệp thay đổi và kiểm tra bản dịch đều đạt. Ảnh: `tmp/agent-android-clipboard/MF03-supply-name-prefill-final.png`.

MF03 — số lượng và đơn vị được nói rõ: trên Pixel 7, mở lần lượt phiếu cho **5 bao cám** và **2,5 kg cám**. Cả hai phiếu hiện đúng ba ô tên, số lượng và đơn vị; phiếu thứ hai giữ dấu phẩy và không mang dữ liệu từ phiếu trước. Thoát mà không gửi, danh sách yêu cầu vẫn rỗng. Test đối chứng xác nhận không điền số âm, số 0, số vượt giới hạn, dấu phân cách mơ hồ hay câu nhiều món. **333/333 test mobile** đạt; typecheck, lint tệp thay đổi và kiểm tra bản dịch đều đạt. Ảnh: `tmp/agent-android-clipboard/MF03-supply-five-bags.png`, `tmp/agent-android-clipboard/MF03-supply-decimal-kg.png`.

MF03 — xem trước khi mở phiếu: trên máy ảo Pixel 7 với API giả lập local, **Xin thêm 2,5 kg cám được không?** hiện **Vật tư: 2,5 kg cám** trên thẻ **Chưa gửi**. Mở phiếu hiện đúng ba ô **cám / 2,5 / kg**; quay lại mà không gửi, danh sách yêu cầu vẫn rỗng. Test đối chứng kiểm tên riêng, số lượng không hợp lệ và nhiều lựa chọn. **334/334 test mobile** đạt; typecheck và lint tệp thay đổi đạt. Ảnh: `tmp/agent-android-clipboard/MF03-supply-preview-card.png`, `tmp/agent-android-clipboard/MF03-supply-preview.png`. Không gọi production.
