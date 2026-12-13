# Product

<!-- impeccable:product-schema 1 -->

## Platform

adaptive

## Users

Người làm việc tại trại bò thịt dùng điện thoại Android hoặc iPhone để xem việc được giao và ghi nhận tình trạng từng con. Ứng dụng ưu tiên tư cách nhân viên còn hiệu lực khi chọn trại. Không suy ra quyền thao tác chỉ từ chức danh trên hồ sơ.

## Product Purpose

Giúp nhân viên biết việc tiếp theo, tìm đúng con bò và báo lại kết quả ngay tại chuồng. Sau khi gửi, họ cần biết bản ghi đã tới hệ thống hay vẫn đang chờ đồng bộ hoặc chờ chủ trại duyệt.

## Positioning

Công việc, hồ sơ bò, số đo và ảnh chụp gắn với cùng bối cảnh trang trại. Không cần chép lại mã bò khi chuyển từ hồ sơ sang một thao tác đã có đủ thông tin.

## Operating Context

Một ca làm có thể bị ngắt khi chuyển sang camera, từ chối quyền truy cập, mất mạng hoặc nhận thông báo. Khi quay lại, ưu tiên giữ nội dung chưa gửi và chỉ rõ dữ liệu thuộc trại nào.

## Capabilities and Constraints

- Xem việc, tra cứu bò, ghi thông số, chụp ảnh, trao đổi hỗ trợ và dùng trợ lý theo quyền được cấp.
- Chỉ hứa lưu ngoại tuyến với thao tác có hỗ trợ đồng bộ. Phân biệt lưu trên máy, đã gửi và đã duyệt.
- Kết quả sàng lọc ảnh da không phải chẩn đoán thú y. Ảnh không phù hợp khác với ảnh không phát hiện dấu hiệu viêm da nổi cục. Không suy ra bò hoàn toàn khỏe mạnh.
- Trợ lý cần hỏi lại thông tin còn thiếu. Một đề xuất chưa phải là thay đổi đã thực hiện.

## Brand Commitments

SmartCattle dùng từ quen thuộc tại trại. Nói rõ việc vừa xảy ra và người dùng có thể làm gì tiếp theo, bằng tiếng Việt hoặc tiếng Anh theo lựa chọn của họ.

## Evidence on Hand

Đối chiếu luồng thực tế trong `src/features`, cách chọn trại trong `src/features/auth/hooks/profile.ts` và bộ thành phần trong `src/components/ui`. Ảnh hồi quy Android không thay cho nghiệm thu iOS.

## Product Principles

1. Xác định đúng trại, bò và việc trước khi ghi.
2. Cho phép kiểm tra lại nội dung trước khi xác nhận.
3. Khi bị gián đoạn, hướng dẫn tiếp tục mà không gửi trùng.

## Accessibility & Inclusion

Giữ đủ dấu tiếng Việt, đơn vị đo và tên thao tác khi tăng cỡ chữ. Người dùng VoiceOver và TalkBack cần nghe được tên thao tác, trạng thái và số lượng thật. Không truyền đạt kết quả chỉ bằng màu hoặc rung.
