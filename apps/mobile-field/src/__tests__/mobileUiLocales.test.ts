import test from 'node:test';
import assert from 'node:assert/strict';
import { setupI18n } from '@lingui/core';
import { messages as vi } from '../i18n/locales/vi.ts';
import { messages as en } from '../i18n/locales/en.ts';

for (const [source, expected] of [
  ['Thông số', 'Readings'],
  ['Việc khác', 'Other work'],
  ['Gửi lại', 'Send again'],
  ['Đóng mà không đánh giá', 'Close without rating'],
  ['Gửi đánh giá và đóng yêu cầu', 'Submit rating and close'],
  ['Đăng nhập', 'Sign in'],
  ['Lưu mật khẩu mới', 'Save new password'],
  ['Gửi duyệt', 'Submit for review'],
  ['Ảnh minh chứng', 'Proof photos'],
  ['Chụp ảnh minh chứng', 'Take a proof photo'],
  ['Minh chứng', 'Proof'],
  ['Chụp ở bước sau, rồi nộp', 'Take photos in the next step, then submit'],
  ['Gửi chủ trại', 'Send to owner'],
  ['Cần quyền camera để chụp vùng da của bò.', 'Allow camera access to photograph the cow’s skin.'],
  ['Quét da cho con nào?', 'Which cow are you scanning?'],
  ['Chưa có bò để quét.', 'No cattle are available to scan yet.'],
  ['Theo kế hoạch trang trại', 'From the farm schedule'],
  ['Nhận diện AI', 'AI Vision'],
  ['SỐ ĐO', 'MEASUREMENTS'],
  ['Nhiệt độ, độ C', 'Temperature in degrees Celsius'],
  ['Số cân chưa đúng', 'Enter a valid weight'],
  ['Chưa có lịch công việc ca tối', 'No tasks are scheduled for the evening shift'],
  ['Chưa có công việc kế tiếp trong ca trực này', 'No upcoming tasks in this shift'],
  ['BỘ ẢNH DA', 'SKIN PHOTOS'],
  ['Không mở được màn hình này', 'Could not open this screen'],
  [
    'Bạn có thể thử mở lại màn hình. Nếu vẫn lỗi, hãy liên hệ người quản lý.',
    'Try opening this screen again. If the problem continues, contact your manager.',
  ],
]) {
  test(`English UI renders: ${expected}`, () => {
    const i18n = setupI18n({ locale: 'vi', messages: { vi, en } });
    const id = Object.keys(vi).find((key) => i18n._(key) === source);
    assert.ok(id, `Not available in mobile translation catalog: ${source}`);
    i18n.activate('en');
    assert.equal(i18n._(id), expected);
  });
}

test('Vision uses English action verbs without renaming the readings screen or other retake controls', () => {
  const i18n = setupI18n({ locale: 'vi', messages: { vi, en } });
  const translationsFor = (source: string) => {
    i18n.activate('vi');
    const ids = Object.keys(vi).filter((id) => i18n._(id) === source);
    i18n.activate('en');
    return new Set(ids.map((id) => i18n._(id)));
  };

  assert.deepEqual(
    translationsFor('Cập nhật thông số'),
    new Set(['Readings update', 'Update readings']),
  );
  assert.deepEqual(translationsFor('Chụp lại'), new Set(['Retake photo', 'Retake']));
});
