import assert from 'node:assert/strict';
import test from 'node:test';
import { parseSseChunk } from '../sync/network/sessionEvents.ts';

test('parseSseChunk parses complete SSE events, ignores heartbeat comments, and preserves partial remainder', () => {
  const step1 = parseSseChunk('', ': connected\n\nevent:session_revoked\ndata:{"farmId":"f1"}\n');
  assert.equal(step1.events.length, 0);

  const step2 = parseSseChunk(step1.remainder, '\n: ping\n\n');
  assert.deepEqual(step2.events, [{ event: 'session_revoked', data: '{"farmId":"f1"}' }]);
  assert.equal(step2.remainder, '');
});

test('parseSseChunk handles CRLF line endings and multiple events in one chunk', () => {
  const res = parseSseChunk(
    '',
    'event: session_revoked\r\ndata: {"farmId":"f1"}\r\n\r\nevent: other\r\ndata: ok\r\n\r\n',
  );
  assert.deepEqual(res.events, [
    { event: 'session_revoked', data: '{"farmId":"f1"}' },
    { event: 'other', data: 'ok' },
  ]);
  assert.equal(res.remainder, '');
});
