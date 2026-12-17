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

<!-- impeccable:design-map -->

Name: SmartCattle Web
Colors: primary: brand #00875a; neutral: ink #111827; error: danger #be123c; primary: brand-hover #00704a; primary: brand-soft #d8f1e3; neutral: surface #ffffff; neutral: ground #f8faf8 (+1 more in the sidecar)
Spacing: gap 8px, group 16px, inset 24px
Radius: control 12px, button 16px, card 24px, shell 36px
North Star: "Bàn điều hành trang trại"
Don't:

- Don't Hiện số 0 khi chưa tải được dữ liệu.
- Don't Dùng màu hoặc hiệu ứng rê chuột làm dấu hiệu duy nhất cho một thao tác.
  Do:
- Do Ghi rõ hạn mức theo trại hay tài khoản, theo tháng hay toàn kỳ; khi vượt mức, giải thích thay vì chỉ tô đỏ.
- Do Kiểm tra thứ tự Tab, focus, tên dài và độ tương phản chữ thường tối thiểu 4,5:1 ở cả hai giao diện.
  Map: src/styles/index.css
  Map: src/layouts/AppLayout.tsx
  Map: src/components/ui/classes.ts
  Full: .impeccable/design-full.md (read a section when you need its detail)
