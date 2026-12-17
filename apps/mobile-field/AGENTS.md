# Hướng Dẫn Coding Agent — SmartCattle Mobile Field

Tài liệu này là chỉ dẫn hành động bắt buộc cho AI coding agent khi làm việc trong `apps/mobile-field/`.

## 1. Phạm Vi Ứng Dụng & Phân Quyền

- Đây là ứng dụng Expo di động dành riêng cho **nhân viên hiện trường (field worker)**.
- **Không** đưa màn hình, tính năng quản trị của superadmin hoặc chủ trang trại vào app này (các đối tượng đó dùng ứng dụng khác).
- **Backend là nơi duy nhất có thẩm quyền xác thực quyền hạn và phạm vi trang trại.** Dữ liệu gửi từ client (như header `X-Farm-Id` hoặc thông tin người dùng) không được xem là bằng chứng cấp quyền.

## 2. Kiến Trúc & Ranh Giới Module

- **Đọc [docs/architecture.md](docs/architecture.md) trước khi thay đổi kiến trúc hoặc thêm feature.**
- **Ranh giới Import:**
  - **Trong cùng feature:** Luôn import trực tiếp file nội bộ (ví dụ: `from '../hooks/useCattleList'`), không import vòng qua `index.ts` của chính feature đó.
  - **Từ `src/app/` hoặc feature khác:** Chỉ import qua Public API tại `src/features/<feature>/index.ts` (`from '@/features/<feature>'`). Tuyệt đối không deep-import vào file con nội bộ.
  - **Shared UI (`src/components/ui/`):** Phải hoàn toàn độc lập, không phụ thuộc và không được phép import bất kỳ symbol nào từ `features/`.
  - **Nguyên tắc đóng gói:** Chỉ export qua feature `index.ts` những symbol thực sự cần dùng bên ngoài (screen cho route, hook/type công khai cho feature khác hoặc provider).
- **Quy ước Barrel File:**
  - Khi module có consumer bên ngoài (`src/app/` hoặc feature khác), đó là nhu cầu tạo Public API tại `src/features/<feature>/index.ts`.
  - Không tạo `index.ts` cho các thư mục con `components/`, `hooks/`, `utils/` nếu không có nhu cầu thực tế; ưu tiên import trực tiếp file.

## 3. Khám Phá Mã Nguồn & Nguyên Tắc Sửa Đổi

- **Khám phá mã nguồn:** Ưu tiên dùng công cụ graph code intelligence nếu môi trường có sẵn (như `codebase-memory-mcp` với `search_graph`, `trace_path`, `get_code_snippet`, `query_graph`, `get_architecture` hoặc GitNexus) để hiểu luồng, tìm callers và phân tích ảnh hưởng. Khi công cụ graph không sẵn có hoặc không tìm đủ (như chuỗi ký tự literal, cấu hình hoặc dynamic call), sử dụng `rg` / `grep` để định vị mã nguồn.
- **Không vượt phạm vi:** Không tự ý thay đổi giao diện, cấu trúc route, hợp đồng API (API contract), nghiệp vụ, quyền truy cập hoặc dependencies ngoài yêu cầu được giao.
- **Nếu phát hiện xung đột kiến trúc:** Nếu kiến trúc mã nguồn hiện tại khác tài liệu hoặc yêu cầu buộc phải thay đổi kiến trúc, phải nêu rõ điểm khác biệt và phân tích ảnh hưởng (blast radius) trước khi mở rộng phạm vi thực hiện.

## 4. Kiểm Tra & Báo Cáo

- Luôn đọc `apps/mobile-field/package.json` và xác nhận script tồn tại trước khi chạy lệnh; không tự đoán tên script.
- Chạy các kiểm tra sẵn có phù hợp từ thư mục `apps/mobile-field/`:
  - `pnpm --filter mobile-field typecheck` (`tsc --noEmit`)
  - `pnpm --filter mobile-field lint` (`expo lint`)
  - `pnpm --filter mobile-field test` (`node --test 'src/__tests__/*.test.ts'`)
  - `pnpm --filter mobile-field exec expo export --platform ios` (chọn nền tảng cụ thể `ios`, `android` hoặc `web` khi cần kiểm tra đóng gói bundle, không dùng placeholder)
- Báo cáo chính xác lệnh đã chạy, kết quả thực tế (exit code) và ghi rõ các giới hạn chưa kiểm tra được (ví dụ: native runtime, cảm biến camera thực tế trên thiết bị vật lý). Không khẳng định thành công nếu chưa chạy lệnh kiểm chứng.
