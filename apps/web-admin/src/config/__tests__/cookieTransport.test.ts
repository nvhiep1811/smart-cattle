import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildAuthTransportHeaders,
  resolveAnonymousCredentials,
  resolveApiBaseUrl,
  wasRecentlyRefreshed,
} from '../cookieTransport.ts';

test('cookie mode forces same-origin /api/v1 on portal and combined surfaces even when apiBaseUrl is set', () => {
  for (const surface of ['tenant', 'platform', 'combined'] as const) {
    assert.equal(
      resolveApiBaseUrl({
        surface,
        cookieTransport: true,
        configuredApiBaseUrl: 'https://api.smartcattle.id.vn/api/v1',
      }),
      '/api/v1',
    );
  }
});

test('marketing surface keeps configured apiBaseUrl in cookie mode so /service-plans works', () => {
  assert.equal(
    resolveApiBaseUrl({
      surface: 'marketing',
      cookieTransport: true,
      configuredApiBaseUrl: 'https://api.smartcattle.id.vn/api/v1',
    }),
    'https://api.smartcattle.id.vn/api/v1',
  );
});

test('bearer mode keeps configured apiBaseUrl on every surface and falls back to /api/v1', () => {
  assert.equal(
    resolveApiBaseUrl({
      surface: 'tenant',
      cookieTransport: false,
      configuredApiBaseUrl: 'https://api.smartcattle.id.vn/api/v1',
    }),
    'https://api.smartcattle.id.vn/api/v1',
  );
  assert.equal(
    resolveApiBaseUrl({
      surface: 'tenant',
      cookieTransport: false,
      configuredApiBaseUrl: '',
    }),
    '/api/v1',
  );
});

test('builds cookie transport headers and remember=false header only in cookie mode', () => {
  assert.deepEqual(buildAuthTransportHeaders(true, true), { 'X-Auth-Transport': 'cookie' });
  assert.deepEqual(buildAuthTransportHeaders(true, false), {
    'X-Auth-Transport': 'cookie',
    'X-Auth-Remember': 'false',
  });
  assert.deepEqual(buildAuthTransportHeaders(false, false), {});
});

test('skips duplicate cross-tab refresh when sibling tab refreshed within grace window', () => {
  assert.equal(wasRecentlyRefreshed(10_000, 12_000, 3_000), true);
  assert.equal(wasRecentlyRefreshed(10_000, 14_000, 3_000), false);
  assert.equal(wasRecentlyRefreshed(null, 14_000, 3_000), false);
  assert.equal(wasRecentlyRefreshed(15_000, 14_000, 3_000), false);
});

test('anonymous endpoints omit cookies unless explicitly handling a cookie session', () => {
  assert.equal(resolveAnonymousCredentials(true, true), 'same-origin');
  assert.equal(resolveAnonymousCredentials(false, true), 'omit');
  assert.equal(resolveAnonymousCredentials(true, false), 'omit');
  assert.equal(resolveAnonymousCredentials(false, false), 'omit');
});
