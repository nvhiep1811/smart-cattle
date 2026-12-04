/* eslint-disable lingui/no-unlocalized-strings -- unit test inputs and assertions */
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildSuggestionSpecs,
  classifyAgentFailure,
  extractExplicitCattleCodes,
  herdReadFacts,
  matchCattleCodeInList,
  resolveAgentSendMode,
} from '../assistantFeedback.ts';

test('herd report facts preserve zero, lead with active cattle, and omit internal flags', () => {
  assert.deepEqual(herdReadFacts({
    totalCattleCount: 5, exitedCattleCount: 3, activeCattleCount: 0, soldCattleCount: 2,
    byBarnGroupCount: 1, byProductionBatchTruncated: true,
  }), {
    counts: [
      { key: 'activeCattleCount', value: 0 },
      { key: 'soldCattleCount', value: 2 },
      { key: 'exitedCattleCount', value: 3 },
      { key: 'totalCattleCount', value: 5 },
    ],
    truncated: true,
  });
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

test('the explicit proposal mode remains selected for a short draft clarification', () => {
  assert.equal(resolveAgentSendMode('À, đổi giờ kết thúc sang 6h45', 'act'), 'act');
  assert.equal(resolveAgentSendMode('À, đổi giờ kết thúc sang 6h45', 'ask'), 'ask');
});

test('a finish correction follows a targeted clarification without redirecting a new lookup', () => {
  const correction = 'À, đổi giờ kết thúc sang 6h45';
  assert.equal(resolveAgentSendMode(correction, 'ask', true), 'act');
  assert.equal(resolveAgentSendMode(correction, 'ask', false), 'ask');
  assert.equal(resolveAgentSendMode('Đàn bò hiện có bao nhiêu con?', 'ask', true), 'ask');
  assert.equal(resolveAgentSendMode('Đổi giờ kết thúc sang 6:45 hay 7:45?', 'ask', true), 'ask');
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

  const fullConflict = classifyAgentFailure({
    status: 409,
    code: 'CONFLICT',
    serverMessage: 'Conversation full',
  });
  assert.equal(fullConflict.kind, 'conflict');
  assert.equal(fullConflict.retryable, false);
  assert.equal(fullConflict.suggestNewConversation, true);

  const notIncluded = classifyAgentFailure({ status: 403, code: 'FEATURE_NOT_INCLUDED' });
  assert.equal(notIncluded.kind, 'feature_not_included');
  assert.equal(notIncluded.retryable, false);

  const quotaOut = classifyAgentFailure({ status: 429, code: 'AI_USAGE_LIMIT_EXCEEDED' });
  assert.equal(quotaOut.kind, 'usage_limit_exceeded');
  assert.equal(quotaOut.retryable, false);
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
  assert.equal(rateLimitedProvider.freshKeyOnRetry, true);

  const expired = classifyAgentFailure({ status: 409, code: 'AI_REQUEST_EXPIRED' });
  assert.equal(expired.kind, 'request_expired');
  assert.equal(expired.retryable, true);
  assert.equal(expired.freshKeyOnRetry, true);

  const unavailable = classifyAgentFailure({ status: 503, code: 'SERVICE_UNAVAILABLE' });
  assert.equal(unavailable.kind, 'provider_unavailable');
  assert.equal(unavailable.retryable, true);
  assert.equal(unavailable.freshKeyOnRetry, true);

  const serverError = classifyAgentFailure({ status: 500, code: 'INTERNAL_SERVER_ERROR' });
  assert.equal(serverError.kind, 'server_error');
  assert.equal(serverError.retryable, true);
  assert.equal(serverError.freshKeyOnRetry, true);

  const networkStatusZero = classifyAgentFailure({ status: 0, code: 'NETWORK' });
  assert.equal(networkStatusZero.kind, 'network');
  assert.equal(networkStatusZero.retryable, true);
  assert.equal(networkStatusZero.freshKeyOnRetry, false);

  const fetchThrow = classifyAgentFailure(new TypeError('Failed to fetch'));
  assert.equal(fetchThrow.kind, 'network');
  assert.equal(fetchThrow.retryable, true);
  assert.equal(fetchThrow.freshKeyOnRetry, false);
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
    emptyOwner.some((s) => s.kind === 'ask_cow' || s.kind === 'act_weigh' || s.kind === 'plan_clean'),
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
    ['ask_herd_count', 'ask_barns_overview', 'ask_health_month', 'ask_today_work', 'ask_vaccination'],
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
