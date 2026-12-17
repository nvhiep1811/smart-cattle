# Kiểm tra bàn phím và các màn chuyển ngữ cảnh

Mục tiêu: ô đang nhập không bị che, nội dung nháp không mất, và bố cục thu hồi phần bù khi bàn phím đóng. Không mặc định thay mọi `ScrollView` hoặc thêm một lớp bù ở trong một lớp bù khác.

## Các lớp được rà

- `TextField`/input trực tiếp: focus, Next/Done, nhập nhiều dòng, bộ đếm và nút hiện mật khẩu không đồng nghĩa với việc bố cục đã cuộn tới ô đang nhập.
- `KeyboardAwareView` tính phần bị bàn phím che qua Reanimated. `KeyboardAwareScrollView`/ `useKeyboardScroll` cuộn ô đang focus vào vùng nhìn thấy. `Sheet` và Trợ lý AI còn dùng `useKeyboardOverlap` dựa trên sự kiện bàn phím; thanh tab có theo dõi hiện/ẩn riêng.
- Camera, trình chọn ảnh hoặc modal là một lần chuyển quyền điều khiển bàn phím. Form vẫn phải giữ nháp; việc bàn phím không còn nhìn thấy không chứng minh ô nhập đã mất focus.

## Phạm vi rà mã nguồn

| Nhóm              | Màn/component có input                                                                  | Ca cần kiểm tiếp trên thiết bị                                                              |
| ----------------- | --------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------- |
| Tài khoản         | Login, Activate, ResetPassword, SetPassword, ChangePassword, EditDisplayNameSheet       | Next chuyển ô khi IME đang mở, hiện/ẩn mật khẩu, trường có lỗi, Back và đóng sheet.         |
| Tìm kiếm          | Cattle, PickWork, SupportHistory, CowPicker, TagScanner                                 | Gõ ở chế độ danh sách/scan, đổi bộ lọc, đóng rồi mở lại, không cuộn vượt nội dung.          |
| Việc và vật tư    | OtherWork/CatalogSelfDone, Ask, CowRun, FeedRun, StepRun, VaccRun                       | Ghi chú nhiều dòng, bàn phím số, mở/chụp/hủy ảnh, tiến-lùi qua bước.                        |
| Sức khỏe          | Report, Readings, MeasureGroup, SignPicker, UrgentSheet                                 | Nhiệt/cân chuyển sang ghi chú; mở bộ ảnh da, chọn bò/chuồng và quay về.                     |
| Hỗ trợ và giấy tờ | SupportNew, SupportTicket, ResolveSheets, PaperSheet, BlockedSheet, SkipSheet, TagPanel | Mở camera native/thư viện, attachment picker, trả lời rồi đóng/mở modal; footer không nhảy. |
| Trợ lý            | Composer/AssistantSheet                                                                 | Đổi chiều cao composer, mở bộ quét thẻ, đóng rồi mở lại, giữ nháp.                          |

Ưu tiên rà động các điểm chuyển cửa sổ: `SupportNewScreen` gọi ImagePicker; `SkinSetCapture`, `PaperSheet` và các màn làm việc dùng camera/modal riêng; một số form xác thực và tìm kiếm vẫn dùng ScrollView thường. Đây là các ca cần kiểm, không phải danh sách lỗi đã tái hiện.

## Ca đã tái hiện

`Việc khác`: ghi lại vị trí nút Gửi duyệt trước khi focus Ghi chú, gõ một đoạn, mở camera ngay, chụp hoặc hủy, rồi đối chiếu vị trí nút, nội dung và focus sau khi quay về. Android fixture từng trả về ảnh trong khi ô Ghi chú vẫn focus và nút lệch khỏi mốc ban đầu. Sửa ở điểm mở camera/xem ảnh: bỏ focus và đóng bàn phím trước khi chuyển cửa sổ; không đổi cơ chế cuộn và tính khoảng bù chung.

`Trợ lý AI`: mở từ Hồ sơ bò, nhập câu hỏi mà không gửi, rồi bấm Back khi bàn phím đang hiện. Đối chiếu cây UI và trạng thái bàn phím Android: lần đầu chỉ đóng bàn phím và giữ nội dung đang gõ trong trợ lý; lần thứ hai mới đóng trợ lý.

### Kiểm lại khi chuyển sang thư viện ảnh hoặc bộ quét thẻ

- **Hỗ trợ → Thêm ảnh màn hình lỗi → Back:** trước khi sửa, hủy picker giữ nguyên tiêu đề và mô tả nhưng vẫn còn focus hoặc bàn phím. Sau khi sửa, Pixel 7 giữ nguyên cả hai trường, không còn focus hay bàn phím, và cuộn tới được nút Gửi yêu cầu. Không bấm gửi.
- **Hỗ trợ → chọn một ảnh QA trong thư viện Android:** Pixel 7 nhận ảnh từ picker, giữ nguyên tiêu đề/mô tả và không mở lại bàn phím. Chỉ xác nhận bước chọn và quay về form với fixture cục bộ, không xác nhận upload/quét ảnh ở backend thật.
- **Trợ lý AI → Quét thẻ → Đóng:** trước khi sửa, câu đang gõ mất khi cửa sổ soạn được mở lại. Sau khi sửa, Pixel 7 giữ nguyên câu và bàn phím không tự mở lại.
- **Trợ lý AI → Quét thẻ → Gõ mã QA-14 → Mở bò QA-14:** Pixel 7 giữ câu đang gõ và gắn đúng bò, không mở lại bàn phím. Đây là nhánh nhập mã trong bộ quét, chưa phải nghiệm thu camera đọc mã QR/vạch thật.
- **Cập nhật thông số → Cân nặng → Chụp mặt trái → Đóng camera:** trước khi sửa, bàn phím tự mở lại và ô cân nặng vẫn focus. Sau khi sửa lối mở camera ở Bộ ảnh da, Pixel 7 giữ giá trị nhiệt độ 38,5 và cân nặng 341, không còn focus/bàn phím. Ca tương đương trên Nhập bò cũng đã đạt: giữ cân nặng 341 sau khi hủy camera, không mở lại IME. Không lưu bò.
- **Kiểm bổ sung:** đã nhập nhiệt độ/cân nặng rồi ẩn bàn phím, giữ được cả hai giá trị. Đã chuyển focus bằng chạm giữa hai ô ở Đổi mật khẩu và Xin vật tư, bàn phím vẫn hiện đúng.

### Phím Next, Back và ghi chú nhiều dòng trên Pixel 7

- **Đổi mật khẩu:** chạm phím Next trong cửa sổ Gboard hai lần, lần lượt chuyển focus từ mật khẩu hiện tại sang mật khẩu mới rồi ô xác nhận, bàn phím vẫn mở. Không chạm nút lưu. Không dùng kết quả của Enter vật lý để kết luận về Gboard Next: hai cách đều chuyển focus, nhưng Enter vật lý làm IME ẩn trên máy ảo.
- **Xin vật tư:** nhập đúng hai dòng trong Ghi chú, bấm Back, giữ nguyên cả hai dòng và vẫn ở form; nút Gửi yêu cầu vẫn hiển thị. Không gửi.
- **Lịch sử hỗ trợ:** bấm Back khi đang nhập từ khóa Android; bàn phím đóng, từ khóa và màn hình vẫn giữ nguyên. Fixture không có phiếu đã đóng nên trạng thái không có kết quả là đúng.
- **Sheet Đổi tên hiển thị và Dấu hiệu:** Back lần đầu đóng bàn phím, giữ thay đổi chưa lưu hoặc từ khóa; Back lần hai mới đóng sheet. Không lưu tên hoặc ghi nhận dấu hiệu.
- **Nhập bò → Chứng từ mới:** với tên chứng từ đang nhập, chạm phần nút Chụp trang không bị toolbar nổi của Gboard che, rồi hủy camera. Tên vẫn nguyên, ô hết focus và bàn phím không tự hiện lại. Không chụp/lưu tài liệu. Tọa độ chạm giữa nút của kịch bản cũ trùng toolbar trên máy ảo, không dùng kết quả đó để kết luận lỗi ứng dụng.

### Việc, Hỗ trợ và đọc mã qua camera ảo

- **Không làm được, Đánh giá, Mở lại phiếu:** trước khi sửa, nút Back Android có thể đóng cả sheet dù IME còn hiện. Sheet dùng chung nay xử lý Back bằng cách đóng bàn phím trước nếu đang hiện; lần bấm sau mới đóng sheet. Không thay hành vi nút Đóng, thao tác gửi hoặc quyền nghiệp vụ.
- **Không làm được, Bỏ qua, Đánh giá, Mở lại phiếu:** Android Pixel 7 giữ đúng nội dung đang nhập và không gửi gì khi bấm Back lần đầu; lần hai đóng sheet, vẫn ở màn hình nguồn. Ca Đổi tên hiển thị cũng được kiểm hồi quy với bản sửa này.
- **QR và Code 128 thẻ tai qua camera ảo:** đặt từng mẫu `QA-14` trong cảnh camera Pixel 7. Cả hai lần bộ quét đều tự đọc mã, chọn đúng bò, giữ câu nháp và không tự mở lại bàn phím. Xác nhận chưa có bò gắn sẵn trước mỗi lần, không nhập mã thay và không gửi câu hỏi.

Các kết quả trên chỉ dùng fixture; không xác nhận thao tác lưu hay upload ngoài fixture hoặc chất lượng đọc thẻ in trên máy thật.

### Hồi quy ở cỡ chữ hệ thống 130%

Trên Pixel 7, cả bốn ca Không làm được, Bỏ qua, Đánh giá và Mở lại phiếu đều giữ nội dung khi Back lần đầu và đóng đúng ở lần hai. Sau khi bàn phím đóng, nút xác nhận hiện trong cửa sổ và được bật với dữ liệu hợp lệ; không bấm gửi. 130% là cài đặt Android: các thành phần dùng `MAX_SCALE` trong app vẫn giới hạn hệ số chữ ở 1,2. Đã khôi phục cỡ chữ Android về 100%.

Kết quả không thay thế kiểm tra Android hãng khác, iOS, cỡ chữ tối đa hoặc tất cả các form ở bảng trên.

### Phát hiện riêng khi mở thẳng một màn trên Expo Go

Ở cỡ chữ 100%, mở app từ route gốc hiển thị Home bình thường. Khi tắt app rồi mở thẳng `/home` bằng link kiểm thử, cây trợ năng đã có các điều khiển Home nhưng ảnh màn hình vẫn chỉ thấy lớp logo SmartCattle. Ở 130%, lớp logo cũng xuất hiện phía sau sheet trong lượt chạy bằng link trực tiếp. Kết quả bàn phím chỉ xác nhận thao tác trong sheet; chưa xác nhận giao diện tải đúng sau khi mở link.

Đối chứng APK nội bộ 1.0.0 (build 2) trên Pixel 7, chưa đăng nhập: mở bằng launcher thấy màn giới thiệu. Mở lạnh bằng `smartcattle://home` thì cây trợ năng đã có màn đăng nhập nhưng ảnh chụp vẫn chỉ thấy logo native. Route trực tiếp bỏ qua màn Entry, nơi trước đây sở hữu lệnh ẩn splash.

Bản sửa giữ hiệu ứng và chuyển hướng của Entry, đồng thời cho phép layout gốc ẩn splash khi route trực tiếp đã có navigation state và khôi phục xong phiên. Pixel 7 với Expo Go và dữ liệu QA đã hiện đúng màn Việc ở cả hai đường mở lạnh; cần build lại APK nội bộ rồi lặp lại đối chứng native để chốt.

### Nghiệm thu riêng trên iOS và Android

Export bundle iOS thành công chỉ xác nhận mã và asset đóng gói được; không thay thế chạy bản cài trên iPhone. Khi nghiệm thu cùng một commit, ghi riêng thiết bị, phiên bản OS và kết quả từng nền tảng:

- Mở lạnh từ icon rồi mở thẳng `smartcattle://home`, cả khi chưa đăng nhập và khi có phiên; kiểm logo thực sự biến mất, không chỉ nhìn cây trợ năng. Đổi ngôn ngữ tại màn Việc mà không hiện lại splash.
- Nhập Ghi chú, mở camera hoặc picker, hủy rồi thử chọn ảnh; giữ nội dung, không tự mở lại bàn phím và kiểm CTA không bị đẩy lên. Thử riêng phím Xong và kéo ẩn bàn phím trên iOS, nút Back trên Android.
- Màn Quét và Bộ ảnh da: thử quyền lần đầu, từ chối, cấp lại trong Cài đặt và mở lại app. Kiểm khung ngắm chỉ hiện khi có camera, và nhánh thư viện vẫn dùng được. Trên iPhone, thử cả ảnh HEIC và quyền thư viện giới hạn.
- Tăng cỡ chữ, kiểm nút Trợ lý không che mục cuối, form vẫn cuộn được và thao tác bằng VoiceOver hoặc TalkBack.
