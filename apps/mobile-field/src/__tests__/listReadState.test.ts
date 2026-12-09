import assert from 'node:assert/strict';
import { test } from 'node:test';
import { listReadState } from '../lib/listReadState.ts';

test('a paused initial read cannot be displayed as an empty list', () => {
  assert.equal(
    listReadState({ data: undefined, fetchStatus: 'paused', isError: false }),
    'offline',
  );
});

test('an interrupted refresh keeps both a cached empty list and cached rows readable', () => {
  assert.equal(listReadState({ data: [], fetchStatus: 'paused', isError: false }), 'ready');
  assert.equal(listReadState({ data: ['row'], fetchStatus: 'idle', isError: true }), 'ready');
});

test('initial loading and an uncached server failure are distinct', () => {
  assert.equal(
    listReadState({ data: undefined, fetchStatus: 'fetching', isError: false }),
    'loading',
  );
  assert.equal(listReadState({ data: undefined, fetchStatus: 'idle', isError: true }), 'error');
});
