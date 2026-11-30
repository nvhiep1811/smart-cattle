# Tự lưu nháp và vuốt chuyển bước (app hiện trường)

Ngày: 29/11/2026 · Trạng thái: đã duyệt, chưa làm · Phạm vi: `apps/mobile-field` (không đổi backend, không đổi API)
· Liên quan: `docs/superpowers/specs/2026-11-29-nop-viec-design.md` (khuôn chung, không có bước Xem lại)

## 1. Vấn đề

- Mỗi bước chỉ được lưu lên server khi bấm **Tiếp**. Thứ đang nhập dở (Còn/Hết thức ăn, số bao, lý do lệch khẩu
  phần, số/ghi chú/Đã làm ở màn theo bước) chỉ nằm trong state của màn hình.
- Bấm ‹ ở bước 1 là rời màn: mọi thứ chưa Tiếp bị mất. Ảnh không mất (đã lưu vào máy và gửi ngay khi chụp).
- Muốn xem bước trước/sau phải bấm nút; không vuốt được.

## 2. Nguyên tắc (theo các app nghiệp vụ hiện trường)

1. **Tự lưu, không có nút Lưu.** Mỗi thay đổi ghi ngay vào máy (chạy cả khi mất mạng), rồi đẩy lên server khi chuyển
   bước hoặc rời màn.
2. **‹ không bao giờ xoá dữ liệu.** Giữa luồng: lùi một bước. Bước 1: về màn việc, bản nháp giữ nguyên.
3. **Mở lại là tiếp đúng chỗ dở**: đúng bước, đủ giá trị đã nhập.
4. **Chỉ Nộp là hành động dứt khoát.** Không có hộp "Bạn có chắc muốn thoát?".
5. **Vuốt = lật trang**: về bước trước luôn được; sang bước sau chỉ khi bước hiện tại đủ (đúng luật của nút Tiếp);
   không bao giờ nộp bằng vuốt.
6. Ít chữ: không thêm dòng "Đã lưu" (tuỳ chọn: một dấu ✓ nhỏ, không chữ).

## 3. Bản nháp

```ts
// utils/stepDraft.ts (thuần, có test)
interface StepDraft {
  v: 1;
  taskId: string;
  /** Bước đang mở trên màn (chỉ số trong danh sách bước của màn, từ 0). */
  at: number;
  /** Giá trị theo chỉ số evidence (spec.evidence[i]): 'LEFT' | 'EMPTY', số, chữ, true… */
  values: Record<number, EvidenceValue>;
  /** Lý do khi số bao lệch khẩu phần (Cho ăn). */
  why?: string;
  /** review.handedInAt lúc bản nháp bắt đầu: khác đi nghĩa là đã có một lần nộp mới (máy khác) → bỏ nháp. */
  baseHandedInAt: string | null;
  savedAt: string; // ISO
}
```

| Việc | Quy tắc |
|---|---|
| Nơi lưu | `Paths.document/drafts/<userId>/<taskId>.json` bằng `expo-file-system` (`File`, `Directory`), cùng cách `utils/evidencePhotos.ts` lưu ảnh: một `Map` trong bộ nhớ + file; web không có file system thì chỉ giữ trong phiên. Theo `userId` để máy dùng chung không lẫn nháp |
| Ghi | Mỗi thay đổi giá trị → ghi bộ nhớ ngay, ghi file sau 300 ms (debounce); chuyển bước/rời màn → ghi ngay |
| Đọc khi mở màn | Nháp hợp lệ khi: việc còn mở (status PLANNED/IN_PROGRESS, review OPEN hoặc RETURNED) và `baseHandedInAt === spec.review?.handedInAt ?? null`. Hợp lệ → giá trị màn = `values` nháp đè lên `spec.submitted`; bước mở = `at`. Không hợp lệ → xoá nháp |
| Đẩy lên server | Khi chuyển bước (‹, Tiếp, vuốt, chạm thanh đoạn) và khi rời màn (unmount): mọi giá trị trong nháp **hợp lệ** và **khác** `spec.submitted` → một lần `submit.mutateAsync(items)` (`useTaskRun`). Lỗi/mất mạng: im lặng, nháp vẫn giữ, lần chuyển sau thử lại |
| Nộp | Trước `handIn`: đẩy hết giá trị nháp (bắt buộc thành công); lỗi → báo "Chưa lưu được. Kiểm tra mạng rồi thử lại." và giữ nháp. Nộp thành công (kể cả được xếp hàng offline) → xoá nháp |
| Bị trả lại | Nháp mới bắt đầu từ những gì đã nộp (`spec.submitted`), `baseHandedInAt` = lần nộp trước |
| Chỉ xem (đã nộp/đạt) | Không đọc, không ghi nháp |

## 4. Vuốt chuyển bước

| Việc | Quy tắc |
|---|---|
| Áp cho | `FeedRunScreen`, `StepRunScreen` (một thành phần dùng chung). Không áp cho làm từng con (Check/Cow/Intake) |
| Cử chỉ | `react-native-gesture-handler` `Gesture.Pan()` + `react-native-reanimated` (đã có trong app). `activeOffsetX([-20, 20])`, `failOffsetY([-15, 15])` để không nhầm cuộn dọc/nút +/− |
| Ngưỡng | Kéo quá 25% bề ngang hoặc vận tốc > 600 → đổi bước; ít hơn → bật về (spring `pressSpring` trong `utils/motion.ts`) |
| Hướng | Vuốt phải → bước trước (luôn được, trừ bước 1: bật về, không thoát màn). Vuốt trái → bước sau chỉ khi bước hiện tại đủ (cùng điều kiện nút Tiếp); bước cuối: bật về (Nộp chỉ bằng nút) |
| Chỉ xem | Vuốt cả hai chiều tự do |
| Phản hồi | Nội dung trượt theo tay; đổi bước có rung nhẹ `selectionFeedback()` |
| Thanh đoạn | `RunHeader` nhận `onPick(i)`: chạm đoạn → nhảy tới bước đó nếu được phép (đã xong, hoặc chỉ xem) |
| Xung đột | Màn chạy nằm trong Tabs (`src/app/(app)/(tabs)/_layout.tsx`), không có vuốt-mép-để-thoát của Stack → không xung đột |

## 5. Không làm

- Không đổi backend/API; không đưa evidence vào outbox (để sau).
- Không thêm thư viện.
- Không đổi giao diện khác (khuôn chung giữ nguyên).

## 6. Kiểm thử

- Unit (`node --test`): `stepDraft` — hợp lệ/không hợp lệ, gộp nháp với submitted, danh sách cần đẩy, bỏ nháp khi có lần
  nộp mới; luật vuốt (được sang bước sau hay không) nếu tách thành hàm thuần.
- Kiểm tra: `pnpm typecheck`, `pnpm lint`, `pnpm test`, `pnpm exec expo export --platform ios`.
- UAT (Playwright 390×844 trên Metro web, đăng nhập worker; khởi động lại Metro sau khi sửa vì `CI=1` không theo dõi file):
  1. Cho ăn: chụp máng, chọn Còn thức ăn, **không bấm Tiếp**, bấm ‹ → về màn việc → Làm tiếp → vẫn ở bước 1, còn ảnh và
     lựa chọn.
  2. Bước 2 đổi số bao thành 4, nhập lý do, ‹ hai lần thoát, tải lại trang → mở lại ở bước 2, còn 4 bao và lý do.
  3. Vuốt phải từ bước 2 → bước 1; vuốt trái ở bước 1 chưa đủ → bật về; đủ → sang bước 2.
  4. Bước cuối vuốt trái → bật về, không nộp. Bấm Nộp → nháp bị xoá (mở lại không còn).
  5. Việc đã nộp: vuốt hai chiều xem được, chạm thanh đoạn nhảy bước.
  6. Màn theo bước (Dọn chuồng/Máng nước): nhập dở → ‹ → mở lại còn nguyên.
