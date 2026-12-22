import test from 'node:test';
import assert from 'node:assert/strict';
import { routeObservation } from '../features/health/utils/routeObservation.ts';

test('an ambiguous response must not trigger a second write; an inactive cow can enter review', async () => {
  const lost = new Error('response lost');
  const rejected = { status: 409, code: 'CONFLICT' };
  const seen: string[] = [];
  const save = async () => {
    seen.push('late');
    return { id: 'review' };
  };
  const status = (e: unknown) => (e === rejected ? 409 : 0);
  assert.deepEqual(await routeObservation(async () => ({ id: 'active' }), save, status), {
    kind: 'normal',
    value: { id: 'active' },
  });
  await assert.rejects(
    routeObservation(
      async () => {
        throw lost;
      },
      save,
      status,
    ),
    (e) => e === lost,
  );
  assert.deepEqual(seen, []);
  assert.deepEqual(
    await routeObservation(
      async () => {
        throw rejected;
      },
      save,
      status,
    ),
    { kind: 'late', value: { id: 'review' } },
  );
  await assert.rejects(
    routeObservation(
      async () => {
        throw rejected;
      },
      async () => {
        throw rejected;
      },
      status,
    ),
    (e) => e === rejected,
  );
  await assert.rejects(
    routeObservation(
      async () => {
        throw rejected;
      },
      async () => {
        throw lost;
      },
      status,
    ),
    (e) => e === lost,
  );
});

test('authorization, validation and transient errors do not create review reports', async () => {
  let archived = 0;
  for (const code of [400, 401, 403, 408, 422, 429, 500, 503]) {
    const error = new Error(String(code));
    await assert.rejects(
      routeObservation(
        () => Promise.reject(error),
        async () => {
          archived++;
          return { id: 'unexpected' };
        },
        () => code,
      ),
      (e) => e === error,
    );
  }
  assert.equal(archived, 0);
});

test('a missing readings target is not proof of a sale or a saved report', async () => {
  const missing = new Error('inactive target');
  const submit = () => Promise.reject(missing);
  const status = (e: unknown) => (e === missing ? 404 : 0);
  await assert.rejects(routeObservation(submit, submit, status), (e) => e === missing);
  await assert.rejects(
    routeObservation(submit, async () => ({ id: '' }), status),
    /Missing late report receipt/,
  );
  assert.deepEqual(await routeObservation(submit, async () => ({ id: 'late-id' }), status), {
    kind: 'late',
    value: { id: 'late-id' },
  });
});
