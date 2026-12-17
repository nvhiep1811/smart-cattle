/* eslint-disable lingui/no-unlocalized-strings -- unit test inputs and server phrasing */
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  busyUntilAnswer,
  datetimeAnswer,
  missingOf,
  parseStartDateTime,
  shortAnswerFieldOf,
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

test('does not offer a date shortcut for a feeding frequency decision', () => {
  assert.equal(
    missingOf(
      'Bạn muốn cho ăn một lần hay hằng ngày? Nếu hằng ngày, vui lòng cho biết ngày kết thúc.',
    ),
    null,
  );
  assert.equal(
    missingOf('Is this feeding one time or every day? If every day, please include the end date.'),
    null,
  );
  assert.equal(missingOf('Vui lòng cho biết ngày kết thúc của lịch cho ăn hằng ngày.'), 'date');
});

test('only known single-field prompts enable duration and time follow-ups', () => {
  assert.equal(
    shortAnswerFieldOf('Vui lòng cho biết thời lượng thực hiện, từ 1 đến 1440 phút.'),
    'minutes',
  );
  assert.equal(
    shortAnswerFieldOf('Please provide a duration between 1 and 1440 minutes.'),
    'minutes',
  );
  assert.equal(shortAnswerFieldOf('Vui lòng cho biết giờ bắt đầu tiêm phòng cụ thể.'), 'time');
  assert.equal(shortAnswerFieldOf('Please provide the exact vaccination start time.'), 'time');
  assert.equal(shortAnswerFieldOf('Vui lòng cho biết ngày, năm và giờ cụ thể.'), 'datetime');
  assert.equal(shortAnswerFieldOf('Please provide the exact date, year and time.'), 'datetime');
  assert.equal(shortAnswerFieldOf('Vui lòng cho biết thời lượng và người thực hiện.'), null);
  assert.equal(shortAnswerFieldOf('Cho biết giờ tiêm và chuồng nào.'), null);
});

test('recognizes the exact feeding frequency question in Vietnamese and English', () => {
  assert.equal(
    shortAnswerFieldOf(
      'Bạn muốn cho ăn một lần hay hằng ngày? Nếu hằng ngày, vui lòng cho biết ngày kết thúc.',
    ),
    'feedingFrequency',
  );
  assert.equal(
    shortAnswerFieldOf(
      'Is this feeding one time or every day? If every day, please include the end date.',
    ),
    'feedingFrequency',
  );
  assert.equal(shortAnswerFieldOf('Bạn muốn cho ăn một lần hay hằng ngày, và ở chuồng nào?'), null);
});

test('classifies SCHEDULED_AT clarifications as datetime instead of date-only', () => {
  assert.equal(missingOf('Vui lòng cho biết ngày, năm và giờ cụ thể.'), 'datetime');
  assert.equal(missingOf('Please provide the exact date, year and time.'), 'datetime');
});

test('classifies time, minutes, date-only, and multi-field confirmations accurately', () => {
  assert.equal(missingOf('Vui lòng cho biết giờ bắt đầu tiêm phòng cụ thể.'), 'time');
  assert.equal(missingOf('Please provide the exact vaccination start time.'), 'time');
  assert.equal(missingOf('Vui lòng cho biết thời lượng thực hiện, từ 1 đến 1440 phút.'), 'minutes');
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

test('anchors the finish presets to the explicit start, even after the deadline', () => {
  for (const text of [
    'Hạn 2026-12-05 08:00, bắt đầu 2026-12-04 23:45',
    'Hạn 05/12/2026 08:00, bắt đầu ngày 4/12/2026 lúc 23h45',
    'Due 2026-12-05 08:00, start at 2026-12-04T23:45',
  ]) {
    assert.equal(parseStartDateTime(text)?.toISOString(), '2026-12-04T23:45:00.000Z', text);
  }
});

test('does not borrow a date from the deadline or offer a preset for an ambiguous start', () => {
  for (const text of [
    'Sửa ống nước, 12:00 bắt đầu hạn 2026-11-24 12:30',
    'Bắt đầu lúc 23:45, hạn 2026-12-05 08:00',
    'Bắt đầu 2026-02-30 12:00',
    'Bắt đầu 2026-12-04 23:45 hoặc 23:50',
    'Bắt đầu 2026-12-04 23:45, bắt đầu 2026-12-05 07:00',
    'Không bắt đầu 2026-12-04 23:45',
    'Bắt đầu 2026-12-04 23:45 +07:00',
  ]) {
    assert.equal(parseStartDateTime(text), null, text);
  }
});

test('preserves the stated farm-local time even on a daylight-saving transition in the browser', () => {
  assert.equal(
    parseStartDateTime('Bắt đầu 2026-03-08 02:15')?.toISOString(),
    '2026-03-08T02:15:00.000Z',
  );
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
