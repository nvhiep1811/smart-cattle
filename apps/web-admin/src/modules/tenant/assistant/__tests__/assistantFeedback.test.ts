/* eslint-disable lingui/no-unlocalized-strings -- unit test inputs and assertions */
import test from 'node:test';
import assert from 'node:assert/strict';
import { missingOf, shortAnswerFieldOf } from '../quickAnswers.ts';
import {
  buildSuggestionSpecs,
  classifyAgentFailure,
  extractExplicitCattleCodes,
  feedingReadFacts,
  herdReadFacts,
  isCancelledDraft,
  isDraftClarification,
  matchCattleCodeInList,
  prepareAgentTurn,
  resolveAgentSendMode,
  visibleReadPage,
  workReadFacts,
} from '../assistantFeedback.ts';

test('feeding display keeps daily dates and distinguishes them from a lot calendar occurrence', () => {
  const recurring = {
    frequency: 'DAILY',
    startDate: '2026-03-08',
    endDate: '2026-03-10',
    scheduledTime: '07:30:00',
    plannedQuantity: 2.5,
    durationMinutes: 30,
  };
  const daily = feedingReadFacts(recurring);
  assert.equal(daily.start?.toISOString(), '2026-03-08T00:00:00.000Z');
  assert.equal(daily.end?.toISOString(), '2026-03-10T00:00:00.000Z');
  assert.equal(daily.time?.toISOString().slice(11, 16), '07:30');
  assert.equal(daily.amount, 2.5);
  assert.equal(daily.minutes, 30);
  assert.equal(feedingReadFacts({ ...recurring, frequency: 'ONCE' }).end, null);

  for (const sourceKind of ['LOT_CALENDAR_ITEM', 'WORK_TASK']) {
    const plan = feedingReadFacts({
      ...recurring,
      sourceKind,
      scheduledAt: '2026-03-08T02:15',
      plannedQuantity: '3 kg Cỏ khô',
    });
    assert.equal(plan.occurrence?.toISOString(), '2026-03-08T02:15:00.000Z');
    assert.equal(plan.amount, '3 kg Cỏ khô');
    assert.equal(plan.frequency, null);
    assert.equal(plan.start, null);
    assert.equal(plan.end, null);
    assert.equal(plan.time, null);
  }
});

test('invalid feeding values are omitted instead of inventing a range or a measurement', () => {
  const result = feedingReadFacts({
    startDate: '2026-02-30',
    frequency: 'DAILY',
    scheduledTime: '24:00',
    endDate: '2026-04-31',
    durationMinutes: 0,
    plannedQuantity: -2,
  });
  assert.deepEqual(result, {
    frequency: 'DAILY',
    occurrence: null,
    start: null,
    end: null,
    time: null,
    amount: null,
    minutes: null,
  });
  assert.equal(
    feedingReadFacts({
      startDate: '2026-03-10',
      endDate: '2026-03-08',
      frequency: 'DAILY',
    }).end,
    null,
  );
  assert.equal(feedingReadFacts({ plannedQuantity: '2.5', durationMinutes: 1441 }).amount, null);
  assert.equal(feedingReadFacts({ durationMinutes: 1441 }).minutes, null);
});

test('work times preserve an explicit wall clock and progress zero is not absent', () => {
  const facts = workReadFacts({
    scheduledAt: '2026-03-08T02:15',
    dueAt: '2026-03-08T06:05:00.125',
    progressPercent: 0,
  });
  assert.equal(facts.scheduled?.toISOString(), '2026-03-08T02:15:00.000Z');
  assert.equal(facts.deadline?.toISOString(), '2026-03-08T06:05:00.125Z');
  assert.equal(facts.progress, 0);
  assert.equal(workReadFacts({ progressPercent: 100 }).progress, 1);
});

test('malformed work times and progress are not presented as valid facts', () => {
  for (const value of [
    '2026-02-30T08:00',
    '2026-03-08T24:00',
    '2026-03-08T02:15Z',
    '2026-03-08T02:15+07:00',
    '2026-03-08',
  ]) {
    assert.equal(workReadFacts({ scheduledAt: value }).scheduled, null, value);
  }
  for (const value of [null, -1, 100.1, 101, '50', NaN]) {
    assert.equal(workReadFacts({ progressPercent: value }).progress, null);
  }
});

test('read cards show a full Core page and preserve a valid larger total', () => {
  const items = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10];
  assert.deepEqual(visibleReadPage(items, 43), { items, total: 43 });
  assert.deepEqual(visibleReadPage([...items, 11], undefined), { items, total: 11 });
  assert.deepEqual(visibleReadPage([], 0), { items: [], total: 0 });
});

test('read cards fall back to received rows if total metadata is unusable', () => {
  for (const reported of [undefined, null, '42', -1, 0, 1, 2.5, Infinity, NaN]) {
    assert.deepEqual(visibleReadPage(['first', 'second'], reported), {
      items: ['first', 'second'],
      total: 2,
    });
  }
});

test('recognizes a single typed finish answer without adding a calendar date', () => {
  const followup = { awaitingDraftFinish: true, hasDraftClarification: true };
  for (const [input, output] of [
    ['6h45', 'bận đến 06:45'],
    ['lúc 6:45 nhé.', 'bận đến 06:45'],
    ['at 06:45', 'bận đến 06:45'],
    ['0:15', 'bận đến 00:15'],
  ]) {
    assert.deepEqual(prepareAgentTurn(input, 'ask', followup), { mode: 'act', content: output });
  }
});

test('does not reinterpret ambiguous, out-of-range or ungrounded finish replies', () => {
  const followup = { awaitingDraftFinish: true, hasDraftClarification: true };
  for (const input of ['6', '6h60', '24:00', '6:45+07:00', '6:45 hay 7:45?', 'Xem lịch lúc 6:45']) {
    assert.deepEqual(prepareAgentTurn(input, 'ask', followup), { mode: 'ask', content: input });
  }
  for (const context of [{}, { awaitingDraftFinish: true }, { hasDraftClarification: true }]) {
    assert.deepEqual(prepareAgentTurn('6:45', 'ask', context), { mode: 'ask', content: '6:45' });
  }
  assert.deepEqual(prepareAgentTurn('À, đổi giờ kết thúc sang 6h45', 'ask', followup), {
    mode: 'act',
    content: 'À, đổi giờ kết thúc sang 6h45',
  });
});

test('English work replies keep the requested field in the chat language', () => {
  for (const [shortAnswerField, input, expected] of [
    ['deadline', '16:30', 'deadline 16:30'],
    ['deadline', '14/12 at 16:30', 'deadline 14/12 at 16:30'],
    ['finish', '9:00', 'finish at 09:00'],
    ['minutes', 'half an hour', 'for 30 minutes'],
    ['minutes', '1 minute', 'for 1 minute'],
    ['time', '8:30', 'at 08:30'],
  ] as const) {
    const followup = { hasDraftClarification: true, shortAnswerField };
    assert.deepEqual(prepareAgentTurn(input, 'ask', followup, 'en'), {
      mode: 'act',
      content: expected,
    });
  }
});

test('short duration replies fill the current draft with one explicit minute count', () => {
  const followup = { hasDraftClarification: true, shortAnswerField: 'minutes' } as const;
  for (const [input, output] of [
    ['30 phút nhé.', 'trong 30 phút'],
    ['for 45 minutes', 'trong 45 phút'],
    ['nửa tiếng', 'trong 30 phút'],
    ['half an hour', 'trong 30 phút'],
    ['1440 phút', 'trong 1440 phút'],
  ]) {
    assert.deepEqual(
      prepareAgentTurn(input, 'ask', followup),
      { mode: 'act', content: output },
      input,
    );
  }
  for (const input of [
    '30',
    '0 phút',
    '1441 phút',
    '20–30 phút',
    '1,5 phút',
    '30 phút hay 45 phút?',
    'Trong 30 phút có những việc gì?',
  ]) {
    assert.deepEqual(
      prepareAgentTurn(input, 'ask', followup),
      { mode: 'ask', content: input },
      input,
    );
  }
  assert.deepEqual(prepareAgentTurn('30 phút', 'ask', { shortAnswerField: 'minutes' }), {
    mode: 'ask',
    content: '30 phút',
  });
});

test('short vaccination time replies do not imply an end time or invent a date', () => {
  const followup = { hasDraftClarification: true, shortAnswerField: 'time' } as const;
  for (const input of ['7h30', 'lúc 07:30 nhé', 'at 7:30']) {
    assert.deepEqual(
      prepareAgentTurn(input, 'ask', followup),
      { mode: 'act', content: 'lúc 07:30' },
      input,
    );
  }
  for (const input of ['24:00', '7:30+07:00', '7:30 hoặc 8:30', 'Đàn bò đang có bao nhiêu con?']) {
    assert.deepEqual(
      prepareAgentTurn(input, 'ask', followup),
      { mode: 'ask', content: input },
      input,
    );
  }
});

test('an explicit local date and time continue the current draft without changing Ask', () => {
  const followup = { hasDraftClarification: true, shortAnswerField: 'datetime' } as const;
  for (const input of [
    'Ngày 8/12/2026 lúc 7h30 nhé.',
    ' 08/12/2026 07:30 ',
    'On 2026-12-08 at 7:30.',
    'Lúc 7h30 ngày 8/12/2026 nhé.',
    'At 7:30 on 2026-12-08',
    '2028-02-29T0:05:22',
    '8/12 lúc 7h30',
  ]) {
    assert.deepEqual(
      prepareAgentTurn(input, 'ask', followup),
      { mode: 'act', content: input.trim() },
      input,
    );
  }
  for (const input of [
    '7h30',
    'ngày 8/12/2026',
    'mai lúc 7h30',
    'lúc 7h30 ngày mai',
    '2026-02-29 07:30',
    '2026-12-08 24:00',
    '2026-12-08 07:30:60',
    '2026-12-08T07:30Z',
    '2026-12-08 07:30+07:00',
    '2026-12-08 07:30 UTC',
    'Ngày 8/12/2026 lúc 7h30 hay 8h30?',
    '8/12/2026 7h30, cho tôi xem lịch',
  ]) {
    assert.deepEqual(
      prepareAgentTurn(input, 'ask', followup),
      { mode: 'ask', content: input },
      input,
    );
  }
  const input = '8/12/2026 7h30';
  assert.deepEqual(prepareAgentTurn(input, 'ask', { shortAnswerField: 'datetime' }), {
    mode: 'ask',
    content: input,
  });
});

test('a clear feeding frequency continues the draft without guessing the end date', () => {
  const followup = { hasDraftClarification: true, shortAnswerField: 'feedingFrequency' } as const;
  for (const [input, output] of [
    ['Một lần thôi.', 'một lần'],
    ['chỉ 1 lần nhé', 'một lần'],
    ['just once', 'một lần'],
    ['mỗi ngày', 'hằng ngày'],
    ['mỗi ngày đến hết ngày 9/12/2026', 'hằng ngày đến ngày 2026-12-09'],
    ['Daily until 2028-02-29', 'hằng ngày đến ngày 2028-02-29'],
  ]) {
    assert.deepEqual(
      prepareAgentTurn(input, 'ask', followup),
      { mode: 'act', content: output },
      input,
    );
  }
  for (const input of [
    'daily until 2026-02-29',
    'hằng ngày đến chủ nhật',
    'một lần hay hằng ngày?',
    'mỗi ngày lúc 7h30',
    'đến 09/12/2026',
    'một lần, cho tôi xem lịch',
  ]) {
    assert.deepEqual(
      prepareAgentTurn(input, 'ask', followup),
      { mode: 'ask', content: input },
      input,
    );
  }
  assert.deepEqual(prepareAgentTurn('một lần', 'ask', { shortAnswerField: 'feedingFrequency' }), {
    mode: 'ask',
    content: 'một lần',
  });
});

test('cancelled drafts are recognized by server metadata, not by translated prose', () => {
  const message = {
    id: 'm1',
    role: 'ASSISTANT' as const,
    content: 'Drafting stopped.',
    createdAt: '2026-12-04T08:00:00Z',
    kind: null,
    toolName: null,
    data: { draftOutcome: 'CANCELLED' },
  };
  const translated = { ...message, content: 'Đã dừng bản nháp.' };
  assert.equal(isCancelledDraft(message), true);
  assert.equal(isCancelledDraft(translated), true);
  assert.equal(isCancelledDraft({ ...message, data: null }), false);
  assert.equal(isCancelledDraft({ ...message, role: 'USER' }), false);
  assert.equal(isCancelledDraft({ ...message, kind: 'READ', toolName: 'barn.list' }), false);
});

test('a standalone cancellation follows an open draft even when Ask is selected', () => {
  for (const phrase of [
    'Thôi.',
    'Stop!',
    'Thôi, không giao việc đó nữa.',
    'Thôi, đừng tạo nữa.',
    'Hủy bỏ bản nháp!',
    'Không cần nữa',
    'Never mind.',
    'Cancel that',
  ]) {
    assert.equal(
      resolveAgentSendMode(phrase, 'ask', { hasDraftClarification: true }),
      'act',
      phrase,
    );
    assert.equal(resolveAgentSendMode(phrase, 'ask'), 'ask', phrase);
  }
});

test('questions and mixed instructions are not treated as standalone cancellations', () => {
  for (const phrase of [
    'Thôi, cho tôi xem lịch hôm nay.',
    'Stop feeding at 08:00.',
    'Hủy bỏ bản nháp được không?',
    'Đừng tạo nữa, cho tôi xem lịch hôm nay',
    'Không cần nữa thì chuyện gì xảy ra?',
    'Cancel which one?',
    'Never mind, how many cows are there?',
  ]) {
    assert.equal(
      resolveAgentSendMode(phrase, 'ask', { hasDraftClarification: true }),
      'ask',
      phrase,
    );
  }
});

test('only a typed assistant clarification can enable the cancellation shortcut', () => {
  const data = { draftOutcome: 'CLARIFICATION' };
  assert.equal(isDraftClarification({ role: 'ASSISTANT', kind: null, toolName: null, data }), true);
  assert.equal(isDraftClarification({ role: 'ASSISTANT' }), false);
  assert.equal(
    isDraftClarification({ role: 'ASSISTANT', data: { draftOutcome: 'CANCELLED' } }),
    false,
  );
  assert.equal(isDraftClarification({ role: 'ASSISTANT', kind: 'CLARIFICATION', data }), false);
  assert.equal(isDraftClarification({ role: 'USER', data }), false);
});

test('herd report facts preserve zero, lead with active cattle, and omit internal flags', () => {
  assert.deepEqual(
    herdReadFacts({
      totalCattleCount: 5,
      exitedCattleCount: 3,
      activeCattleCount: 0,
      soldCattleCount: 2,
      byBarnGroupCount: 1,
      byProductionBatchTruncated: true,
    }),
    {
      counts: [
        { key: 'activeCattleCount', value: 0 },
        { key: 'soldCattleCount', value: 2 },
        { key: 'exitedCattleCount', value: 3 },
        { key: 'totalCattleCount', value: 5 },
      ],
      truncated: true,
    },
  );
  assert.deepEqual(herdReadFacts({ activeCattleCount: null, soldCattleCount: '0' }).counts, []);
});

test('questions about assigning work stay read-only even when they contain assignment words', () => {
  for (const question of [
    'Hôm nay tôi đã giao việc gì cho anh A?',
    'Cho tôi xem việc đã giao cho anh A hôm nay',
    'Giao việc nào cho anh A hôm nay',
    'Đừng giao việc mới cho anh A',
    'Assign which task to Alex today?',
    'Nhờ @Lô Văn A kiểm tra lịch bắt đầu 05:00, hạn 08:00',
    'Nhờ @Lô Văn A cho biết lịch bắt đầu 05:00, hạn 08:00',
    'Nhờ @Lô Văn A dọn máng ăn',
    'Nhờ @Lô Văn A đừng dọn máng ăn, bắt đầu 05:00, hạn 08:00',
  ]) {
    assert.equal(resolveAgentSendMode(question, 'ask'), 'ask', question);
  }
});

test('explicit assignment requests in Ask open the existing proposal route', () => {
  for (const request of [
    'Giao việc dọn máng cho anh A',
    'Giao việc: dọn máng cho anh A',
    'Giao anh A dọn máng lúc 6h45',
    'Giúp tôi giao cho anh A việc dọn máng',
    'Please assign Alex to clean the trough',
    'Nhờ @Lô Văn A dọn máng ăn, bắt đầu 2026-12-04 05:00, hạn 2026-12-04 08:00, bận đến 2026-12-04 05:45',
  ]) {
    assert.equal(resolveAgentSendMode(request, 'ask'), 'act', request);
  }
});

test('a later hold or explicit lookup keeps a mixed assignment in Ask without discarding either clause', () => {
  const followup = { awaitingDraftFinish: true, hasDraftClarification: true };
  for (const input of [
    'Giao việc dọn máng cho anh A, khoan tạo đề xuất.',
    'Giao việc dọn máng cho anh A nhưng đừng tạo lịch nhé',
    'Nhờ @Lô Văn A dọn máng, bắt đầu 05:00, hạn 08:00, chưa tạo nhé',
    'Giao việc dọn máng cho anh A; cho tôi xem lịch hôm nay',
    'Giao việc dọn máng cho anh A rồi cho tôi biết lịch hôm nay',
    'Giao việc dọn máng cho anh A\nchỉ xem lịch hôm nay thôi',
    'Assign Alex to clean the trough, then show me today’s schedule.',
    'Assign Alex to clean the trough but don’t create it yet.',
  ]) {
    assert.deepEqual(prepareAgentTurn(input, 'ask', followup), { mode: 'ask', content: input });
  }
});

test('an assignment may contain several duties without turning into a lookup', () => {
  for (const input of [
    'Giao việc kiểm tra lịch cho ăn và dọn máng cho anh A',
    'Giao việc dọn máng cho anh A; sau đó kiểm tra cửa chuồng',
    'Assign Alex to clean the trough and check the gate.',
  ]) {
    assert.deepEqual(prepareAgentTurn(input, 'ask'), { mode: 'act', content: input });
  }

  const explicit = 'Giao việc dọn máng cho anh A rồi cho tôi xem lịch hôm nay';
  assert.deepEqual(prepareAgentTurn(explicit, 'act'), { mode: 'act', content: explicit });
});

test('natural deadline extensions in Ask require a revisable proposal', () => {
  for (const [text, minutes] of [
    ['Cho hạn thêm 15 phút nữa, các thông tin còn lại giữ nguyên nhé', /\b15\b/],
    ['Cho han them 15 phut nua, cac thong tin con lai giu nguyen nhe', /\b15\b/],
    ['Dời hạn chót thêm 25 phút nữa nhé.', /\b25\b/],
  ] as const) {
    assert.equal(prepareAgentTurn(text, 'ask').mode, 'ask', text);
    const edit = prepareAgentTurn(text, 'ask', { hasRevisableProposal: true });
    assert.equal(edit.mode, 'act', text);
    assert.match(edit.content, minutes);
  }
});

test('absolute deadline edits with and without accents preserve the requested time', () => {
  for (const text of ['Đổi hạn chót thành 16:15', 'Doi han chot thanh 16:15']) {
    assert.equal(prepareAgentTurn(text, 'ask').mode, 'ask', text);
    const edit = prepareAgentTurn(text, 'ask', { hasRevisableProposal: true });
    assert.equal(edit.mode, 'act', text);
    assert.match(edit.content, /16:15/);
  }
});

test('a repeated assignee and dated deadline stay intact on the way to the editor', () => {
  for (const content of [
    'Vẫn Lô Văn A, chỉ đổi hạn hoàn thành thành 17:15 ngày 23/12/2026 thôi',
    'Van Lo Van A, chi doi han chot sang 17h15 ngay 23/12/2026 nhe',
    'Chỉ sửa hạn hoàn thành thành 17:15',
  ]) {
    assert.equal(prepareAgentTurn(content, 'ask').mode, 'ask');
    for (const followup of [{ hasRevisableProposal: true }, { hasDraftClarification: true }]) {
      assert.deepEqual(prepareAgentTurn(content, 'ask', followup), { mode: 'act', content });
    }
  }
});

test('route complete Vietnamese deadline corrections without rewriting the user input', () => {
  const pending = { hasRevisableProposal: true };
  const waiting = { hasDraftClarification: true, shortAnswerField: 'deadline' } as const;
  for (const content of [
    'Thôi, đổi hạn chót thành 15:15 ngày 23/12 nhé, giữ nguyên giờ làm.',
    'Khoan, chỉ sửa hạn chót thành 16:45 thôi, giữ nguyên bản nháp vừa tạo nhé.',
    'Vậy cho hạn 16 giờ 30 nhé.',
    'Vay cho han 16 gio 30 phut nhe',
    'Cho hạn 16g30',
    'Cho hạn 16h30p',
    'Cho hạn 4 giờ rưỡi chiều nhé.',
    'Cho hạn 17 giờ kém 15',
    'Cho hạn 16:30:25 ngày 24/12',
  ]) {
    assert.equal(prepareAgentTurn(content, 'ask').mode, 'ask');
    for (const followup of [pending, waiting]) {
      assert.deepEqual(prepareAgentTurn(content, 'ask', followup), { mode: 'act', content });
    }
  }
  for (const content of ['17 giờ kém 15', '16 giờ rưỡi', '4 giờ rưỡi chiều']) {
    assert.equal(prepareAgentTurn(content, 'ask', pending).mode, 'ask');
    assert.deepEqual(prepareAgentTurn(content, 'ask', waiting), { mode: 'act', content });
  }
  for (const content of [
    'Vậy cho hạn 16 giờ 30 được không?',
    'Thôi, không đổi hạn 16:30',
    'Cho hạn 16 giờ 30 rồi xem lịch',
    'Cho hạn 16 giờ 30 hay 17 giờ 30?',
  ]) {
    assert.equal(prepareAgentTurn(content, 'ask', waiting).mode, 'ask');
  }
});

test('route whole hours only for the requested deadline or an explicit edit', () => {
  const pending = { hasRevisableProposal: true };
  const waiting = { hasDraftClarification: true, shortAnswerField: 'deadline' } as const;
  for (const content of ['17 giờ', 'lúc 5 giờ', '5 giờ chiều', '17g', '17 gio nhe']) {
    assert.equal(prepareAgentTurn(content, 'ask', pending).mode, 'ask', content);
    assert.equal(prepareAgentTurn(content, 'ask', waiting).mode, 'act', content);
    assert.equal(resolveAgentSendMode(content, 'ask', waiting), 'act', content);
  }
  for (const content of ['Cho hạn 17 giờ', 'Cho han 17g', 'Đổi hạn sang 5 giờ chiều']) {
    assert.equal(prepareAgentTurn(content, 'ask').mode, 'ask', content);
    assert.deepEqual(prepareAgentTurn(content, 'ask', pending), { mode: 'act', content });
  }
  for (const content of ['17', '17 giờ rồi xem lịch', '17 giờ hay 18 giờ?', 'Cho hạn 25 giờ']) {
    assert.equal(prepareAgentTurn(content, 'ask', waiting).mode, 'ask', content);
  }
});

test('a work edit clarification still accepts a short named deadline, not an unlabelled clock', () => {
  for (const [prompt, content] of [
    [
      'Bạn muốn sửa thông tin nào? Ví dụ: đổi giờ bắt đầu sang 16:00, kết thúc 16:45, hạn 17:30.',
      'Hạn 17:15',
    ],
    ['Bạn muốn sửa thông tin nào?', 'Cho hạn thêm 15 phút'],
    ['Which details should I change? For example: change the start to 16:00.', 'Deadline 17:15'],
    ['Hạn hoàn thành không thể sớm hơn giờ kết thúc dự kiến.', 'Hạn hoàn thành 17:15'],
  ] as const) {
    const followup = { hasDraftClarification: true, shortAnswerField: shortAnswerFieldOf(prompt) };
    assert.equal(missingOf(prompt), null);
    assert.deepEqual(prepareAgentTurn(content, 'ask', followup), { mode: 'act', content });
    assert.equal(prepareAgentTurn('Hạn 17:15 có trùng lịch không?', 'ask', followup).mode, 'ask');
    if (followup.shortAnswerField !== 'deadline')
      assert.equal(prepareAgentTurn('17:15', 'ask', followup).mode, 'ask');
  }
  for (const shortAnswerField of [null, 'assignee', 'feedingFrequency'] as const)
    assert.equal(
      prepareAgentTurn('Hạn 17:15', 'ask', { hasDraftClarification: true, shortAnswerField }).mode,
      'ask',
    );
});

test('a pending proposal does not turn a question or a new assignment into a deadline edit', () => {
  const pending = { hasRevisableProposal: true };
  for (const content of [
    'Cho hạn thêm 15 phút nữa được không?',
    'Dời hạn thêm 15 phút thì có trùng lịch không?',
    'Cho han them 15 phut roi cho minh xem lich hom nay',
  ]) {
    assert.deepEqual(prepareAgentTurn(content, 'ask', pending), { mode: 'ask', content });
  }
  const content = 'Giao việc dọn máng cho anh A lúc 15:00, hạn chót 16:15';
  assert.deepEqual(prepareAgentTurn(content, 'ask', pending), { mode: 'act', content });
});

test('the explicit proposal mode remains selected for a short draft clarification', () => {
  assert.equal(resolveAgentSendMode('À, đổi giờ kết thúc sang 6h45', 'act'), 'act');
  assert.equal(resolveAgentSendMode('À, đổi giờ kết thúc sang 6h45', 'ask'), 'ask');
  // After a proposal exists, an explicit finish edit goes to Act; Core replaces the pending proposal.
  for (const edit of [
    'À, đổi giờ kết thúc sang 6h45',
    'đổi giờ kết thúc sang 9h',
    'sửa kết thúc thành 9 giờ',
  ])
    assert.equal(resolveAgentSendMode(edit, 'ask', { hasRevisableProposal: true }), 'act', edit);
  assert.equal(
    resolveAgentSendMode('Đàn bò có bao nhiêu con?', 'ask', { hasRevisableProposal: true }),
    'ask',
  );
});

test('a finish correction follows a targeted clarification without redirecting a new lookup', () => {
  const correction = 'À, đổi giờ kết thúc sang 6h45';
  assert.equal(resolveAgentSendMode(correction, 'ask', { awaitingDraftFinish: true }), 'act');
  assert.equal(resolveAgentSendMode(correction, 'ask'), 'ask');
  assert.equal(
    resolveAgentSendMode('Đàn bò hiện có bao nhiêu con?', 'ask', { awaitingDraftFinish: true }),
    'ask',
  );
  assert.equal(
    resolveAgentSendMode('Đổi giờ kết thúc sang 6:45 hay 7:45?', 'ask', {
      awaitingDraftFinish: true,
    }),
    'ask',
  );
});

test('classifyAgentFailure never blames the network for 4xx/404/quota errors and disables retry on deterministic failures', () => {
  const notFound = classifyAgentFailure(
    { status: 404, code: 'RESOURCE_NOT_FOUND', serverMessage: 'Cattle not found' },
    { activeCattleCount: 3 },
  );
  assert.equal(notFound.kind, 'not_found_resource');
  assert.equal(notFound.retryable, false);
  assert.equal(notFound.suggestNewConversation, false);

  const notFoundEmpty = classifyAgentFailure(
    { status: 404, code: 'RESOURCE_NOT_FOUND', serverMessage: 'Cattle not found' },
    { activeCattleCount: 0 },
  );
  assert.equal(notFoundEmpty.kind, 'not_found_empty_herd');
  assert.equal(notFoundEmpty.retryable, false);

  const deadConversation = classifyAgentFailure({
    status: 404,
    code: 'AGENT_CONVERSATION_NOT_FOUND',
    serverMessage: 'Conversation not found',
  });
  assert.equal(deadConversation.kind, 'not_found_conversation');
  assert.equal(deadConversation.retryable, false);
  assert.equal(deadConversation.suggestNewConversation, true);

  const forbidden = classifyAgentFailure({ status: 403, code: 'FORBIDDEN' });
  assert.equal(forbidden.kind, 'forbidden');
  assert.equal(forbidden.retryable, false);

  const unauthorized = classifyAgentFailure({ status: 401, code: 'UNAUTHORIZED' });
  assert.equal(unauthorized.kind, 'unauthorized');
  assert.equal(unauthorized.retryable, false);

  const badInput = classifyAgentFailure({ status: 400, code: 'INVALID_INPUT' });
  assert.equal(badInput.kind, 'invalid_input');
  assert.equal(badInput.retryable, false);

  const tooLarge = classifyAgentFailure({ status: 413, code: 'REQUEST_TOO_LARGE' });
  assert.equal(tooLarge.kind, 'request_too_large');
  assert.equal(tooLarge.retryable, false);

  const ambiguous = classifyAgentFailure({
    status: 409,
    code: 'CONFLICT',
    serverMessage: 'Ambiguous cattle code',
  });
  assert.equal(ambiguous.kind, 'ambiguous_cattle');
  assert.equal(ambiguous.retryable, false);
  assert.equal(ambiguous.suggestNewConversation, false);

  const notIncluded = classifyAgentFailure({ status: 403, code: 'FEATURE_NOT_INCLUDED' });
  assert.equal(notIncluded.kind, 'feature_not_included');
  assert.equal(notIncluded.retryable, false);

  const quotaOut = classifyAgentFailure({ status: 429, code: 'AI_USAGE_LIMIT_EXCEEDED' });
  assert.equal(quotaOut.kind, 'usage_limit_exceeded');
  assert.equal(quotaOut.retryable, false);
});

test('scheduling conflicts need an edit, never a blind retry or a new conversation', () => {
  for (const [code, kind] of [
    ['WORK_TASK_TIME_CONFLICT', 'time_conflict'],
    ['WORK_TASK_TIME_UNVERIFIED', 'time_unverified'],
  ]) {
    assert.deepEqual(classifyAgentFailure({ status: 409, code }), {
      kind,
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    });
  }
});

test('only a known full conversation suggests a new one after a conflict', () => {
  for (const serverMessage of [
    'Conversation changed while planning action draft',
    'Draft context changed while planning action draft',
    undefined,
  ]) {
    const failure = classifyAgentFailure({ status: 409, code: 'CONFLICT', serverMessage });
    assert.equal(failure.kind, 'conflict');
    assert.equal(failure.retryable, false);
    assert.equal(failure.suggestNewConversation, false);
  }

  const full = classifyAgentFailure({
    status: 409,
    code: 'CONFLICT',
    serverMessage: 'Agent conversation is full',
  });
  assert.equal(full.kind, 'conversation_full');
  assert.equal(full.retryable, false);
  assert.equal(full.suggestNewConversation, true);
});

test('only the known protected-input rejection asks the user to remove sensitive details', () => {
  const rejection = 'Do not include credentials or payment details in agent messages';
  for (const serverMessage of ['Invalid input data provided', `Unexpected error: ${rejection}`]) {
    const failure = classifyAgentFailure({ status: 400, code: 'INVALID_INPUT', serverMessage });
    assert.equal(failure.kind, 'invalid_input');
  }

  const sensitive = classifyAgentFailure({
    status: 400,
    code: 'INVALID_INPUT',
    serverMessage: rejection,
  });
  assert.equal(sensitive.kind, 'sensitive_input');
  assert.equal(sensitive.retryable, false);
  assert.equal(sensitive.suggestNewConversation, false);
});

test('classifyAgentFailure distinguishes idempotent same-key retries from terminal fresh-key retries', () => {
  const inProgress = classifyAgentFailure({ status: 409, code: 'AI_REQUEST_IN_PROGRESS' });
  assert.equal(inProgress.kind, 'request_in_progress');
  assert.equal(inProgress.retryable, true);
  assert.equal(inProgress.freshKeyOnRetry, false);

  const rateLimitedRedis = classifyAgentFailure({ status: 429, code: 'TOO_MANY_REQUESTS' });
  assert.equal(rateLimitedRedis.kind, 'rate_limited');
  assert.equal(rateLimitedRedis.retryable, true);
  assert.equal(rateLimitedRedis.freshKeyOnRetry, false);

  const rateLimitedProvider = classifyAgentFailure({
    status: 429,
    code: 'AI_PROVIDER_RATE_LIMITED',
  });
  assert.equal(rateLimitedProvider.kind, 'rate_limited');
  assert.equal(rateLimitedProvider.retryable, true);
  assert.equal(rateLimitedProvider.freshKeyOnRetry, false);

  const expired = classifyAgentFailure({ status: 409, code: 'AI_REQUEST_EXPIRED' });
  assert.equal(expired.kind, 'request_expired');
  assert.equal(expired.retryable, true);
  assert.equal(expired.freshKeyOnRetry, true);

  const unavailable = classifyAgentFailure({ status: 503, code: 'SERVICE_UNAVAILABLE' });
  assert.equal(unavailable.kind, 'provider_unavailable');
  assert.equal(unavailable.retryable, true);
  assert.equal(unavailable.freshKeyOnRetry, false);

  const serverError = classifyAgentFailure({ status: 500, code: 'INTERNAL_SERVER_ERROR' });
  assert.equal(serverError.kind, 'server_error');
  assert.equal(serverError.retryable, true);
  assert.equal(serverError.freshKeyOnRetry, false);

  const networkStatusZero = classifyAgentFailure({ status: 0, code: 'NETWORK' });
  assert.equal(networkStatusZero.kind, 'network');
  assert.equal(networkStatusZero.retryable, true);
  assert.equal(networkStatusZero.freshKeyOnRetry, false);

  const fetchThrow = classifyAgentFailure(new TypeError('Failed to fetch'));
  assert.equal(fetchThrow.kind, 'network');
  assert.equal(fetchThrow.retryable, true);
  assert.equal(fetchThrow.freshKeyOnRetry, false);
});

test('retries uncertain gateway failures with the current key until Core marks a terminal replay', () => {
  for (const [status, code] of [
    [502, 'UNKNOWN_ERROR'],
    [503, 'UNKNOWN_ERROR'],
    [504, 'UNKNOWN_ERROR'],
    [503, 'SERVICE_UNAVAILABLE'],
    [503, 'AI_PROVIDER_CIRCUIT_OPEN'],
    [500, 'INTERNAL_SERVER_ERROR'],
  ] as const) {
    const failure = classifyAgentFailure({ status, code });
    assert.equal(failure.retryable, true);
    assert.equal(failure.freshKeyOnRetry, false, `${status} ${code}`);
  }
  const terminal = classifyAgentFailure({
    status: 503,
    code: 'SERVICE_UNAVAILABLE',
    data: { retryKeyPolicy: 'NEW_KEY' },
  });
  assert.equal(terminal.freshKeyOnRetry, true);
  const pending = classifyAgentFailure({
    status: 409,
    code: 'AI_REQUEST_IN_PROGRESS',
    data: { retryKeyPolicy: 'NEW_KEY' },
  });
  assert.equal(pending.freshKeyOnRetry, false);
});

test('extractExplicitCattleCodes extracts ear tags without false positives on dates, weights, breeds or UUIDs', () => {
  assert.deepEqual(extractExplicitCattleCodes('Bò SC-26001 đang thế nào?'), ['SC-26001']);
  assert.deepEqual(extractExplicitCattleCodes('So sánh bò SC-26001 và sc-27005'), [
    'SC-26001',
    'sc-27005',
  ]);
  assert.deepEqual(extractExplicitCattleCodes('Kiểm tra mã bò B001 giúp tôi'), ['B001']);
  assert.deepEqual(
    extractExplicitCattleCodes('Ghi nhận cân bò VN012 lúc 2026-11-26 07:00 khối lượng 320 kg'),
    ['VN012'],
  );
  assert.deepEqual(extractExplicitCattleCodes('Bò đang thế nào?'), []);
  assert.deepEqual(extractExplicitCattleCodes('Đàn bò hiện có bao nhiêu con?'), []);
  assert.deepEqual(extractExplicitCattleCodes('Bò giống HF ở chuồng A'), []);
  assert.deepEqual(
    extractExplicitCattleCodes(
      'Giao việc Dọn máng ăn cho thành viên 21000000-0000-0000-0000-000000000002 bắt đầu 2026-11-27 07:00',
    ),
    [],
  );
  assert.deepEqual(
    extractExplicitCattleCodes('Ghi nhận cân bò nặng 320 kg ngày 26/11/2026 lúc 07:00'),
    [],
  );
});

test('matchCattleCodeInList mirrors exact-then-case-insensitive cattle resolution without substring false matches', () => {
  assert.equal(matchCattleCodeInList('SC-27001', ['SC-27001', 'SC-27005']), 'found');
  assert.equal(matchCattleCodeInList('sc-27001', ['SC-27001', 'SC-27005']), 'found');
  assert.equal(matchCattleCodeInList('SC-27001', ['SC-270010', 'SC-27005']), 'missing');
  assert.equal(matchCattleCodeInList('SC-26001', []), 'missing');
  assert.equal(matchCattleCodeInList('Amb-1', ['AMB-1', 'amb-1']), 'ambiguous');
  assert.equal(matchCattleCodeInList('AMB-1', ['AMB-1', 'amb-1']), 'found');
});

test('buildSuggestionSpecs never fabricates SC-26001 or fake barns on an empty farm', () => {
  const emptyOwner = buildSuggestionSpecs({
    cattleCode: null,
    barnName: null,
    person: null,
    owner: true,
  });
  assert.equal(
    emptyOwner.some(
      (s) => s.kind === 'ask_cow' || s.kind === 'act_weigh' || s.kind === 'plan_clean',
    ),
    false,
  );
  assert.equal(
    emptyOwner.some((s) => s.kind === 'ask_barn'),
    false,
  );
  assert.deepEqual(
    emptyOwner.map((s) => s.kind),
    ['ask_herd_count', 'ask_barns_overview', 'ask_health_month', 'ask_today_work', 'ask_stock'],
  );

  const emptyWorker = buildSuggestionSpecs({
    cattleCode: null,
    barnName: null,
    person: null,
    owner: false,
  });
  assert.deepEqual(
    emptyWorker.map((s) => s.kind),
    [
      'ask_herd_count',
      'ask_barns_overview',
      'ask_health_month',
      'ask_today_work',
      'ask_vaccination',
    ],
  );

  const populatedOwner = buildSuggestionSpecs({
    cattleCode: 'SC-27001',
    barnName: 'Chuồng B',
    person: { id: 'p1', name: 'An' },
    owner: true,
  });
  assert.deepEqual(
    populatedOwner.map((s) => s.kind),
    ['ask_cow', 'ask_barn', 'ask_health_month', 'plan_clean', 'plan_assign', 'act_weigh'],
  );
  assert.equal(populatedOwner[0].kind === 'ask_cow' && populatedOwner[0].cow, 'SC-27001');
  assert.equal(populatedOwner[1].kind === 'ask_barn' && populatedOwner[1].barn, 'Chuồng B');
});

test('buildSuggestionSpecs offers the feeding plan only for owners with a real barn and a kg feed', () => {
  const base = { cattleCode: null, barnName: 'Chuồng B', person: null };
  const kinds = (owner: boolean, feedName: string | null) =>
    buildSuggestionSpecs({ ...base, owner, feedName }).map((s) => s.kind);
  assert.equal(kinds(true, 'Cỏ voi').includes('plan_feed'), true);
  assert.equal(kinds(true, null).includes('plan_feed'), false);
  assert.equal(kinds(false, 'Cỏ voi').includes('plan_feed'), false);
  assert.equal(
    buildSuggestionSpecs({ ...base, barnName: null, owner: true, feedName: 'Cỏ voi' }).some(
      (s) => s.kind === 'plan_feed',
    ),
    false,
  );
});
