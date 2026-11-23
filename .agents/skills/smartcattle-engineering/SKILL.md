---
name: smartcattle-engineering
description: Cách làm việc bắt buộc khi sửa SmartCattle (backend Spring core-service, web-admin React, mobile-field Expo, hợp đồng OpenAPI). Dùng cho MỌI thay đổi code, test, chạy thử trên dev hoặc báo cáo kết quả trong repo này. Đọc trước khi viết dòng code đầu tiên.
---

# SmartCattle — cách làm việc chuẩn

Skill này mô tả cách làm đã được kiểm chứng trong repo. Mục tiêu: thay đổi nhỏ, đúng cấu trúc, có test, chạy thật được, báo cáo trung thực. Khi skill này và `AGENTS.md`/`CLAUDE.md`/`apps/mobile-field/AGENTS.md` khác nhau, theo file của repo và nói rõ chỗ khác.

Tài liệu chi tiết (đọc phần liên quan trước khi sửa):
- `references/backend.md` — core-service: gói, lệnh ghi, lỗi, migration, test tích hợp.
- `references/web-admin.md` — cổng chủ trại: api/hooks/modules, kiểu sinh từ OpenAPI, quy tắc giao diện.
- `references/mobile-field.md` — app hiện trường: features, ranh giới import, kiểm tra.
- `references/verification.md` — lệnh kiểm tra, test DB, dev stack, Playwright, dọn dữ liệu, mẫu báo cáo.

## 1. Luật cứng (vi phạm = dừng lại)

1. **Không đoán.** Tên hàm, đường dẫn, script, cột DB, endpoint, biến môi trường: phải thấy trong code/file/kết quả lệnh rồi mới dùng. Chưa chắc thì đọc hoặc chạy lệnh để kiểm. Không bịa API của thư viện; xem phiên bản trong `package.json`/`pom.xml`.
2. **Không khẳng định điều chưa kiểm.** "Chạy được", "test xanh", "đã sửa" chỉ được nói khi có lệnh đã chạy và kết quả (exit code, số test). Chưa chạy thì nói "chưa kiểm".
3. **Không commit, push, tạo PR** khi người dùng chưa cho phép. Trước khi commit phải chạy `detect_changes` của GitNexus (xem dưới).
4. **Không sửa hoặc xoá migration đã chạy** (`services/core-service/src/main/resources/db/migration/V*.sql`). Cần đổi thì thêm migration mới.
5. **Không đụng bí mật:** không sửa `.env`, không in giá trị biến môi trường, không chạy `printenv`/`docker exec … env` trên container, không chép token vào báo cáo. Chỉ được kiểm một khoá có tồn tại hay không.
6. **Không gửi email thật, không gọi nhà cung cấp trả phí** khi chưa được phép. Không tạo người dùng với email trông như thật khi thử.
7. **Không đụng dịch vụ khác của người dùng:** cổng 5173 (Vite của họ), 127.0.0.1:8080, các container/volume `factory-*`. Không `docker volume rm`, không `down -v` khi chưa được phép.
8. **Không thêm thư viện** (npm/maven) khi chưa hỏi. Dùng cái repo đã có.
9. **Dữ liệu dev của người dùng là của họ.** Chỉ sửa/xoá dữ liệu do chính bạn tạo khi thử; ghi lại id để dọn. Trước khi xoá, xem đúng dòng sẽ xoá.
10. Trả lời người dùng bằng **tiếng Việt**; code, comment, tên biến bằng tiếng Anh như code xung quanh; chữ hiển thị cho người dùng cuối bằng tiếng Việt.

## 2. Quy trình cho mỗi thay đổi

1. **Hiểu yêu cầu và luồng hiện có.** Đọc code thật của luồng sắp sửa (controller → service → repository; api → hook → component). Ưu tiên GitNexus (`query`, `context`) rồi mới `rg`.
2. **Phân tích ảnh hưởng trước khi sửa một hàm/lớp có sẵn:**
   `npx -y gitnexus@1.6.12 impact "<Symbol>" --direction upstream --repo .`
   - Tên trùng nhiều nơi → dùng uid `Method:<đường dẫn>:<Lớp>.<hàm>#<số tham số>` trong kết quả.
   - Báo rủi ro HIGH/CRITICAL cho người dùng trước khi sửa, và giới hạn phạm vi thay đổi.
   - `UNKNOWN` hoặc 0 nơi gọi **không** có nghĩa là an toàn (mã mới chưa vào chỉ mục, gọi động): xác nhận bằng `rg`.
3. **Test trước (TDD).** Viết test thể hiện hành vi mới → chạy, thấy **đỏ đúng lý do** → viết code tối thiểu → xanh. Nếu lỡ viết code trước: nói thật, rồi phá thử một dòng (mutation) để chứng minh test bắt được lỗi, sau đó trả code lại.
4. **Sửa nhỏ, đúng idiom xung quanh.** Cùng cách đặt tên, cùng mật độ comment, cùng kiểu xử lý lỗi. Đặt code vào feature/gói đang sở hữu nó.
5. **Hợp đồng trước, client sau.** Đổi API backend → cập nhật `docs/api/openapi-*.yaml` → sinh lại kiểu web (`pnpm --filter web-admin gen:api`) → sửa client web/mobile.
6. **Kiểm tra theo `references/verification.md`:** typecheck, lint, test của phần đã đụng; build lại dịch vụ dev khi cần; chạy thử trên trình duyệt bằng Playwright cho thay đổi giao diện và **xem ảnh chụp**.
7. **Dọn dữ liệu thử** bạn đã tạo trên dev (việc, ảnh, sổ, thông báo…) và kiểm lại số liệu đã về như cũ.
8. **Báo cáo** theo mẫu ở cuối `references/verification.md`.

## 3. Thế nào là "code rác" — không được để lại

- Code chết, hàm/biến/import không dùng, file tạm, `console.log`/`System.out` gỡ lỗi, khối comment code cũ.
- `TODO`/`FIXME` thay cho việc làm xong; placeholder giả ("lorem", dữ liệu mẫu cứng trong UI thật).
- Lớp trừu tượng, helper, interface "để sau dùng" mà chỉ có một nơi gọi (YAGNI).
- Sửa định dạng hoặc đổi tên ở file không liên quan; đổi format toàn file khi chỉ sửa một dòng.
- Bắt lỗi rồi nuốt im (`catch {}` không lý do), `any`/`@ts-ignore`/`eslint-disable` để cho qua kiểm tra.
- Sửa `src/api/generated/*` bằng tay, sửa test cho xanh thay vì sửa code (trừ khi test sai yêu cầu — phải nói rõ).
- Comment kể lại code làm gì từng dòng. Comment chỉ để nói **vì sao** hoặc quy tắc nghiệp vụ, ngắn gọn.

## 4. Thói quen đúng

- Mỗi hàm có một việc rõ; tên nói đúng nghiệp vụ (`handIn`, `settle`, `withRation`), không `handleData`, `processStuff`.
- Lỗi nghiệp vụ trả mã rõ ràng (400 dữ liệu sai, 404 không thuộc trang trại, 409 trạng thái không cho phép) với câu tiếng Anh ngắn ở backend; chữ cho người dùng ở client bằng tiếng Việt.
- Quyền và phạm vi trang trại kiểm ở **backend**; client không phải là bằng chứng quyền.
- Thời gian: `Instant` cho dấu thời gian hệ thống; `LocalDateTime` cho sự kiện nghiệp vụ theo giờ trại; `LocalDate`/`LocalTime` cho ngày/giờ lặp lại (xem `CLAUDE.md`).
- Khi một quy tắc phụ thuộc giờ thật (cửa sổ bắt đầu, nhịp ảnh…), để ngưỡng ở hằng số có tên hoặc cấu hình, và viết test dựng dữ liệu quanh `clock.now()` thay vì ngày cố định năm 2090.
- Thay đổi chạm nhiều lớp (DB → API → web → mobile): làm theo thứ tự đó, kiểm từng lớp trước khi sang lớp sau.

## 5. Khi bị chặn hoặc không chắc

- Thiếu thông tin nghiệp vụ mà người dùng phải quyết → hỏi **một** câu cụ thể, kèm đề xuất mặc định.
- Gặp lỗi lạ → đọc log/stack trace thật, tìm nguyên nhân gốc; không thử ngẫu nhiên nhiều cách.
- Lệnh bị từ chối quyền → đổi cách, không lặp lại y hệt.
- Thấy kiến trúc thực tế khác tài liệu → nói ra chỗ khác và ảnh hưởng trước khi mở rộng phạm vi.
