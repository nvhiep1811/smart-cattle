---
name: SmartCattle Field
description: Sổ tay hiện trường cho Android và iOS
colors:
  brand: '#00875a'
  brand-ink: '#00704a'
  ink: '#111412'
  surface: '#ffffff'
  fill: '#f3f4f3'
  line: '#e6e8e6'
  danger: '#be123c'
typography:
  display:
    fontSize: '34px'
    fontWeight: 700
    lineHeight: '41px'
  title:
    fontSize: '22px'
    fontWeight: 600
    lineHeight: '28px'
  headline:
    fontSize: '17px'
    fontWeight: 600
    lineHeight: '22px'
  body:
    fontSize: '17px'
    fontWeight: 400
    lineHeight: '22px'
  label:
    fontSize: '15px'
    fontWeight: 600
    lineHeight: '20px'
rounded:
  secondary: '12px'
  field: '14px'
  card: '16px'
spacing:
  gap: '8px'
  inset: '16px'
components:
  button-primary:
    backgroundColor: '{colors.brand}'
    textColor: '{colors.surface}'
    rounded: '{rounded.card}'
    padding: '8px 12px'
  button-secondary:
    backgroundColor: '{colors.fill}'
    textColor: '{colors.ink}'
    rounded: '{rounded.secondary}'
    padding: '8px 16px'
  field:
    backgroundColor: '{colors.surface}'
    rounded: '{rounded.field}'
    padding: '12px 16px'
  card:
    backgroundColor: '{colors.surface}'
    rounded: '{rounded.card}'
    padding: '16px'
  tab-active:
    textColor: '{colors.brand-ink}'
  count:
    backgroundColor: '{colors.brand}'
    textColor: '{colors.surface}'
---

# Design System: SmartCattle Field

## Overview

**Creative North Star: "Sổ tay hiện trường"**

Mở hồ sơ là thấy mã bò và việc cần làm. Đặt số đo cạnh đơn vị, thời điểm cạnh lần ghi. Giữ nút thao tác gần thông tin mà nút đó sẽ thay đổi.

Khi chụp ảnh, để người dùng xem lại vùng da trước khi quyết định chụp lại hay cập nhật thông số. Khung kết quả phải đọc được trên cả ảnh sáng và ảnh tối.

**Key Characteristics:**

- Một hành động chính dễ nhận ra.
- Nhãn ngắn, đủ dấu và đơn vị.
- Trạng thái gửi, chờ duyệt và lỗi có lời giải thích.

## Colors

Dùng các vai trò màu trong `src/theme/colors.ts`. Bảng trên mô tả nền sáng của app hiện tại.

### Primary

- **Xanh SmartCattle** (brand) dành cho nút chính; xanh đậm (brandInk) dành cho chữ tương tác trên nền sáng.
- **Đỏ cảnh báo** (danger) đi cùng nội dung lỗi. Không dùng màu đỏ để biểu thị mọi trạng thái chưa hoàn tất.

### Neutral

- **Trắng** (surface) cho thẻ và ô nhập, **xám lá nhạt** (fill) cho nút phụ, **đen ánh lá** (ink) cho nội dung.

## Typography

Dùng phông hệ thống và các vai trò trong `src/constants/typography.ts`. Cỡ ở đầu tệp là số đo tham chiếu cho bản xem trước, không phải CSS để áp thẳng lên React Native. Tiêu đề lớn 34/41, tiêu đề nhóm 22/28, nội dung 17/22, nút chính 17/22 đậm vừa. Dùng `iosText` để giữ khoảng dòng khi co giãn.

Không khắc phục tràn chữ bằng cách tắt tăng cỡ chữ toàn màn. Với thành phần có giới hạn 1,2 lần, vẫn thử cỡ hệ thống 1,3 lần và đọc hết nhãn thực tế.

## Layout

`src/theme/responsive.ts` lấy khung 390 × 844 làm mốc. `useDesign` tính theo vùng an toàn, hệ số 0,74–1,15; trên 540 đơn vị, giới hạn cột đọc ở 500 khi dùng contentMaxWidth. Trừ phần bàn phím và thanh tác vụ để cuộn tới dòng cuối.

Kiểm tra vùng chạm tối thiểu 48 × 48 dp trên Android và 44 × 44 pt trên iOS. Để thao tác quay lại của hệ điều hành hoạt động, kể cả khi đang mở bảng trượt.

## Elevation & Depth

Thẻ nền trắng có viền mảnh, bóng mờ nhẹ (độ mờ 0,04; lệch xuống 2; bán kính 6 tại tỉ lệ gốc). Bảng trượt che nền, không che cách đóng.

## Shapes

Bo góc thẻ và nút chính 16, ô nhập 14, nút phụ 12. Số đếm một chữ số dùng hình tròn; từ hai chữ số dùng viên thuốc để hai đầu không ép vào chữ.

## Components

- **PrimaryButton**: cao tối thiểu max(48, u(56)). Khi bận, chặn gửi lặp. Lỗi toàn màn dùng nút xanh; lỗi cục bộ dùng InlineRetryButton nền trong suốt.
- **SecondaryButton**: nền nhạt, cao tối thiểu max(48, u(46)). Căn giữa cả cụm biểu tượng và nhãn. Nếu thiếu chỗ, phân lại chiều rộng trước khi tách hàng.
- **TextField và Card**: nhãn luôn đọc được khi đã nhập. Viền lỗi kèm hướng sửa. Thẻ đệm 16, danh sách sát mép có thể bỏ đệm.
- **TabBar và CountBadge**: tab hiện tại dùng xanh đậm và chữ đậm vừa. Ẩn số 0; trên 99 hiện 99+ nhưng trình đọc màn hình nghe số thật từ nút cha. Không áp bù quang học của Android lên iOS.

## Do's and Don'ts

### Do:

- **Do** Thử “Cập nhật thông số”, “Chụp lại” và bản tiếng Anh ở khổ hẹp, chữ lớn và khi bàn phím mở.
- **Do** So sánh 1, 11, 12 và 99+ theo cả hai trục trên thiết bị hoặc trình giả lập tương ứng.

### Don't:

- **Don't** Để mất chữ cuối, dấu tiếng Việt hoặc đơn vị vì cố giữ chiều cao cố định.
- **Don't** Dùng ảnh trình duyệt làm bằng chứng đã kiểm tra bố cục native.
