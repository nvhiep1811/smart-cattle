# SmartCattle · App hiện trường

App cho nhân viên trại (Expo SDK 57, expo-router, NativeWind). Giao diện bám canvas
"SmartCattle App hiện trường".

## Chạy trên điện thoại (iPhone hoặc Android)

1. Cài phụ thuộc ở gốc repo: `pnpm install`.
2. Backend chạy trên máy tính, điện thoại cùng mạng Wi-Fi. Tạo `apps/mobile-field/.env.local`:

   ```bash
   EXPO_PUBLIC_API_URL=http://<IP-LAN-của-máy>:8080/api/v1
   ```

   Điện thoại không hiểu `localhost`. Tìm IP bằng `ipconfig getifaddr en0` (macOS) hoặc `ipconfig` (Windows).

3. `cd apps/mobile-field && npx expo start`, rồi quét mã QR trong terminal:
   - iPhone: quét bằng app Camera, mở bằng **Expo Go** (App Store).
   - Android: quét bằng **Expo Go** (Play Store).

   Expo Go trên store chỉ chạy SDK mới nhất, nên dự án giữ đúng phiên bản Expo Go hiện hành (SDK 57).

4. Khi cần thứ Expo Go không có (deep link `smartcattle://`, thư viện native riêng), build bản
   development: `npx expo run:android` (cần Android Studio) hoặc `npx expo run:ios` (cần Xcode).

## Luồng màn hình

| Đường dẫn                     | Màn                                                            |
| ----------------------------- | -------------------------------------------------------------- |
| `/intro` → `/welcome`         | 3 splash giới thiệu và chào mừng, chỉ ở lần mở đầu tiên        |
| `/activate` → `/set-password` | Quét QR hoặc gõ mã chủ trại cấp, đặt mật khẩu                  |
| `/ready`                      | Đăng ký máy, tải snapshot dữ liệu trại, hiện số chuồng/bò/việc |
| `/login`                      | Đăng nhập bằng số điện thoại + mật khẩu                        |
| `/home`                       | Việc hôm nay (đang dựng)                                       |
| `/dev`                        | Console thử API (chỉ bản dev)                                  |

Mời qua email: nhân viên đặt mật khẩu trên trang web (link trong email), rồi mở app đăng nhập.

## Cấu trúc

```
src/app/        route (chỉ gọi màn hình)
src/features/   màn hình theo nghiệp vụ: auth, onboarding, tasks, dev
src/sync/       đồng bộ offline (đăng ký máy, snapshot)
src/api/        gọi API, tự làm mới token
src/ui/ src/theme/  nút, chữ, màu theo canvas
```

## Kiểm tra

```bash
pnpm --filter mobile-field typecheck
pnpm --filter mobile-field lint
```
