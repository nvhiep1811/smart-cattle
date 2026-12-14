import assert from 'node:assert/strict';
import test from 'node:test';
import { describeUserAgent } from '../userAgent.ts';

test('desktop browsers are named by browser and system', () => {
  assert.deepEqual(
    describeUserAgent(
      'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36',
    ),
    { kind: 'desktop', name: 'Chrome · Mac' },
  );
  assert.deepEqual(
    describeUserAgent(
      'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36 Edg/131.0',
    ),
    { kind: 'desktop', name: 'Edge · Windows' },
  );
});

test('phones are marked as phones', () => {
  assert.deepEqual(
    describeUserAgent(
      'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1',
    ),
    { kind: 'phone', name: 'Safari · iPhone' },
  );
});

test('the field app and unreadable strings', () => {
  assert.deepEqual(describeUserAgent('okhttp/4.12.0'), { kind: 'app', name: null });
  assert.deepEqual(describeUserAgent('SmartCattle/1 CFNetwork/1568 Darwin/24.0.0'), {
    kind: 'app',
    name: null,
  });
  assert.deepEqual(describeUserAgent(null), { kind: 'unknown', name: null });
  assert.deepEqual(describeUserAgent('curl/8.4.0'), { kind: 'unknown', name: null });
});
