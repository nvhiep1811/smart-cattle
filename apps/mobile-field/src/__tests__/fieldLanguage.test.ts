import test from 'node:test';
import assert from 'node:assert/strict';
import { i18n } from '@lingui/core';
import { messages as en } from '../i18n/locales/en.ts';
import { messages as vi } from '../i18n/locales/vi.ts';
import { actionsFor, findActions, reportTitle } from '../features/act/utils/actions.ts';
import { stateLabel } from '../features/health/utils/states.ts';
import { whenText } from '../features/assistant/utils/agentView.ts';
import { shortWhen } from '../features/cattle/utils/cowView.ts';
import { skinMissing, emptySet } from '../features/health/utils/skinSet.ts';
import { when, left, monthOf, stepDay, stepStamp } from '../features/support/utils/timeFormat.ts';
import { queuedRequestLabel, statusLook } from '../features/requests/utils/requests.ts';
import { measured } from '../features/tasks/utils/checkRun.ts';
import { readNumber, writeNumber } from '../features/tasks/utils/intakeRun.ts';
import { stepSummary } from '../features/tasks/utils/stepSummary.ts';
import { taskFacts } from '../features/tasks/utils/taskFacts.ts';
import { lateness } from '../features/tasks/utils/lateness.ts';

i18n.load({ vi, en });

test('localized work labels never become the title of a shared farm record', () => {
  for (const locale of ['vi', 'en']) {
    i18n.activate(locale);
    const clean = actionsFor('barn').find((action) => action.key === 'clean');
    assert.ok(clean?.taskType);
    assert.equal(clean.title, locale === 'en' ? 'Cleaned barn' : 'Đã dọn chuồng');
    assert.equal(reportTitle(clean.taskType), 'Dọn chuồng');
    assert.equal(reportTitle('other'), undefined);
  }
});

test('the work button and both lines of each recovery heading are translated', () => {
  i18n.activate('vi');
  for (const [source, translation] of [
    ['Ghi việc', 'Log work'],
    ['Quên\nmật khẩu', 'Forgot\npassword'],
    ['Đã đặt\nmật khẩu mới', 'Password\nreset'],
    ['Kiểm tra\nemail', 'Check your\nemail'],
  ]) {
    const id = Object.keys(vi).find((key) => i18n._(key) === source);
    assert.ok(id, source);
    i18n.activate('en');
    assert.equal(i18n._(id), translation);
    i18n.activate('vi');
  }
});

test('decimals round-trip, and switching language does not rewrite offline requests', () => {
  const request = Object.freeze({
    type: 'SUPPLY',
    supplyName: 'Cám',
    supplyQuantity: 1.5,
    supplyUnit: 'kg',
  });
  for (const locale of ['en', 'vi', 'en']) {
    i18n.activate(locale);
    const english = locale === 'en';
    assert.equal(writeNumber(1000.5), english ? '1000.5' : '1000,5');
    assert.equal(readNumber(writeNumber(1000.5)), 1000.5);
    assert.equal(measured(38.5, null), english ? '38.5 °C' : '38,5 °C');
    assert.equal(
      queuedRequestLabel(request, 'Xin 1.5 kg Cám'),
      english ? 'Request 1.5 kg Cám' : 'Xin 1,5 kg Cám',
    );
    assert.equal(queuedRequestLabel({ type: 'ISOLATION' }, 'Xin cách ly'), 'Xin cách ly');
  }
});

test('English evidence labels keep their meaning for both languages of the task catalog', () => {
  i18n.activate('en');
  for (const label of ['Máng nước', 'Water trough']) {
    const [line] = stepSummary({
      taskType: 'water',
      evidence: [{ kind: 'trough', label, optional: false }],
      submitted: [{ index: 0, value: 'LEFT' }],
    });
    assert.equal(line.value, 'Remaining water');
  }
});

test('switching language updates the work picker and search without changing action keys', () => {
  for (const locale of ['vi', 'en', 'vi']) {
    i18n.activate(locale);
    const matches = findActions(actionsFor('barn'), locale === 'en' ? 'supplies' : 'vat tu');
    assert.deepEqual(
      matches.map((a) => a.key),
      ['supply'],
    );
    assert.equal(matches[0].title, locale === 'en' ? 'Request supplies' : 'Xin vật tư');
  }
});

test('status, photo requirements and ticket dates follow a live language switch', () => {
  const now = new Date(2026, 11, 16, 9, 0);
  for (const locale of ['en', 'vi', 'en']) {
    i18n.activate(locale);
    const english = locale === 'en';
    assert.equal(monthOf(now.toISOString()), english ? 'December' : 'Tháng 12');
    assert.equal(statusLook('PENDING').label, english ? 'Awaiting owner review' : 'Chờ chủ trại');
    assert.equal(when(now.toISOString(), now), english ? 'Today 09:00' : 'hôm nay 09:00');
    const older = new Date(2026, 11, 13, 7, 5).toISOString();
    const shortDay = english ? '12-13' : '13-12';
    assert.equal(when(older, now), shortDay);
    assert.equal(stepStamp(older), `07:05 ${shortDay}`);
    assert.equal(stepDay(older), shortDay);
    const day = english ? '12/13' : '13/12';
    assert.equal(whenText('2026-12-13T07:05:00'), `${day} · 07:05`);
    assert.equal(shortWhen(older, now), day);
    const hold = { status: 'CLOSED', withdrawalUntil: '2026-12-13' };
    assert.equal(
      stateLabel(hold as Parameters<typeof stateLabel>[0], '2026-12-12')?.text,
      english ? 'Withdrawal until 12/13' : 'Ngưng thuốc đến 13/12',
    );
    assert.equal(
      left(new Date(+now + 3600000).toISOString(), +now),
      english ? '1 hour left' : 'còn 1 giờ',
    );
    const state = stateLabel(
      { status: 'SUSPECTED', isolated: true } as Parameters<typeof stateLabel>[0],
      '2026-12-16',
    );
    assert.equal(state?.text, english ? 'Suspected illness · isolated' : 'Nghi bệnh · cách ly');
    assert.equal(skinMissing(emptySet())[0], english ? 'Left side' : 'Mặt trái');
  }
});

test('English task facts preserve farm data and recognize the original Vietnamese schedule', () => {
  i18n.activate('en');
  const { facts } = taskFacts('Chuồng A · Lô mùa đông · 5 con · Cám ngô · 1 bao/con', null, 'feed');
  assert.equal(facts[0].value, 'Lô mùa đông');
  assert.equal(facts[1].value, '5 head');
  assert.equal(facts[2].value, 'Cám ngô');
  const now = Date.now();
  const time = new Date(now - 90 * 60000).toISOString();
  assert.equal(
    lateness({ status: 'PLANNED', scheduledAt: time, dueAt: time }, now)?.text,
    'Overdue by 1 h 30 min',
  );
});
