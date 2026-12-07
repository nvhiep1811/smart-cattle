import test from 'node:test';
import assert from 'node:assert/strict';
import {
  PENDING_CHECKOUT_STORAGE_KEY,
  PENDING_CHECKOUT_TTL_MS,
  clearPendingCheckout,
  extractPaymentLinkId,
  parseSafePayOsLinkId,
  readPendingCheckout,
  savePendingCheckout,
  type KeyValueStorage,
} from '../pendingCheckout.ts';

const makeStorage = (): KeyValueStorage => {
  const map = new Map<string, string>();
  return {
    getItem: (k: string) => map.get(k) ?? null,
    removeItem: (k: string) => {
      map.delete(k);
    },
    setItem: (k: string, v: string) => {
      map.set(k, v);
    },
  };
};

const FARM_A = '11111111-1111-4111-8111-111111111111';
const FARM_B = '22222222-2222-4222-8222-222222222222';
const ORDER_1 = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const ORDER_2 = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

test('extractPaymentLinkId accepts only verified https://pay.payos.vn/web/{id} URLs', () => {
  assert.equal(
    extractPaymentLinkId('https://pay.payos.vn/web/2854dbc60c6b498da2439090f0b51396'),
    '2854dbc60c6b498da2439090f0b51396',
  );
  assert.equal(
    extractPaymentLinkId('http://pay.payos.vn/web/2854dbc60c6b498da2439090f0b51396'),
    null,
  );
  assert.equal(
    extractPaymentLinkId('https://evil.example/web/2854dbc60c6b498da2439090f0b51396'),
    null,
  );
  assert.equal(
    extractPaymentLinkId('https://pay.payos.vn/other/2854dbc60c6b498da2439090f0b51396'),
    null,
  );
  assert.equal(extractPaymentLinkId('not-a-url'), null);
});

test('parseSafePayOsLinkId strictly validates ?id= query parameters', () => {
  assert.equal(
    parseSafePayOsLinkId('?code=00&id=2854dbc60c6b498da2439090f0b51396&status=PAID'),
    '2854dbc60c6b498da2439090f0b51396',
  );
  assert.equal(parseSafePayOsLinkId('?id=<script>alert(1)</script>'), null);
  assert.equal(parseSafePayOsLinkId('?id=short'), null);
  assert.equal(parseSafePayOsLinkId('?status=PAID'), null);
});

test('savePendingCheckout and readPendingCheckout match a valid owned farm hint', () => {
  const storage = makeStorage();
  const t0 = 1_700_000_000_000;
  savePendingCheckout(
    {
      farmId: FARM_A,
      orderId: ORDER_1,
      paymentLinkId: '2854dbc60c6b498da2439090f0b51396',
      farmName: 'Farm Alpha',
      planName: 'Pro',
    },
    storage,
    t0,
  );

  const hint = readPendingCheckout(
    [FARM_A],
    '2854dbc60c6b498da2439090f0b51396',
    storage,
    t0 + 1000,
  );
  assert.equal(hint?.farmId, FARM_A);
  assert.equal(hint?.orderId, ORDER_1);
  assert.equal(hint?.planName, 'Pro');
});

test('readPendingCheckout drops hint immediately when farmId is not owned (BOLA guard)', () => {
  const storage = makeStorage();
  const t0 = 1_700_000_000_000;
  savePendingCheckout(
    {
      farmId: FARM_A,
      orderId: ORDER_1,
      paymentLinkId: '2854dbc60c6b498da2439090f0b51396',
      farmName: 'Farm A',
      planName: 'Pro',
    },
    storage,
    t0,
  );

  assert.equal(readPendingCheckout([FARM_B], undefined, storage, t0 + 1000), null);
  assert.equal(storage.getItem(PENDING_CHECKOUT_STORAGE_KEY), null);
});

test('readPendingCheckout drops expired hints past TTL', () => {
  const storage = makeStorage();
  const t0 = 1_700_000_000_000;
  savePendingCheckout(
    {
      farmId: FARM_A,
      orderId: ORDER_1,
      paymentLinkId: '2854dbc60c6b498da2439090f0b51396',
      farmName: 'Farm A',
      planName: 'Pro',
    },
    storage,
    t0,
  );

  assert.equal(
    readPendingCheckout([FARM_A], undefined, storage, t0 + PENDING_CHECKOUT_TTL_MS + 1),
    null,
  );
  assert.equal(storage.getItem(PENDING_CHECKOUT_STORAGE_KEY), null);
});

test('readPendingCheckout refuses to match when URL ?id= belongs to another link', () => {
  const storage = makeStorage();
  const t0 = 1_700_000_000_000;
  savePendingCheckout(
    {
      farmId: FARM_A,
      orderId: ORDER_1,
      paymentLinkId: 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
      farmName: 'Farm A',
      planName: 'Pro',
    },
    storage,
    t0,
  );

  assert.equal(
    readPendingCheckout([FARM_A], 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', storage, t0 + 1000),
    null,
  );
  assert.notEqual(storage.getItem(PENDING_CHECKOUT_STORAGE_KEY), null);
});

test('clearPendingCheckout removes only matching orderId when specified', () => {
  const storage = makeStorage();
  savePendingCheckout(
    {
      farmId: FARM_A,
      orderId: ORDER_1,
      paymentLinkId: null,
      farmName: 'Farm A',
      planName: 'Pro',
    },
    storage,
  );

  clearPendingCheckout(ORDER_2, storage);
  assert.notEqual(storage.getItem(PENDING_CHECKOUT_STORAGE_KEY), null);

  clearPendingCheckout(ORDER_1, storage);
  assert.equal(storage.getItem(PENDING_CHECKOUT_STORAGE_KEY), null);
});
