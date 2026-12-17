import assert from 'node:assert/strict';
import test from 'node:test';
import { currentTicketData, ticketRange } from '../ticketRange.ts';

test('hide previous-farm totals until the current query resolves, including zero', () => {
  assert.equal(currentTicketData({ isPlaceholderData: true, data: 17 }), undefined);
  assert.equal(currentTicketData({ isPlaceholderData: false, data: 0 }), 0);
});

test('return to the last real page when the final ticket disappears', () => {
  assert.deepEqual(ticketRange(2, 20, 0, 2), { page: 1, first: 0, last: 0 });
  assert.deepEqual(ticketRange(1, 20, 20, 2), { page: 1, first: 21, last: 40 });
  assert.deepEqual(ticketRange(1, 20, 0, 0), { page: 0, first: 0, last: 0 });
});

test('pending page data does not send the user back to page one', () => {
  assert.deepEqual(ticketRange(2, 20, 0, undefined), { page: 2, first: 0, last: 0 });
  assert.deepEqual(ticketRange(2, 20, 1, 3), { page: 2, first: 41, last: 41 });
});
