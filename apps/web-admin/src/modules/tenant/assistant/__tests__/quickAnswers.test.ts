/* eslint-disable lingui/no-unlocalized-strings -- unit test inputs and server phrasing */
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  busyUntilAnswer,
  datetimeAnswer,
  missingOf,
  parseStartDateTime,
  toDateTimeLocal,
  withAnswer,
} from '../quickAnswers.ts';

test('classifies BUSY_UNTIL clarifications as busyUntil instead of date-only', () => {
  assert.equal(
    missingOf('Vui lòng cho biết ngày giờ kết thúc dự kiến; khác với hạn hoàn thành.'),
    'busyUntil',
  );
  assert.equal(
    missingOf(
      'Please provide the planned end date and time, distinct from the completion deadline.',
    ),
    'busyUntil',
  );
});

test('classifies SCHEDULED_AT clarifications as datetime instead of date-only', () => {
  assert.equal(missingOf('Vui lòng cho biết ngày, năm và giờ cụ thể.'), 'datetime');
  assert.equal(missingOf('Please provide the exact date, year and time.'), 'datetime');
});

test('classifies time, minutes, date-only, and multi-field confirmations accurately', () => {
  assert.equal(missingOf('Vui lòng cho biết giờ bắt đầu tiêm phòng cụ thể.'), 'time');
  assert.equal(missingOf('Please provide the exact vaccination start time.'), 'time');
  assert.equal(
    missingOf('Vui lòng cho biết thời lượng thực hiện, từ 1 đến 1440 phút.'),
    'minutes',
  );
  assert.equal(missingOf('Please provide a duration between 1 and 1440 minutes.'), 'minutes');
  assert.equal(missingOf('Vui lòng cho biết ngày dự kiến.'), 'date');
  assert.equal(
    missingOf(
      'Chưa đủ thông tin. Giao việc: ghi tên việc, @người làm, giờ bắt đầu, giờ xong và hạn (vd 2026-11-12 08:00).',
    ),
    null,
  );
  assert.equal(
    missingOf(
      'Vui lòng xác nhận nội dung, người nhận, giờ bắt đầu, giờ kết thúc dự kiến (busyUntil) và hạn hoàn thành (dueAt).',
    ),
    null,
  );
  assert.equal(missingOf('Vui lòng cho biết mã bò cần chăm sóc.'), null);
});

test('anchors busyUntil presets to start time from Fig 4.21 phrasing', () => {
  const req =
    'sửa ống nước , thành viên 21000000-0000-0000-0000-000000000002 , 12:00 bắt đầu hạn 2026-11-24 12:30';
  const parsed = parseStartDateTime(req);
  assert.ok(parsed);
  assert.equal(toDateTimeLocal(parsed), '2026-11-24T12:00');
  const plus30 = new Date(parsed.getTime() + 30 * 60_000);
  assert.equal(busyUntilAnswer(toDateTimeLocal(plus30)), 'bận đến 2026-11-24 12:30');
});

test('formats datetime-local values for server parsing', () => {
  assert.equal(busyUntilAnswer('2026-11-24T12:30'), 'bận đến 2026-11-24 12:30');
  assert.equal(datetimeAnswer('2026-11-24T08:30'), 'ngày 24/11/2026 lúc 08:30');
});

test('never stacks duplicate dates, times, or busyUntil clauses in withAnswer', () => {
  const once = withAnswer('Xem lịch cho ăn', 'ngày 24/11/2026');
  assert.equal(once, 'Xem lịch cho ăn ngày 24/11/2026');
  const twice = withAnswer(once, 'ngày 25/11/2026');
  assert.equal(twice, 'Xem lịch cho ăn ngày 25/11/2026');

  const finish1 = withAnswer('Giao việc sửa ống nước', 'bận đến 2026-11-24 12:30');
  const finish2 = withAnswer(finish1, 'bận đến 2026-11-24 13:00');
  assert.equal(finish2, 'Giao việc sửa ống nước, bận đến 2026-11-24 13:00');
});
