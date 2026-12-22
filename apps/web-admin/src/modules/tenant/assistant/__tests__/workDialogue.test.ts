/* eslint-disable lingui/no-unlocalized-strings -- unit test inputs and assertions */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { resolveAgentSendMode, prepareAgentTurn } from '../assistantFeedback.ts';
import { missingOf, shortAnswerFieldOf } from '../quickAnswers.ts';
import * as feedback from '../assistantFeedback.ts';

test('an explicit pick cannot silently rebind to another member after roster refresh', () => {
  const picked = { id: '1', name: 'Hà' };
  const other = { id: '2', name: 'Hà' };
  assert.equal(feedback.bindMentions('Nhờ @Hà rửa máng', [other], [picked]), null);
  assert.equal(feedback.bindMentions('Nhờ @Hà rửa máng', [], [picked]), null);
  assert.equal(
    feedback.bindMentions('Nhờ @Hà rửa máng', [other, picked], [picked]),
    'Nhờ thành viên 1 rửa máng',
  );
});

test('only label a changed deadline on an otherwise identical replacement', () => {
  const before = {
    title: 'Wash',
    assignedMembershipId: 'm',
    scheduledAt: '2026-12-22T14:00',
    busyUntil: '2026-12-22T14:30',
    dueAt: '2026-12-22T15:00',
  };
  const after = { ...before, dueAt: '2026-12-22T15:15' };
  assert.deepEqual(feedback.deadlineDifference(before, after), [before.dueAt, after.dueAt]);
  assert.equal(feedback.deadlineDifference(before, before), null);
  assert.equal(feedback.deadlineDifference(before, { ...after, assignedMembershipId: 'n' }), null);
  assert.equal(feedback.deadlineDifference(before, { ...after, newField: true }), null);
});

test('only suppress persisted failures for this exact pending turn, not an earlier identical question', () => {
  const old = [
    { id: '1', role: 'USER', content: 'Q' },
    { id: '2', role: 'ASSISTANT', content: 'F', kind: 'FAILURE' },
  ];
  const pending = { previousId: '2', content: 'Q' };
  const request = { id: '3', role: 'USER', content: 'Q' };
  const failure = { id: '4', role: 'ASSISTANT', content: 'F', kind: 'FAILURE' };
  const history = [...old, request, failure];
  assert.deepEqual(feedback.visibleHistory(history, pending), old);
  assert.deepEqual(feedback.visibleHistory(old, pending), old);
  assert.deepEqual(feedback.visibleHistory(history, { ...pending, content: 'Other' }), history);
  assert.deepEqual(feedback.visibleHistory(history, null), history);
  const success = [...old, request, { ...failure, kind: 'READ' }];
  assert.deepEqual(feedback.visibleHistory(success, pending), success);
});

test('replaced drafts are not rejected or actionable, confirmed drafts still await execution', () => {
  const now = Date.now();
  const proposal = {
    confirmationStatus: 'REJECTED' as const,
    executionStatus: 'NOT_EXECUTED' as const,
    expiresAt: new Date(now + 60_000).toISOString(),
  };
  assert.equal(feedback.proposalState(proposal, now), 'rejected');
  assert.equal(feedback.proposalState({ ...proposal, superseded: true }, now), 'superseded');
  assert.equal(
    feedback.proposalState({ ...proposal, confirmationStatus: 'CONFIRMED_PENDING_EXECUTION' }, now),
    'confirmed',
  );
  assert.equal(
    feedback.proposalState({ ...proposal, confirmationStatus: 'PENDING' }, now),
    'pending',
  );
});

test('handoff only uses exact and verified schedule windows, never a suggested next slot', () => {
  const free = { membershipId: 'm', state: 'AVAILABLE', availabilityVerified: true };
  const window = { windowFrom: '2031-01-05T23:45:00', windowTo: '2031-01-06T00:15:00' };
  assert.deepEqual(feedback.availableSlot(window, free), {
    start: '05/01/2031',
    startTime: '23:45',
    end: '06/01/2031',
    endTime: '00:15',
  });
  for (const item of [{ ...free, availabilityVerified: false }, { ...free, state: 'CONFLICT' }, {}])
    assert.equal(feedback.availableSlot(window, item), null);
  for (const page of [
    {},
    { ...window, windowTo: window.windowFrom },
    { ...window, windowFrom: '2031-01-05T12:30:21' },
    { ...window, windowTo: '2031-01-07T00:15:00' },
  ])
    assert.equal(feedback.availableSlot(page, free), null);
});

test('a relative deadline correction stays with an open work draft only', () => {
  for (const text of [
    'Dời hạn thêm 15 phút',
    'doi han them 15 phut',
    'Khoan, dời hạn chót thêm 15 phút thôi, mấy cái kia giữ nguyên nha.',
    'Extend the deadline by 15 minutes',
  ]) {
    assert.equal(resolveAgentSendMode(text, 'ask'), 'ask');
    assert.equal(resolveAgentSendMode(text, 'ask', { hasRevisableProposal: true }), 'act');
  }
  for (const text of ['Dời hạn thêm 15 phút được không?', 'Dời hạn thêm 15 phút rồi xem tồn kho']) {
    assert.equal(resolveAgentSendMode(text, 'ask', { hasRevisableProposal: true }), 'ask');
  }
});

test('conversational deadlines only update a matching draft, never questions or mixed requests', () => {
  for (const [input, locale, value] of [
    ['Vậy hạn chót là 17:30 ngày 18/12/2026 nhé', 'vi', '17:30 ngày 18/12/2026'],
    ['Then set the deadline to 17:30', 'en', '17:30'],
  ]) {
    assert.deepEqual(
      prepareAgentTurn(
        input,
        'ask',
        {
          hasDraftClarification: true,
          shortAnswerField: 'deadline',
        },
        locale,
      ),
      { mode: 'act', content: (locale === 'vi' ? 'hạn ' : 'deadline ') + value },
    );
    assert.deepEqual(prepareAgentTurn(input, 'ask', { hasRevisableProposal: true }, locale), {
      mode: 'act',
      content: (locale === 'vi' ? 'Đổi hạn sang ' : 'Change deadline to ') + value,
    });
    assert.equal(prepareAgentTurn(input, 'ask').mode, 'ask');
  }
  for (const input of [
    'Vậy hạn chót là 17:30 được không?',
    'Then set the deadline to 17:30 and show me tasks',
    'Vậy hạn chót là 25:00 nhé',
    'Hạn chót là 17:30 ngày 31/02/2026',
    'What is the deadline?',
    'Tra cứu hạn chót lúc 17:30',
    'Do not set the deadline to 17:30',
  ]) {
    assert.equal(prepareAgentTurn(input, 'ask', { hasRevisableProposal: true }).mode, 'ask', input);
  }
});

test('Ask offers an explicit draft choice only for a new assignment', () => {
  assert.equal(feedback.offerDraftChoice('Giao việc cho An dọn máng', 'ask'), true);
  assert.equal(feedback.offerDraftChoice('Assign An to clean the barn', 'act'), false);
  assert.equal(feedback.offerDraftChoice('Who is assigned today?', 'ask'), false);
  assert.equal(feedback.offerDraftChoice('Đổi hạn sang 17:30', 'ask'), false);
});

test('inline edits use the farm wall clock and the selected worker, not an inferred namesake', () => {
  const worker = { id: 'b', name: 'An' };
  for (const [field, prefix] of [
    ['start', 'Change start to '],
    ['finish', 'Change finish to '],
    ['deadline', 'Change deadline to '],
  ] as const) {
    assert.equal(
      feedback.workEditText(field, '2026-12-18T17:30', 'en'),
      prefix + '18/12/2026 17:30',
    );
  }
  const command = feedback.workEditText('assignee', worker.name, 'vi');
  assert.equal(
    feedback.bindMentions(command, [{ id: 'a', name: 'An' }, worker], [worker]),
    'Đổi người làm sang thành viên b',
  );
});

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
