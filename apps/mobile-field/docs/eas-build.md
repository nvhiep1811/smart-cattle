# Build SmartCattle Mobile với Expo EAS

Chạy các lệnh EAS từ thư mục `apps/mobile-field`. Kiểm tra tài khoản bằng
`pnpm dlx eas-cli@latest whoami`. Nếu chuyển sang project Expo mới, tạo project
trên Expo rồi cập nhật `expo.owner` và `expo.extra.eas.projectId` trong `app.json`
cùng lúc. Giữ `expo.slug` khớp slug trên Expo. Dùng `pnpm dlx eas-cli@latest
project:info` để xác nhận liên kết trước khi gửi build.

Trước bản ký đầu tiên, xác nhận `android.package` và `ios.bundleIdentifier` với
người quản lý project. Nếu đã có bản phân phối, giữ định danh và khóa ký của
bản đó. Nếu chưa, thống nhất định danh trước khi để EAS lưu vào `app.json`.

| Profile         | Lệnh (sau `pnpm dlx eas-cli@latest`)                                                             | Đầu ra                                                                 |
| --------------- | ------------------------------------------------------------------------------------------------ | ---------------------------------------------------------------------- |
| `preview`       | `build --platform android --profile preview`                                                     | APK cài trực tiếp                                                      |
| `preview`       | `build --platform ios --profile preview`                                                         | Bản nội bộ cho iPhone đã đăng ký thiết bị; cần Apple Developer Program |
| `ios-simulator` | `build --platform ios --profile ios-simulator`                                                   | Bản cho iOS Simulator trên macOS, không cài lên iPhone                 |
| `production`    | `build --platform android --profile production` hoặc `build --platform ios --profile production` | Bản build để phân phối qua store; không tự submit                      |

Đặt `EXPO_PUBLIC_API_URL` ở cấp project trong EAS (visibility: Plain text);
không lặp giá trị trong `eas.json`. Bản demo dùng environment `preview` với URL
`https://api.smartcattle.id.vn/api/v1`. Có thể cài APK trước; đăng nhập và test
đầu cuối chỉ thực hiện được sau khi API production hoạt động.

Trước khi gửi build, kiểm tra đúng URL, gồm cả `/api/v1`, bằng:

```powershell
pnpm dlx eas-cli@27.11.0 env:get preview --variable-name EXPO_PUBLIC_API_URL --scope project --non-interactive
```

Cấu hình và kiểm tra biến riêng trong environment `production` trước khi build
bản store. URL được nhúng vào app lúc build; nếu đổi URL thì cần build lại.
Không lưu secret trong biến `EXPO_PUBLIC_*`.

APK không xác nhận push đã hoạt động: cần cấu hình FCM/APNs riêng và kiểm thử
trên thiết bị thật trước khi bật push ở production.
