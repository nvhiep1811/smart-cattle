# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Users

Khách tìm hiểu SmartCattle và đăng ký sử dụng. Chủ trại điều hành các trại mình có quyền quản lý. Quản trị viên nền tảng có khu vực riêng để xử lý hỗ trợ và quản lý hệ thống. Nhân viên làm việc tại chuồng chủ yếu dùng ứng dụng hiện trường.

## Product Purpose

Giúp chủ trại theo dõi đàn bò, phân công nhân viên và đối chiếu kết quả ghi nhận từ hiện trường. Người quản lý cần biết dữ liệu thuộc trại nào, thời điểm nào và ai chịu trách nhiệm.

## Positioning

Quyết định quản lý dựa trên hồ sơ từng con, lịch sử chăm sóc và công việc thực tế. Trợ lý giúp tra cứu và chuẩn bị đề xuất; người có quyền quyết định có thực hiện hay không.

## Operating Context

Phân biệt trang giới thiệu, đăng ký và xác thực với cổng chủ trại và cổng quản trị. Người dùng có thể chuyển trại, so sánh nhiều dòng dữ liệu, lọc báo cáo và quay lại sau khi phiên đăng nhập hết hạn.

## Capabilities and Constraints

- Cổng chủ trại quản lý chuồng, đàn bò, nhân sự, công việc, kho, tài khoản và gói dịch vụ. Phân biệt số liệu từng trại với hạn mức của chủ tài khoản.
- Khu vực quản trị không phải một trại khác trong danh sách chuyển trại. Quyền do máy chủ quyết định.
- Tách bản nháp khỏi kết quả đã ghi, đơn chờ thanh toán khỏi giao dịch thành công và dữ liệu trống khỏi lỗi tải.
- Trên trang giới thiệu, chỉ nêu khả năng đã có bằng chứng. Không mô tả sàng lọc ảnh như chẩn đoán bệnh.

## Brand Commitments

SmartCattle dùng tiếng Việt và tiếng Anh nhất quán với ứng dụng hiện trường. Nêu rõ đối tượng, hành động và hệ quả; tránh mã lỗi nội bộ và cách dịch từng chữ.

## Evidence on Hand

Đối chiếu `src/routes` với các khu vực `src/modules/marketing`, `src/modules/auth`, `src/modules/tenant` và `src/modules/platform`. Dữ liệu minh họa không chứng minh hiệu quả vận hành.

## Product Principles

1. Xác định rõ phạm vi dữ liệu trước khi so sánh hoặc sửa.
2. Cho người dùng xem lại các thay đổi quan trọng và kết quả thực hiện.
3. Khi một phần tải lỗi, giữ phần dữ liệu còn dùng được; chỉ thử lại phần lỗi.

## Accessibility & Inclusion

Mọi thao tác chính cần dùng được bằng bàn phím, có tên dễ hiểu và vị trí focus rõ. Giữ ngữ nghĩa tiêu đề, nhãn biểu mẫu, tiêu đề cột và đơn vị khi thu hẹp cửa sổ. Kiểm tra tiếng Việt và tiếng Anh ở cả hai giao diện sáng, tối.
