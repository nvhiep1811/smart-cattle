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

<!-- impeccable:design-map -->

Name: SmartCattle Field
Colors: primary: brand #00875a; neutral: ink #111412; error: danger #be123c; primary: brand-ink #00704a; neutral: surface #ffffff; neutral: fill #f3f4f3; neutral: line #e6e8e6
Spacing: gap 8px, inset 16px
Radius: secondary 12px, field 14px, card 16px
North Star: "Sổ tay hiện trường"
Don't:

- Don't Để mất chữ cuối, dấu tiếng Việt hoặc đơn vị vì cố giữ chiều cao cố định.
- Don't Dùng ảnh trình duyệt làm bằng chứng đã kiểm tra bố cục native.
  Do:
- Do Thử “Cập nhật thông số”, “Chụp lại” và bản tiếng Anh ở khổ hẹp, chữ lớn và khi bàn phím mở.
- Do So sánh 1, 11, 12 và 99+ theo cả hai trục trên thiết bị hoặc trình giả lập tương ứng.
  Map: src/theme/colors.ts
  Map: src/constants/typography.ts
  Map: src/theme/responsive.ts
  Full: .impeccable/design-full.md (read a section when you need its detail)
