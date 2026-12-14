import assert from 'node:assert/strict';
import test from 'node:test';
import { noticeLink, subjectToRead } from '../noticeLinks.ts';

const id = 'a86923ec-7450-480d-bfcf-12ce0cd5dd04';

test('the bell opens ticket, conversation and billing destinations already routed by the console', () => {
  assert.equal(noticeLink({ group: 'TICKETS', subjectId: id, farmId: null }), '/tickets/' + id);
  assert.equal(noticeLink({ group: 'MESSAGES', subjectId: id, farmId: null }), '/messages/' + id);
  assert.equal(
    noticeLink({ group: 'BILLING', subjectId: 'order', farmId: id }),
    '/users/farms/' + id,
  );
  assert.equal(noticeLink({ group: 'BILLING', subjectId: 'order', farmId: null }), '/users/log');
});

test('only ticket and conversation details mark a subject read, never lists or farm filters', () => {
  for (const area of ['tickets', 'messages']) {
    assert.equal(subjectToRead('/' + area + '/' + id), id);
    assert.equal(subjectToRead('/' + area + '/' + id + '/'), id);
    assert.equal(subjectToRead('/' + area), null);
  }
  assert.equal(subjectToRead('/tickets/farm/' + id), null);
  assert.equal(subjectToRead('/users/farms/' + id), null);
  assert.equal(subjectToRead('/tickets/not-a-uuid'), null);
});
