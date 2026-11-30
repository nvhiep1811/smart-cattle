# Kế hoạch: tự lưu nháp + vuốt chuyển bước

Spec: `docs/superpowers/specs/2026-11-29-tu-luu-nhap-vuot-buoc-design.md`. Làm theo thứ tự; mỗi bước xong chạy kiểm tra
của bước đó rồi mới sang bước sau. Không commit.

## 0. Chuẩn bị

- Đọc: `apps/mobile-field/AGENTS.md`, `apps/mobile-field/docs/architecture.md`, `CLAUDE.md` (GitNexus), spec ở trên,
  `docs/superpowers/specs/2026-11-29-nop-viec-design.md`.
- Đọc code: `src/features/tasks/screens/FeedRunScreen.tsx`, `StepRunScreen.tsx`, `src/components/ui/RunHeader.tsx`,
  `src/features/tasks/utils/evidencePhotos.ts` (mẫu lưu file), `src/features/tasks/hooks/index.ts` (`useTaskRun`:
  `submit`, `handIn`), `src/utils/motion.ts` (`selectionFeedback`, `pressSpring`), `src/features/auth/hooks/profile.ts`
  (`userId`).
- Phân tích ảnh hưởng trước khi sửa (bắt buộc): `node .gitnexus/run.cjs impact "<Symbol>" --direction upstream --repo .`
  cho `FeedRunScreen`, `StepRunScreen`, `RunHeader`. Báo rủi ro; HIGH/CRITICAL thì dừng lại hỏi.

## 1. `utils/stepDraft.ts` (thuần) + test — TDD

- Viết `src/__tests__/stepDraft.test.ts` trước (import có đuôi `.ts`, như các test hiện có), chạy thấy đỏ.
- Hàm: `draftUsable(draft, spec, taskStatus)`, `mergeValues(draft, submitted)`, `toSend(draft, submitted)` (chỉ giá trị
  hợp lệ và khác server), `emptyDraft(taskId, spec)`.
- Chạy `pnpm test` thấy xanh.

## 2. `hooks/useStepDraft.ts`

- Lưu `Paths.document/drafts/<userId>/<taskId>.json`, `Map` trong bộ nhớ, `useSyncExternalStore` như `useStepPhotos`;
  web không có file thì chỉ giữ trong phiên (try/catch như `evidencePhotos.ts`).
- API: `{ draft, setValue(index, value), setWhy(text), setAt(at), flush(), clear() }`; ghi file debounce 300 ms,
  `flush()` ghi ngay.

## 3. Gắn vào `StepRunScreen` rồi `FeedRunScreen`

- Bỏ state cục bộ giữ giá trị (`typed` / `trough` / `bags` / `why`), đọc/ghi qua bản nháp.
- Bước mở = `draft.at` khi nháp hợp lệ; giữ luật hiện có: chỉ xem luôn mở bước 1, ảnh gửi xong không làm nhảy bước.
- Chuyển bước (‹, Tiếp, vuốt, chạm thanh đoạn) và unmount: `flush()` + đẩy `toSend` bằng `submit.mutateAsync`; lỗi im lặng.
- Nộp: đẩy hết (bắt buộc) → `handIn` → `clear()` → `back()`.
- ‹ ở bước 1 vẫn `back()` (về màn việc), không xoá gì.

## 4. Vuốt

- `src/components/ui/SwipeSteps.tsx` (UI dùng chung, không import từ `features/`): bọc nội dung bước;
  props `{ canPrev, canNext, onPrev, onNext, children }`; Pan + reanimated theo bảng ở spec §4.
- `RunHeader`: thêm `onPick?(index)`; chạm đoạn gọi `onPick`. Thêm prop, không đổi hành vi cũ.
- Dùng trong `FeedRunScreen` và `StepRunScreen`. Chuỗi chữ trong `components/ui` phải bọc Lingui `t\`\`` (lint
  `lingui/no-unlocalized-strings`), rồi `pnpm i18n` và điền bản dịch `en.po` còn thiếu.

## 5. Kiểm tra và UAT

- `pnpm typecheck`, `pnpm lint` (0 lỗi, 0 cảnh báo), `pnpm test`, `pnpm exec expo export --platform ios`.
- Khởi động lại Metro web (`CI=1` không theo dõi file), chạy 6 kịch bản UAT ở spec §6 bằng Playwright 390×844; lưu ảnh;
  lỗi tìm thấy thì sửa ngay rồi chạy lại.
- Báo cáo: lệnh đã chạy + exit code, ảnh UAT, những gì chưa kiểm được (máy thật, mất mạng thật).
