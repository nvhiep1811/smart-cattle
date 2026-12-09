# Mobile field UI — 2026-12-08

## Phạm vi triển khai

- Dùng nền trung tính cho các thẻ mở màn trong Trợ lý AI, icon để phân biệt loại việc và xanh lá nhẹ cho thao tác điều hướng. Nút gửi trong phiếu vật tư dùng biến thể xanh đậm của footer; màu của footer ở các loại phiếu khác giữ nguyên.
- Danh sách yêu cầu dành xanh dương cho trạng thái đã gửi chờ chủ trại; chờ mạng, đã duyệt, bị từ chối và đã huỷ vẫn phân biệt bằng chữ. Tên vật tư và lý do từ chối được xuống dòng vì danh sách không có màn chi tiết riêng. Số lượng hiển thị dấu phẩy thập phân như trong phiếu.
- Thao tác kéo để tải lại ở tab Yêu cầu gọi truy vấn yêu cầu. Tab thông báo vẫn dùng truy vấn thông báo. Việc chuẩn bị phiếu, gửi, xếp hàng offline và duyệt không thay đổi.
- Gỡ thẻ ca/công nhật hardcode khỏi Hồ sơ: không hiển thị giờ ca, trạng thái đang trực hoặc số công cá nhân khi app không có nguồn xác thực các giá trị đó. API lịch làm việc của trại không phải nguồn chấm công. Giữ nguyên điểm, cài đặt và đăng xuất.

## Kiểm tra trên thiết bị

Máy ảo Pixel 7, Android API 35, tiếng Việt, cỡ chữ hệ thống 1,3×; các vùng dùng `MAX_SCALE` có thể hiển thị tối đa 1,2×. Chạy với fixture local, không kết nối production.

- Trợ lý nhận **Xin thêm 2,5 kg cám được không?**, hiện **Xin vật tư / thức ăn**, nhãn **Chưa gửi**, dòng **2,5 kg cám** và nút xanh nhẹ **Mở phiếu vật tư**.
- Phiếu mở đúng từ thẻ, điền **cám / 2,5 / kg**, nút **Gửi yêu cầu** xanh đậm. Quay lại mà không nhấn gửi.
- Tab Yêu cầu hiện đúng ba hàng tạo sẵn: chờ chủ trại, đã duyệt, bị từ chối. Lý do từ chối dài hiện đủ. Kéo xuống thấy thêm một `GET /field-requests`; không phát sinh `POST /field-requests`.
- Đã mở giao diện năm tab chính: Việc (hai việc giả lập), Bò (trạng thái lỗi và nút Thử lại), Hỗ trợ (rỗng), Tôi (hồ sơ QA), Nhận diện AI (bộ chọn bò khi chưa cấp quyền camera). Chỉ là kiểm nhanh các trạng thái này, chưa chạy đủ dữ liệu và thao tác của từng tab.
- Kiểm lại Hồ sơ sau thay đổi: điểm vẫn hiển thị, không còn 06:00–18:00, 22/26 công hoặc 85%. So ảnh `UX-audit-large-profile.png` và `UX-audit-large-profile-after.png`.
- Ảnh thiết bị ở `tmp/agent-android-clipboard` trong workspace chính: `UX-request-large-form-card.png`, `UX-request-large-form.png`, `UX-request-large-list.png` và `UX-audit-large-*.png`.
- Độ tương phản tính theo token nền/chữ: badge 16,82:1, nút mở 5,40:1, nút gửi 8,02:1, các trạng thái của fixture trên nền xám 5,57–6,08:1. Không phải kết quả đo toàn app hay mọi trạng thái.
- 335/335 test mobile đạt; typecheck và lint các tệp đã sửa đạt.

## Phạm vi rà soát rộng hơn

Đã lập danh mục 37 tệp route (gồm layout, điều hướng gốc và route dev) và 36 tệp tên `*Screen.tsx` trong các feature. Đây là danh mục mã nguồn, không phải số màn đã nghiệm thu.

| Nhóm màn | Ca cần phủ ngoài luồng phiếu vật tư |
|---|---|
| Onboarding, đăng nhập, kích hoạt, đặt/đổi mật khẩu, vào ca | Bàn phím khi chữ lớn, lỗi nhập, liên kết thiếu/hết hạn, back/safe area. Không gửi mail hay đổi mật khẩu thật. |
| Việc hôm nay, lịch tháng, lịch sử, chi tiết và các biến thể thực hiện | Tên việc/trại dài, danh sách rỗng và lỗi, lưu khi bàn phím mở, quy trình có và không có minh chứng. Mỗi quy trình cần fixture đúng loại. |
| Bò, chi tiết bò, báo cáo và cập nhật thông số | Mã/chuồng dài, nhãn đơn vị, lỗi tìm kiếm và điều hướng khi thiếu dữ liệu, nút gửi còn truy cập được khi có bàn phím. |
| Nhận diện và camera | Chưa cấp quyền, từ chối quyền, chọn ảnh, mất mạng, kết quả dài. Camera và hiệu năng cần thêm thiết bị vật lý. |
| Trợ lý, thông báo, yêu cầu, hỗ trợ | Phân biệt mở và gửi, phản hồi dài, cảnh báo hoặc trạng thái bằng chữ, reload đúng tab, nhập biểu mẫu và lỗi có cách phục hồi. |
| Hồ sơ, điểm, lịch sử hỗ trợ, link không tồn tại | Empty/loading/error, dữ liệu dài, back, đường dẫn không hợp lệ. |

### Điểm cần kiểm tiếp

- `ScreenHeader` mặc định có tiêu đề co lại nếu một dòng và phụ đề giới hạn một dòng; `Segmented` và nhãn tab cũng giới hạn một dòng. Đây là điểm cần kiểm bằng chuỗi dài và khung hẹp, chưa đủ căn cứ để đổi chung toàn app.
- `MAX_SCALE = 1.2` và `useDesign` thu nhỏ theo chiều rộng/chiều cao. Android có thể đặt font 1,3× nhưng một số vùng áp trần 1,2×. Cần nghiệm thu riêng khung hẹp, font lớn hơn và TalkBack trước khi nâng trần toàn cục.
- Kiểm tra riêng phân quyền camera, thiết bị thật, nhiều cỡ màn, và các ca offline/sync đầy đủ. Kết quả trên một máy ảo và API giả không thay thế những ca này.

## Vòng khung hẹp — Pixel 7, 320dp

Đặt tạm 840×1680 px ở mật độ 420 dpi (rộng 320dp) và chữ hệ thống 1,3×. Fixture loopback có tên chuồng dài, bò `QA-B11-0001` và hai việc mẫu; mọi thao tác ghi nghiệp vụ bị chặn.

- Màn Bò: ảnh trước sửa cắt tên thành “Chuồng nuôi bò …”. Sau sửa tên hiện đầy đủ trên ba dòng và nút Ghi việc còn truy cập được. Kiểm thêm tìm mã không khớp, tìm đúng mã và mở đúng chi tiết bò.
- Chi tiết bò: mascot nổi che góc nút Thông số. Dời nút mở Trợ lý lên header riêng ở route chi tiết bò; UI tree xác nhận chỉ một nút Trợ lý và vẫn gắn ngữ cảnh `QA-B11-0001`. Mở phiếu thông số từ footer thành công, không gửi.
- Màn Việc: chọn việc cho ăn B11 từ danh sách, mở đúng chi tiết và thấy **Bắt đầu làm**; không bắt đầu việc.
- Ảnh đối chiếu: `tmp/agent-android-clipboard/UX-narrow-herd-before.png`, `UX-narrow-herd-after.png`, `UX-narrow-cow.png`, `UX-narrow-cow-after.png`, `UX-narrow-cow-assistant.png`, `UX-narrow-readings-after.png`, `UX-narrow-task-detail.png`.
- Đối chứng test launcher: tái hiện thất bại khi cho mascot nổi ở chi tiết bò; sau sửa **337/337 test**, typecheck và lint tệp thay đổi đạt.
- Còn cần xử lý chữ dài ở phụ đề phiếu thông số, nhãn nút footer hẹp và gợi ý Trợ lý sát mép phải. Chưa nghiệm thu TalkBack, camera thật, các trạng thái có minh chứng hay luồng gửi.

## Vòng chữ dài — Pixel 7, 320dp

- Phiếu thông số hiện đầy đủ mã bò và tên chuồng trên hai dòng. Nút gửi vẫn vô hiệu hóa khi phiếu chưa đủ dữ liệu; không gửi thử.
- Chỉ footer chi tiết bò bật bố cục nhãn linh hoạt. Đối chiếu ảnh thực: nhãn **Thông số** còn thiếu “số” khi chữ chỉ co lại trong bề rộng đo tự động, và hiện đủ sau khi cấp phần chiều rộng còn lại cho nhãn. Footer của các màn khác giữ cách bố trí cũ.
- Gợi ý Trợ lý dài xuống dòng trong khung 320dp. Bounds phần chữ của ca “Cập nhật cân nặng / nhiệt độ QA-B11-0001” không chạm mép phải. Không đổi lời gợi ý hay hành vi khi bấm.
- Ảnh sau sửa ở `tmp/agent-android-clipboard`: `UX-type-readings-320.png`, `UX-type-cow-footer-final-320.png`, `UX-type-suggestions-320.png`.
- TalkBack trên máy ảo: hệ thống xác nhận dịch vụ đã kết nối và bật touch exploration; ảnh `UX-type-talkback-traversal.png` cho thấy focus thực ở thanh đầu khi đang mở phiếu. Mới là smoke test, chưa xác nhận lời đọc, thứ tự focus toàn phiếu hay thao tác từ đầu đến cuối.
- **337/337 test mobile đạt**, typecheck, lint các tệp thay đổi và `git diff --check` đạt.

## Vòng nhãn trợ năng — phiếu thông số

- `MeasureGroup` bổ sung đơn vị vào nhãn của hai ô nhập. Trên Pixel 7 (320dp, chữ 1,3×), cây trợ năng xác nhận `Nhiệt độ, độ C` và `Cân nặng, kilôgam` nằm ngay trên các ô nhập; nút **Gửi chủ trại duyệt** là `enabled=false` khi phiếu chưa đủ. Không gửi phiếu.
- TalkBack đã bật touch exploration và có focus tại thanh hồ sơ. Phím điều hướng trên máy ảo chưa xác nhận được focus qua hai ô; chưa nghiệm thu lời đọc hay thứ tự focus. Màn tiếp nhận bò dùng chung thành phần nhưng chưa chạy lại riêng.
- Ảnh: `tmp/agent-android-clipboard/UX-talkback-readings-units.png` và `tmp/agent-android-clipboard/UX-talkback-key-9.png`.
- Phát hiện riêng: trong lượt fixture này, nút chọn ngôn ngữ hiện **VI** nhưng thanh tab có **Tasks**, **Cattle**, **Support**, **Profile**. Cần đối chiếu luồng khởi tạo/đổi ngôn ngữ; chưa kết luận ảnh hưởng production.
- **337/337 test mobile đạt**, typecheck, lint `MeasureGroup.tsx` và `git diff --check` đạt. Đã khôi phục cấu hình hiển thị/trợ năng của máy ảo và đóng Expo Go sau lần kiểm này.

## Vòng đồng bộ ngôn ngữ — thanh tab

- Cả năm tab đã có bản dịch VI và EN. Ca hồi quy điều khiển thứ tự tải cho thấy bản EN đến muộn vẫn kích hoạt sau VI dù lượt EN đã hết hiệu lực. Tách ngôn ngữ đang tải khỏi ngôn ngữ đang hiển thị, và kiểm hiệu lực ngay trước khi kích hoạt bản dịch. Không đổi nhãn, route hay bản dịch phía web.
- Pixel 7 / Expo Go / fixture local: xác nhận mã VI và năm nhãn VI lúc mở app. Đổi từ Hồ sơ theo thứ tự **VI → EN → pseudo → VI**; xác nhận năm nhãn EN và năm nhãn VI sau khi chuyển lại. Lượt 320dp không hoàn tất; lượt kiểm đầy đủ chạy ở kích thước mặc định.
- Ảnh: `tmp/agent-android-clipboard/UX-locale-fixed-vi.png` và `tmp/agent-android-clipboard/UX-locale-fixed-en.png`. Chế độ EN vẫn có một số chuỗi tiếng Việt viết trực tiếp ở Hồ sơ và banner ngoại tuyến; đó là việc dịch nội dung, không phải lỗi lệch trạng thái của thanh tab.
- **6/6 test i18n, 337/337 test mobile đạt**; typecheck cả hai gói và lint provider đạt. Không thử trên production.

## Vòng hồ sơ nhân viên — tab Tôi

- Mã cũ của `ProfileShiftSummary` ghi cứng giờ ca, 22/26 công và 85%, không nhận props hay truy vấn dữ liệu. Giữ nguyên việc gỡ khối này trong worktree; không thay bằng thẻ giả khác.
- Nút Đăng xuất nằm trong footer phía trên thanh tab, tách khỏi phần cuộn. Không thay đổi lệnh đăng xuất hoặc nội dung nghiệp vụ của hàng chờ đồng bộ. Giữ hộp xác nhận và nút hủy.
- Pixel 7 ở kích thước mặc định: khoảng trống giữa nút và tab giảm từ khoảng 260 dp xuống 19 dp. Xác minh nhãn VI/EN, banner ngoại tuyến EN, mở rồi hủy hộp thoại đăng xuất và mở màn đổi mật khẩu; không đăng xuất hay thay mật khẩu. Ảnh: `UX-profile-before-vi.png`, `UX-profile-after-en.png`, `UX-profile-after-signout-en.png` trong `tmp/agent-android-clipboard`.
- Pixel 7, rộng 320dp/chữ 1,3×: màn VI không cắt nhãn, nút nằm phía trên tab (khoảng 14 dp), không có thẻ công nhật. Ảnh `UX-profile-after-vi-320.png`. Chưa xác minh đầy đủ lượt EN ở khung này; lượt chạy lại dừng ở launcher của emulator.
- Phạm vi đủ cho hồ sơ cơ bản: danh tính, trang trại, điểm tháng, ngôn ngữ, đổi mật khẩu, đăng xuất. Chuông và hàng chờ đồng bộ đã có đường vào từ thanh đầu. Cần ưu tiên phân biệt điểm chưa tải/lỗi với 0 điểm thực trong `ProfilePoints`. Tùy chọn thông báo có API riêng nhưng cần quyết định quy tắc cho thông báo nghiệp vụ trước khi thêm vào màn này. Form đổi mật khẩu riêng chưa được dịch trong lượt này.
- **337/337 test mobile đạt**; kiểm kiểu, ESLint các tệp thay đổi và kiểm tra đồng bộ/thiếu bản dịch đạt.

## Cổng kiểm tra Android trước nghiệm thu APK — 09/12/2026

- Mã hiện tại: ESLint toàn bộ `src` không báo lỗi, typecheck đạt, 345/345 test đạt, catalog không thiếu bản dịch và Expo Doctor đạt 20/20. Trong sandbox, `pnpm` không xác minh được chữ ký của bản ghim qua registry; dùng trình kiểm tra đã cài trực tiếp, không tắt xác minh.
- Expo xuất Android release bundle cục bộ thành công, có Hermes bytecode. Bằng chứng: `tmp/sc-android-release-bundle-52d41be1/metadata.json` ở workspace chính. Đây không phải APK đã ký.
- Nút hội thoại trên màn Việc đã kiểm bằng Expo Go ở cỡ mặc định và 320 dp/chữ 130% với fixture. Bấm mở Trợ lý và mở chi tiết việc đều được sau khi cuộn. Chưa xác nhận trên bản standalone.
- EAS Android preview `d1324ebd-5d84-443d-8942-52bb7d8c31b1` ở trạng thái `IN_QUEUE` tại thời điểm kiểm, chưa có APK. Build được gửi trước thay đổi nút hội thoại mới nhất; không dùng nó làm bằng chứng nghiệm thu thay đổi này. Không gửi build thứ hai trong lượt này.

Khi có APK chứa đúng mã hiện tại, dùng Pixel 7 nghiệm thu lần lượt:

1. Tắt hẳn app trước mỗi lần mở: từ icon và từ `smartcattle://home`. Xác nhận logo không che màn đăng nhập khi chưa có phiên; khi đã đăng nhập bằng tài khoản test, xác nhận màn Việc hiển thị và tương tác được.
2. Ở cỡ mặc định và chữ lớn, cuộn màn Việc, mở/đóng Trợ lý rồi mở một hàng việc. Xác nhận nút hội thoại không che nội dung và không xuất hiện ở chi tiết việc; kiểm lại nút **Hỏi AI** ở Hồ sơ bò.
3. Kiểm nhanh phân cấp header/tab, form Đổi mật khẩu và luồng ảnh khi bàn phím đang mở. Không gửi yêu cầu, thay mật khẩu hoặc tạo dữ liệu thật trong lượt smoke test giao diện.

## Đối soát toàn app: bỏ phần thừa rồi sửa lỗi — 09/12/2026

Mốc đối soát: worktree `fix/agent-draft-continuity`, nền `20d1c4dd` cùng thay đổi chưa commit. Đếm theo TypeScript sau khi bỏ `/dev`: 37 tệp trong cây route (gồm layout, entry và fallback), 369 tệp nguồn ngoài test/catalog; 12 feature. Đây là phạm vi rà mã, không phải 37 màn đã qua QA. Đường dẫn được Expo sinh, adapter `.web.ts`, alias trong Metro và mã chỉ dùng trong test phải kiểm riêng trước khi kết luận không dùng.

| Nhóm | Đối soát và quyết định |
|---|---|
| Auth, giới thiệu, vào ca | Xóa route `/dev` và 10 file console. Giữ `utils/biometric.ts`, plugin/SDK native và luồng đăng nhập thật. Bỏ header auth và hook onboarding không còn caller; giữ luồng giới thiệu thực đang sở hữu điều hướng. |
| Việc, lịch, lịch sử, nhập bò | `run/[id]` và `intake/[id]` không còn tải vô hạn khi không có dữ liệu; có trạng thái lỗi, ngoại tuyến và đường quay lại. Lịch/lịch sử không suy ra tháng rỗng từ query lỗi; giữ dữ liệu cache cho đúng tháng và phản ánh việc làm mới. Không đổi endpoint, quyền, lịch hay thao tác gửi. |
| Bò, sức khỏe, nhận diện | Tìm kiếm đàn đã dùng danh sách ảo hóa; giữ bố cục tên chuồng dài từ kiểm thử trước. Cần đối chứng nhánh ngoại tuyến chưa có cache ở bộ chọn bò; các kết luận về camera/độ trễ xử lý phải dùng thiết bị thật, không suy từ mã. |
| Trợ lý, thao tác, vật tư | Bỏ `ProposalCard` cũ không có caller; giữ `HandoffCard` cùng luồng dữ liệu hiện tại. `StepCard` chưa gỡ vì chỉ mục lịch sử báo caller trong khi mã hiện tại không thấy cạnh tương ứng; không dùng kết quả import graph riêng lẻ để kết luận mọi file khác là thừa. |
| Thông báo, yêu cầu, hỗ trợ | Đã đối chiếu các nhánh không có dữ liệu, cache và lỗi; ưu tiên giải quyết cảnh báo rỗng sai ở thông báo/yêu cầu khi offline. Luồng gửi nghiệp vụ, outbox và phân quyền do backend giữ nguyên. |
| Hồ sơ, điểm, tùy chọn | Giữ hành vi đã nghiệm thu trong các phần trước: đề phòng nhầm lỗi điểm với 0, quyền PUSH cấp OS không bị app tự đổi. Không nâng trần chữ toàn cục hay thay thiết kế tablet khi chưa có nghiệm thu tương ứng. |
| Shell, shared UI, i18n, sync | Kiểm header/tab, chạm, IME, nguồn bản dịch và các lối nhập. Thấy hai thanh đầu ở `run/[id]` trên thiết bị; cần xử lý safe area của header thực hiện việc trước khi ẩn header tổng quan. Giữ adapter nền tảng và quy tắc offline/khôi phục phiên đang dùng. |

Pixel 7 / Expo Go / fixture loopback: `/dev` đi vào fallback; hai ID không hợp lệ của `run` và `intake` báo lỗi có thử lại; việc tắm bò hợp lệ vẫn mở. Tháng chưa có cache nhận 503: Lịch và Lịch sử báo lỗi, bấm Thử lại sau khi fixture phục hồi thì Lịch sử hiện tháng rỗng thực. Ảnh và script chạy ở `tmp/agent-android-clipboard/audit-*.png`, `mobile-audit-work-read.ps1` và `work-read-audit-fixture.py` trong workspace chính. Chưa nghiệm thu các thay đổi này trên APK standalone.

### Chốt các lỗi UI có bằng chứng

- Màn thực hiện việc dùng đúng một header. Nhánh lỗi dùng header gọn; các màn theo loại việc giữ header và tiến độ riêng, với safe area ở cấp route. Không đổi thanh tab, biểu mẫu hay hành vi gửi. Pixel 7 xác nhận ở việc tắm bò hợp lệ và một ID không khả dụng.
- Bộ chọn bò, Thông báo và Yêu cầu phân biệt lần tải đầu bị gián đoạn với danh sách rỗng đã tải. Còn cache thì giữ dữ liệu; khi làm mới lỗi không bỏ các hàng cũ hay hàng chờ gửi. Pixel 7 ngắt HTTP giả lập: Thông báo giữ kết quả rỗng đã lưu, Yêu cầu chưa có cache báo cần mạng, tìm mã bò mới báo cần mạng và danh sách tải lại được khi API hồi phục. Ba unit test kiểm cả cache, lỗi và truy vấn bị tạm dừng.
- Bộ chọn bò trên Android tránh bàn phím trong cùng cửa sổ của màn quét. Trước khi sửa, Gboard che ô tìm và kết quả; sau khi sửa trên Pixel 7, mép dưới ô tìm và hàng QA-14 lần lượt ở 1229 px và 1387 px, đều cao hơn mép trên bàn phím ở 1517 px. Back lần đầu chỉ ẩn bàn phím; chọn hàng đóng bộ chọn và gắn đúng bò. Kiểm bằng Expo Go với fixture, không gửi hay ghi dữ liệu; iOS giữ cách mở cũ, chưa nghiệm thu trên thiết bị iOS.

### APK preview: kiểm lại splash và deep link

EAS preview `d1324ebd-5d84-443d-8942-52bb7d8c31b1` đã hoàn tất. APK SHA-256: `A758B819BC02E5D373B285B885E02427CE661B490B067529A49E0F17CF6FCE14`. Cài đè trên Pixel 7 (giữ phiên đã đăng nhập); tắt hẳn tiến trình trước từng lượt. Android báo `LaunchState: COLD` cho cả MainActivity với intent launcher và `smartcattle://home`. Ảnh sau khi ổn định và cây UI cùng xác nhận màn Việc hiển thị, không còn bị logo che. Không đo thời gian mở app từ các ảnh này, không đăng xuất hay thử lại nhánh chưa có phiên. Ảnh cục bộ: `tmp/agent-android-clipboard/apk-d1324-launcher-settled.png` và `apk-d1324-deep-home-settled.png`.

Mã sau đợt đối soát: 348/348 test, ESLint, typecheck, đồng bộ và đủ bản dịch, Expo Doctor 20/20 và export Android Hermes cục bộ. APK preview trên được tạo trước đợt đối soát; các lượt Expo Go có fixture không thay cho nghiệm thu toàn APK sau khi gộp code. Không gửi build mới.
