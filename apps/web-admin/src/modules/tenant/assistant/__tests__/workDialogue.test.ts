/* eslint-disable lingui/no-unlocalized-strings -- unit test inputs and assertions */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { resolveAgentSendMode, prepareAgentTurn } from '../assistantFeedback.ts';
import { missingOf, shortAnswerFieldOf } from '../quickAnswers.ts';
import * as feedback from '../assistantFeedback.ts';

test('deadline answers and explicit edits stay in their draft; questions stay in Ask', () => {
  for (const locale of ['vi', 'en-US']) {
    for (const field of ['start', 'finish', 'task', 'assignee', 'deadline'] as const) {
      const command = feedback.editCommand(field, locale) + '15:45';
      assert.equal(
        resolveAgentSendMode(command, 'ask', { hasRevisableProposal: true }),
        'act',
        command,
      );
    }
  }
  const followup = { hasDraftClarification: true, shortAnswerField: 'deadline' as const };
  for (const input of [
    'hạn 50 phút',
    'deadline in 50 minutes',
    'same as finish',
    'bằng giờ kết thúc',
    '50 phút',
    'by 16:00',
  ]) {
    assert.equal(prepareAgentTurn(input, 'ask', followup).mode, 'act', input);
    assert.equal(prepareAgentTurn(input, 'ask').mode, 'ask', input);
  }
  assert.equal(prepareAgentTurn('15 giờ 50', 'ask', followup).content, 'hạn 15:50');
  assert.equal(prepareAgentTurn('3:50 p.m.', 'ask', followup, 'en').content, 'deadline 15:50');
  for (const text of [
    'đổi hạn sang 16:30',
    'change the task to check troughs',
    'đổi người làm sang @An, bắt đầu 15:45, hạn 17h',
  ]) {
    assert.equal(resolveAgentSendMode(text, 'ask', { hasRevisableProposal: true }), 'act', text);
    assert.equal(resolveAgentSendMode(text, 'ask'), 'ask', text);
  }
  for (const text of [
    'what is the deadline?',
    'đổi hạn sang 16:00 được không?',
    'do not change the task to wash',
  ]) {
    assert.equal(resolveAgentSendMode(text, 'ask', { hasRevisableProposal: true }), 'ask');
  }
});

test('never pick the first namesake or replace a name inside a different word', () => {
  const names = [
    { name: 'An', id: 'first' },
    { name: 'An', id: 'second' },
  ];
  assert.equal(feedback.bindMentions?.('Assign An to clean', names, []), null);
  assert.equal(
    feedback.bindMentions?.('Assign @An to clean', names, [names[1]]),
    'Assign thành viên second to clean',
  );
  assert.equal(feedback.bindMentions?.('Assign Anh to clean', names, []), 'Assign Anh to clean');
  assert.equal(
    feedback.bindMentions('Giao việc cho @Mai ngày mai', [{ name: 'Mai', id: 'id' }], []),
    'Giao việc cho thành viên id ngày mai',
  );
});

test('both current and saved date correction prompts accept a replacement date and time', () => {
  for (const prompt of [
    'Mình chưa xác định được giờ bắt đầu. Bạn nhập lại ngày, tháng, năm và giờ bắt đầu nhé.',
    'I couldn’t determine the start time. Please give the full date, including the year, and the start time.',
    'Các mốc giờ chưa khớp. Bạn cho biết lại ngày và giờ bắt đầu nhé.',
    'The times conflict. Please specify the new date and start time.',
  ]) {
    assert.equal(shortAnswerFieldOf(prompt), 'reschedule');
  }
});

test('finish and reschedule answers retain their meaning without appending stray clocks', () => {
  const reply = (s: string) =>
    prepareAgentTurn(s, 'ask', { hasDraftClarification: true, shortAnswerField: 'finish' });
  assert.equal(reply('30 minutes').content, 'trong 30 phút');
  assert.equal(reply('15:30').content, 'bận đến 15:30');
  assert.equal(
    prepareAgentTurn('15/12/2026 lúc 08:30', 'ask', {
      hasDraftClarification: true,
      shortAnswerField: 'reschedule',
    }).content,
    '15/12/2026 lúc 08:30',
  );
});

test('only explicitly requested deadlines accept a bare time', () => {
  const field = shortAnswerFieldOf('Bạn muốn đặt hạn hoàn thành lúc nào? Dự kiến xong lúc 20:30.');
  assert.deepEqual(
    prepareAgentTurn('21:00', 'ask', { hasDraftClarification: true, shortAnswerField: field }),
    { mode: 'act', content: 'hạn 21:00' },
  );
  assert.equal(prepareAgentTurn('21:00', 'ask').mode, 'ask');
});

test('only instructions to schedule or assign enter a draft', () => {
  for (const text of [
    'Lên lịch vệ sinh chuồng cho BHX-B2-061 hôm nay lúc 08:30 trong 30 phút',
    'Phân công Bảo kiểm tra mương',
    'Schedule barn cleaning tomorrow at 8 am',
  ]) {
    assert.equal(resolveAgentSendMode(text, 'ask'), 'act', text);
  }
  for (const text of [
    'Lên lịch gì hôm nay?',
    'Phân công ai hôm nay',
    'Schedule for today',
    'Do not assign Bảo',
  ]) {
    assert.equal(resolveAgentSendMode(text, 'ask'), 'ask', text);
  }
});

test('a generic review question must not offer arbitrary start times', () => {
  assert.equal(
    missingOf(
      'Vui lòng cho biết việc cần làm, giao cho ai, giờ bắt đầu, giờ làm xong dự kiến và hạn chót.',
    ),
    null,
  );
});

test('answering with only a date keeps the existing time range and draft', () => {
  const shortAnswerField = shortAnswerFieldOf('Bạn muốn giao việc này vào ngày nào?');
  assert.deepEqual(
    prepareAgentTurn('14/12', 'ask', { hasDraftClarification: true, shortAnswerField }),
    { mode: 'act', content: '14/12' },
  );
  assert.deepEqual(
    prepareAgentTurn('ngày 15/12/2026 lúc 08:30', 'ask', {
      hasDraftClarification: true,
      shortAnswerField,
    }),
    { mode: 'act', content: 'ngày 15/12/2026 lúc 08:30' },
  );
  assert.deepEqual(
    prepareAgentTurn('15/12/2026', 'ask', { hasDraftClarification: true, shortAnswerField }),
    { mode: 'act', content: '15/12/2026' },
  );
});

test('calendar replies preserve user text and only continue an open draft', () => {
  for (const field of ['reschedule', 'workDate', 'datetime'] as const) {
    const followup = { hasDraftClarification: true, shortAnswerField: field };
    for (const input of [
      '14/12 lúc 08:30',
      '14/12 at 08:30',
      '08:30 ngày 14/12',
      '14/12 8h30',
      'on 14/12 at 3:30 p.m.',
      '14/12/2026 lúc 3:30 chiều',
    ]) {
      assert.deepEqual(prepareAgentTurn(input, 'ask', followup), { mode: 'act', content: input });
      assert.equal(prepareAgentTurn(input, 'ask').mode, 'ask');
    }
    for (const bad of [
      '31/02 lúc 08:30',
      '1/2 kg',
      '14/12 lúc 25:00',
      '14/12 lúc 08:30 hay 09:00?',
    ]) {
      assert.equal(prepareAgentTurn(bad, 'ask', followup).mode, 'ask');
    }
  }
});
