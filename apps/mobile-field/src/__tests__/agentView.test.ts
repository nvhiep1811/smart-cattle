import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import type { AgentMessage, Proposal } from '../api/agent.api.ts';
import {
  classifyAgentFailure,
  countdown,
  formatAiWindowReset,
  pairProposals,
  pickMode,
  proposalFields,
  proposalState,
  readView,
  toServerText,
} from '../features/assistant/utils/agentView.ts';

const proposal = (over: Partial<Proposal> = {}): Proposal => ({
  proposalId: 'p1',
  conversationId: 'c1',
  farmId: 'f1',
  toolName: 'growth_record.create',
  targetResource: { kind: 'CATTLE', id: 'cow-1' },
  proposedChanges: {
    cattleId: 'cow-1',
    cattleCode: 'SC-27001',
    measuredAt: '2026-11-23T08:00:00',
    weightKg: 352,
    note: '',
  },
  confirmationStatus: 'PENDING',
  executionStatus: 'NOT_EXECUTED',
  expiresAt: '2026-11-23T08:10:00Z',
  ...over,
});
const msg = (over: Partial<AgentMessage>): AgentMessage => ({
  id: 'm',
  role: 'ASSISTANT',
  content: '',
  createdAt: '2026-11-23T08:00:00Z',
  ...over,
});
const at = (iso: string) => new Date(iso).getTime();

describe("the worker's assistant", () => {
  it('shows the herd count before history and treats group limits as a note, not a metric', () => {
    const view = readView(
      msg({
        kind: 'READ',
        toolName: 'herd.report',
        data: {
          byProductionBatchGroupCount: 8,
          exitedCattleCount: 3,
          byProductionBatchTruncated: true,
          soldCattleCount: 2,
          totalCattleCount: 5,
          byBarnTruncated: false,
          activeCattleCount: 0,
          byBarnGroupCount: 1,
        },
      }),
    );
    assert.deepEqual(view.facts, [
      { key: 'activeCattleCount', value: 0 },
      { key: 'soldCattleCount', value: 2 },
      { key: 'exitedCattleCount', value: 3 },
      { key: 'totalCattleCount', value: 5 },
    ]);
    assert.equal(view.truncated, true);
  });

  it('does not invent a zero when the herd count is missing or invalid', () => {
    for (const activeCattleCount of [null, undefined, '0', -1, 1.5]) {
      const view = readView(
        msg({
          kind: 'READ',
          toolName: 'herd.report',
          data: {
            activeCattleCount,
            byBarnGroupCount: 0,
            byBarnTruncated: false,
          },
        }),
      );
      assert.deepEqual(view.facts, []);
    }
  });

  it('shows the ratio before feed and gain without treating internal data as a report metric', () => {
    const view = readView(
      msg({
        kind: 'READ',
        toolName: 'fcr.summary',
        data: {
          totalGainKg: 50,
          totalFeedKg: 260,
          fcr: 5.2,
          reasons: [],
          currency: 'VND',
          recordedFeedCost: 99,
        },
      }),
    );
    assert.deepEqual(view.facts, [
      { key: 'fcr', value: 5.2 },
      { key: 'totalFeedKg', value: 260 },
      { key: 'totalGainKg', value: 50 },
    ]);
    assert.equal(view.fcrUnavailable, false);
  });

  it('distinguishes unavailable FCR from zero and keeps only known missing-data reasons', () => {
    const view = readView(
      msg({
        kind: 'READ',
        toolName: 'fcr.summary',
        data: {
          fcr: null,
          totalFeedKg: 0,
          totalGainKg: -5,
          reasons: ['NO_FEED_DATA', 'NO_FEED_DATA', 'UNRECOGNIZED', 'MISSING_BOUNDARY_WEIGHT'],
        },
      }),
    );
    assert.equal(view.fcrUnavailable, true);
    assert.deepEqual(view.facts, [
      { key: 'totalFeedKg', value: 0 },
      { key: 'totalGainKg', value: -5 },
    ]);
    assert.deepEqual(view.fcrReasons, ['NO_FEED_DATA', 'MISSING_BOUNDARY_WEIGHT']);
  });

  it('does not coerce strings and non-finite values into FCR metrics', () => {
    const view = readView(
      msg({
        kind: 'READ',
        toolName: 'fcr.summary',
        data: {
          fcr: '0',
          totalFeedKg: Infinity,
          totalGainKg: null,
        },
      }),
    );
    assert.equal(view.fcrUnavailable, true);
    assert.deepEqual(view.facts, []);
  });

  it('tells where a record stands, the clock deciding when the server has not said yet', () => {
    const now = at('2026-11-23T08:05:00Z');
    assert.equal(proposalState(proposal(), now), 'pending');
    assert.equal(
      proposalState(proposal({ confirmationStatus: 'CONFIRMED_PENDING_EXECUTION' }), now),
      'confirmed',
    );
    assert.equal(proposalState(proposal({ executionStatus: 'SUCCEEDED' }), now), 'done');
    assert.equal(proposalState(proposal({ confirmationStatus: 'REJECTED' }), now), 'rejected');
    assert.equal(proposalState(proposal(), at('2026-11-23T08:10:01Z')), 'expired');
    assert.equal(countdown('2026-11-23T08:10:00Z', now), '05:00');
    assert.equal(countdown('2026-11-23T08:10:00Z', at('2026-11-23T08:11:00Z')), null);
  });

  it('lists what a weight record writes, the cow by its ear tag, empty notes left out', () => {
    assert.deepEqual(proposalFields(proposal()), [
      { field: 'cow', id: 'cow-1', code: 'SC-27001' },
      { field: 'weight', kg: 352 },
      { field: 'when', at: '2026-11-23T08:00:00' },
    ]);
  });

  it('turns a sentence that says what was done into a record, and leaves questions as questions', () => {
    assert.equal(pickMode('Ghi cân bò SC-27001 nặng 352 kg', 'ask'), 'act');
    assert.equal(pickMode('Đã cho ăn chuồng A 40 kg', 'ask'), 'act');
    assert.equal(pickMode('Bò SC-27001 đang thế nào?', 'ask'), 'ask');
    assert.equal(pickMode('Bò SC-27001 đang thế nào?', 'act'), 'act');
  });

  it('pairs each proposal with the draft turn written with it, never with an answer to a question', () => {
    const messages = [
      msg({ id: 'q', role: 'USER', createdAt: '2026-11-23T08:00:00Z' }),
      msg({ id: 'read', kind: 'READ', createdAt: '2026-11-23T08:00:01Z' }),
      msg({ id: 'draft', kind: null, createdAt: '2026-11-23T08:02:00Z' }),
    ];
    const paired = pairProposals(messages, [
      { proposal: proposal(), createdAt: '2026-11-23T08:02:01Z' },
      { proposal: proposal({ proposalId: 'old' }), createdAt: '2026-11-22T08:00:00Z' },
    ]);
    assert.deepEqual(
      [...paired.entries()].map(([m, p]) => [m, p.proposalId]),
      [['draft', 'p1']],
    );
  });

  it('never pairs a cancelled draft with a nearby proposal, even if its timestamp is closer', () => {
    const messages = [
      msg({ id: 'draft', createdAt: '2026-11-23T08:00:00.050Z' }),
      msg({
        id: 'cancelled',
        createdAt: '2026-11-23T08:00:00.200Z',
        data: { draftOutcome: 'CANCELLED' },
      }),
    ];
    const paired = pairProposals(messages, [
      { proposal: proposal(), createdAt: '2026-11-23T08:00:00.195Z' },
    ]);
    assert.equal(paired.get('draft')?.proposalId, 'p1');
    assert.equal(paired.has('cancelled'), false);
  });

  it('shows a lookup as short lines and never a price, even if a tool returns one', () => {
    const view = readView(
      msg({
        kind: 'READ',
        data: {
          items: [
            { id: 'a', code: 'SC-27001', status: 'ACTIVE', purchasePrice: 18000000, barnId: 'b' },
            { id: 'b', code: 'SC-27002', currentWeightKg: 340, note: 'x' },
          ],
          page: { totalElements: 12 },
        },
      }),
    );
    assert.equal(view.total, 12);
    assert.deepEqual(view.items, [
      { key: 'a', title: 'SC-27001', facts: [{ key: 'status', value: 'ACTIVE' }] },
      { key: 'b', title: 'SC-27002', facts: [{ key: 'currentWeightKg', value: 340 }] },
    ]);
    const one = readView(
      msg({ kind: 'READ', data: { code: 'SC-27001', purchasePrice: 1, totalAmount: 2 } }),
    );
    assert.deepEqual(one.facts, [{ key: 'code', value: 'SC-27001' }]);
  });

  it('gives a record its absolute moment: words become the date, and now is added when none was said', () => {
    const now = new Date(2026, 10, 23, 9, 46);
    assert.equal(
      toServerText('Ghi cân bò SC-27001 nặng 352 kg', now),
      'Ghi cân bò SC-27001 nặng 352 kg ngày 23/11/2026 lúc 09:46',
    );
    assert.equal(
      toServerText('Đã cho ăn chuồng A 40 kg hôm qua lúc 16:30', now),
      'Đã cho ăn chuồng A 40 kg ngày 22/11/2026 lúc 16:30',
    );
    assert.equal(
      toServerText('Ghi tiêm SC-27001 ngày 20/11 9h30', now),
      'Ghi tiêm SC-27001 ngày 20/11 9h30',
    );
    assert.equal(
      toServerText('Ghi cân SC-27001 350 kg ngày hôm nay 8h15', now),
      'Ghi cân SC-27001 350 kg ngày 23/11/2026 8h15',
    );
  });

  it('classifies 404/4xx errors as non-retryable and mints a fresh key only for terminal retryables', () => {
    const missingCow = classifyAgentFailure({
      status: 404,
      code: 'RESOURCE_NOT_FOUND',
      serverMessage: 'Cattle not found',
    });
    assert.deepEqual(missingCow, {
      kind: 'not_found_resource',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    });

    const missingConv = classifyAgentFailure({
      status: 404,
      code: 'AGENT_CONVERSATION_NOT_FOUND',
    });
    assert.equal(missingConv.kind, 'not_found_conversation');
    assert.equal(missingConv.retryable, false);
    assert.equal(missingConv.suggestNewConversation, true);

    assert.equal(classifyAgentFailure({ status: 403, code: 'FORBIDDEN' }).retryable, false);
    const invalid = classifyAgentFailure({
      status: 400,
      code: 'INVALID_INPUT',
      serverMessage: 'Invalid input data provided',
    });
    assert.equal(invalid.kind, 'invalid_input');
    assert.equal(invalid.retryable, false);
    assert.equal(
      classifyAgentFailure({
        status: 409,
        code: 'CONFLICT',
        serverMessage: 'Ambiguous cattle code',
      }).kind,
      'ambiguous_cattle',
    );
    assert.equal(
      classifyAgentFailure({ status: 429, code: 'AI_USAGE_LIMIT_EXCEEDED' }).retryable,
      false,
    );

    const unavailable = classifyAgentFailure({ status: 503, code: 'SERVICE_UNAVAILABLE' });
    assert.equal(unavailable.retryable, true);
    assert.equal(unavailable.freshKeyOnRetry, false);

    const offline = classifyAgentFailure({ status: 0, code: 'NETWORK' });
    assert.equal(offline.kind, 'network');
    assert.equal(offline.retryable, true);
    assert.equal(offline.freshKeyOnRetry, false);
  });

  it('keeps context for unknown conflicts and only suggests starting over when full', () => {
    for (const serverMessage of ['Draft context changed while planning action draft', undefined]) {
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

  it('distinguishes a protected-input rejection from a generic validation failure', () => {
    const failure = classifyAgentFailure({
      status: 400,
      code: 'INVALID_INPUT',
      serverMessage: 'Do not include credentials or payment details in agent messages',
    });
    assert.equal(failure.kind, 'sensitive_input');
    assert.equal(failure.retryable, false);
    assert.equal(failure.suggestNewConversation, false);
  });

  it('T28: distinguishes 429 rate-limit from 5h quota exhaustion and formats window reset countdown', () => {
    const rateLimited = classifyAgentFailure({ status: 429, code: 'TOO_MANY_REQUESTS' });
    assert.equal(rateLimited.kind, 'rate_limited');
    assert.equal(rateLimited.retryable, true);

    const quotaExhausted = classifyAgentFailure({ status: 429, code: 'AI_USAGE_LIMIT_EXCEEDED' });
    assert.equal(quotaExhausted.kind, 'usage_limit_exceeded');
    assert.equal(quotaExhausted.retryable, false);

    const now = Date.parse('2026-10-15T10:00:00Z');
    assert.equal(formatAiWindowReset('2026-10-15T14:25:00Z', now), '4g 25p');
    assert.equal(formatAiWindowReset('2026-10-15T10:15:00Z', now), '15 phút');
    assert.equal(formatAiWindowReset('2026-10-15T10:00:10Z', now), '1 phút');
    assert.equal(formatAiWindowReset('2026-10-15T09:59:59Z', now), null);
    assert.equal(formatAiWindowReset(null, now), null);
  });

  it('keeps the same request key on an uncertain retry and rotates only after a terminal replay', () => {
    for (const status of [500, 502, 503, 504]) {
      assert.equal(classifyAgentFailure({ status, code: 'UNKNOWN_ERROR' }).freshKeyOnRetry, false);
    }
    assert.equal(
      classifyAgentFailure({
        status: 503,
        code: 'SERVICE_UNAVAILABLE',
        data: { retryKeyPolicy: 'NEW_KEY' },
      }).freshKeyOnRetry,
      true,
    );
    assert.equal(
      classifyAgentFailure({
        status: 409,
        code: 'AI_REQUEST_EXPIRED',
      }).freshKeyOnRetry,
      true,
    );
  });
});
