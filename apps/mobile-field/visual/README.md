# Pixel 7: kiểm tra hồi quy bố cục

Dùng riêng AVD **SmartCattle-Test** (Pixel 7, Android 35, 1080×2400, 420 dpi,
emulator-5554, dọc, Expo Go tương thích SDK 58). Cần Node/pnpm của dự án,
ADB và Python 3 với Pillow. Không chạy đồng thời với phiên Expo Go khác:
script đóng/mở Expo Go, tạm đổi kích thước và cỡ chữ hệ thống. Không xóa dữ
liệu app, không đăng nhập, không cần backend. Để máy mở khóa và không thao
tác trong lúc chụp.

Tại `apps/mobile-field`, mở một PowerShell riêng:

```powershell
$env:SMARTCATTLE_VISUAL_TEST = '1'
$env:NODE_ENV = 'development'
$env:EXPO_NO_DOTENV = '1'
$env:EXPO_OFFLINE = '1'
pnpm exec expo start --go --localhost --port 18981
```

Đợi Metro sẵn sàng. Trong terminal thứ hai, cùng thư mục:

```powershell
python visual/pixel7.py
```

- `--quick`: hai chiều rộng biên, chữ 130%. Mặc định chạy 1080, 945,
  840 px (xấp xỉ 411, 360, 320 dp), cỡ chữ hệ thống 100%, 115%, 130%.
  Một số nhãn giới hạn hệ số theo MAX_SCALE của ứng dụng.
- Mỗi cấu hình chụp ba nhóm bằng VI và EN (54 ảnh):
  thao tác bò, footer, bộ lọc có đếm, nút phụ, loại chứng từ, nút vô
  hiệu hóa và thử lại; thẻ Vision (kết quả, lỗi gửi, cần chụp lại);
  bộ lọc hỗ trợ, đánh giá, lưu mật khẩu và thanh điều hướng.
  Dữ liệu giả, component và bản dịch thật. Hai trường hợp lỗi Vision dùng
  cùng hàm `scanError` như màn quét (mất mạng và vùng da chưa rõ).
  Có cả trường hợp cố ý ép nút dài cạnh một nút khác.
- Nhóm Hỗ trợ có cả `TaskHeader` thật (33 thông báo, 109 mục chờ gửi),
  dãy 0, 1, 8, 9, 10, 11, 99, 100 và tab Hỗ trợ có 12 phiếu. Số 0 ẩn;
  một chữ số dùng hình tròn, từ hai chữ số dùng dạng viên thuốc, trên
  99 hiển thị 99+. Nhãn trợ năng của nút cha giữ số thực.
- `badge_geometry.py` kiểm tra số lượng badge, hình tròn/viên thuốc và đo
  tâm phần nét số trong nền màu. Chênh lệch cho phép trên mỗi trục là
  2,5 px (dưới 1 dp ở 420 dpi) để tính đến hình dạng chữ số và làm tròn.
  Kiểm tra chạy cả khi ghi ảnh chuẩn; không ghi đè ảnh nếu đo không đạt.
  Đo chữ trắng trên nền xanh, đỏ, cam và chữ tối trên nền xám của hai
  lựa chọn không được chọn. Tổng cộng 324 lượt đo trên 36 ảnh có badge.
- UI Automator tìm từng thẻ kiểm thử theo nhãn và chỉ nhấn khi có đúng
  một nút khả dụng trong Expo Go. Trước khi nhận được khung hình đầu tiên,
  mỗi lần mở chờ tối đa 120 giây để Metro đóng gói, sau đó là 40 giây.
- Ở 1080 px, chữ 130%, nhóm Hỗ trợ dùng UI Automator để kiểm tra 6 nhãn
  trợ năng mỗi ngôn ngữ. Mỗi nhãn phải xuất hiện đúng một lần và chứa
  số thật thay vì 99+. Không lưu nội dung cây giao diện xuống đĩa.
  Bước này không thay thế kiểm tra bằng TalkBack.
- Khung màu xác định nhóm và cỡ chữ Android mà React Native nhận được.
  Chỉ so vùng nội dung, bỏ thanh hệ thống. Ảnh khác, sai kích thước hoặc
  thiếu ảnh chuẩn đều làm lệnh thất bại. Xem ảnh thực tế và chênh lệch
  trong `visual/actual/`. Kiểm tra phông chữ và phiên bản AVD trước khi
  kết luận về thay đổi chỉ ở mức khử răng cưa.
- Chỉ dùng `--record` để thay ảnh chuẩn khi thay đổi có chủ đích. Có thể chỉ
  định nhóm, ví dụ `--record actions --record help` hay `--record scan`;
  những nhóm khác vẫn được so với ảnh chuẩn. Xem lại
  từng ảnh trong `visual/baselines/`, rồi chạy lại không có cờ này.
  Không tự động cập nhật ảnh chuẩn khi kiểm thử thất bại.
- `--only help`: chạy riêng nhóm Hỗ trợ (gồm chuông, bộ đếm và tab).
  Bỏ `--only` để kiểm tra đủ cả ba nhóm trước khi chốt.
- Dừng Metro bằng Ctrl+C và đóng terminal thử. Nếu máy bị ngắt đột ngột,
  kiểm tra lại `adb -s emulator-5554 shell wm size`, `adb -s emulator-5554 shell settings get system font_scale`
  và `adb -s emulator-5554 reverse --list`. Script khôi phục khi thoát bình thường.

Đây là kiểm thử component native, không thay thế kiểm thử luồng nghiệp vụ,
bàn phím, trình đọc màn hình hay kiểm thử trên iOS.
