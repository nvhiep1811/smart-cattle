---
name: SmartCattle Web
description: Giao diện quản lý trang trại, quản trị nền tảng và giới thiệu SmartCattle
colors:
  brand: '#00875a'
  brand-hover: '#00704a'
  brand-soft: '#d8f1e3'
  ink: '#111827'
  surface: '#ffffff'
  ground: '#f8faf8'
  line: '#e4e4e7'
  danger: '#be123c'
typography:
  title:
    fontSize: '24px'
    lineHeight: '32px'
    fontWeight: 900
  headline:
    fontSize: '18px'
    lineHeight: '28px'
    fontWeight: 700
  label:
    fontSize: '14px'
    lineHeight: '20px'
    fontWeight: 700
rounded:
  control: '12px'
  button: '16px'
  card: '24px'
  shell: '36px'
spacing:
  gap: '8px'
  group: '16px'
  inset: '24px'
components:
  button-action:
    backgroundColor: '{colors.ink}'
    textColor: '{colors.surface}'
    rounded: '{rounded.button}'
    padding: '14px 16px'
  button-brand:
    backgroundColor: '{colors.brand}'
    textColor: '{colors.surface}'
    rounded: '{rounded.button}'
    padding: '14px 16px'
  button-secondary:
    backgroundColor: '{colors.surface}'
    textColor: '{colors.ink}'
    rounded: '{rounded.button}'
  button-ghost:
    textColor: '{colors.brand-hover}'
    rounded: '{rounded.button}'
  button-danger:
    backgroundColor: '{colors.danger}'
    textColor: '{colors.surface}'
    rounded: '{rounded.button}'
  field:
    height: '44px'
    rounded: '{rounded.control}'
  card:
    backgroundColor: '{colors.surface}'
    rounded: '{rounded.card}'
    padding: '24px'
  badge:
    backgroundColor: '{colors.brand-soft}'
    textColor: '{colors.brand-hover}'
  navigation:
    backgroundColor: '{colors.brand}'
    textColor: '{colors.surface}'
---

# Design System: SmartCattle Web

## Overview

**Creative North Star: "Bàn điều hành trang trại"**

Người quản lý cần nhìn ra trại đang chọn, khoảng thời gian và việc cần xử lý trước khi đọc từng con số. Đặt thao tác cạnh nhóm dữ liệu mà nó tác động. Khi lọc danh sách, giữ rõ điều kiện đang áp dụng.

Trang giới thiệu có thể dành chỗ cho hình ảnh. Trong cổng chủ trại và khu quản trị, ưu tiên so sánh số liệu, đọc trạng thái và hoàn tất công việc bằng bàn phím.

**Key Characteristics:**

- Có điểm tựa khi chuyển trại hoặc đổi phạm vi xem.
- Nút tạo mới khác nút gửi biểu mẫu.
- Cùng ngữ nghĩa trên nền sáng và tối.

## Colors

Bảng trên lấy giao diện sáng làm mốc. Dùng biến ngữ nghĩa trong `src/styles/index.css` khi triển khai, kể cả khi hai biến tình cờ cùng màu.

### Primary

- **Xanh SmartCattle** (brand) nhấn thao tác tạo mới. Màu chữ đi cùng là on-brand. Khi chuyển tối, brand đổi sang xanh sáng, còn brand-header giữ nền xanh đậm.
- **Đỏ cảnh báo** (danger) cho lỗi hoặc bước xác nhận có hậu quả. Luôn kèm chữ mô tả.

### Neutral

- **Đen ánh xanh** (ink) cho nội dung, **trắng** (surface) cho thẻ, **trắng ánh lá** (ground) cho nền trang. Nút gửi dùng action và on-action, không lấy màu chữ thay cho màu hành động.
- Trang giới thiệu và biểu mẫu bên trong dùng nhóm màu marketing riêng. Không lấy màu cố định của trang giới thiệu cho bảng dữ liệu.

## Typography

Dùng phông hệ thống từ nhóm sans và display, có Be Vietnam Pro trong danh sách dự phòng. Tiêu đề trang 24/32 đậm 900, tiêu đề thẻ 18/28 đậm 700, nhãn nút vừa 14/20 đậm 700. Phần mô tả ngắn 12/16 không thay thế nhãn. Giữ số liệu và đơn vị cùng nhau khi xuống dòng.

## Layout

Trong `src/layouts/AppLayout.tsx`, từ mốc md (48rem) thanh bên có thể thu từ 16rem còn 76px; dưới mốc này mở thành ngăn phủ. Cho nhóm thao tác xuống hàng trước khi cắt nhãn. Ở bảng rộng, giữ tiêu đề cột và giới hạn cuộn ngang trong vùng bảng.

## Elevation & Depth

Thẻ thường dùng viền mảnh. Bóng của khung ngoài (0 25px 50px -12px rgba(2,44,34,0.1)) không áp cho từng dòng. Trên dải xanh, mục đang chọn có lớp sáng nhẹ. Tôn trọng tùy chọn giảm chuyển động.

## Shapes

Ô nhập và nút gọn bo 12px, nút vừa 16px, thẻ 24px, khung ngoài 36px. Badge hình viên thuốc dành cho trạng thái ngắn, không thay nhãn nút.

## Components

- **Button**: theo `src/components/ui/classes.ts`. Dùng action để gửi, brand để tạo, secondary cho lựa chọn phụ, ghost cho thao tác nhẹ và danger cho xác nhận phá hủy. Cỡ vừa có đệm 14 × 16px, khoảng cách biểu tượng 8px. Giữ viền focus 2px cách nút 2px.
- **Input**: cao 44px, đệm ngang 12px. Khi focus có viền và quầng; khi lỗi dùng aria-invalid và lời hướng dẫn có liên kết với trường nhập.
- **Card**: đệm 24px, cách nhóm 16px. Dùng flush cho bảng sát mép, giữ đệm tiêu đề.
- **Badge và điều hướng**: trạng thái có chữ, có thể thêm chấm. Mục đang chọn phải nhận ra được cả khi thanh bên thu gọn. Đóng ngăn điều hướng cần trả focus về nút mở.

## Do's and Don'ts

### Do:

- **Do** Ghi rõ hạn mức theo trại hay tài khoản, theo tháng hay toàn kỳ; khi vượt mức, giải thích thay vì chỉ tô đỏ.
- **Do** Kiểm tra thứ tự Tab, focus, tên dài và độ tương phản chữ thường tối thiểu 4,5:1 ở cả hai giao diện.

### Don't:

- **Don't** Hiện số 0 khi chưa tải được dữ liệu.
- **Don't** Dùng màu hoặc hiệu ứng rê chuột làm dấu hiệu duy nhất cho một thao tác.
