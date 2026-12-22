import assert from 'node:assert/strict';
import test from 'node:test';
import { Outbox } from '../sync/outbox/outbox.ts';

async function rejected(status: number, serverMessage: string) {
  let disk = '';
  const box = new Outbox({
    getItem: () => disk || null,
    setItem: (_, v) => {
      disk = v;
    },
    removeItem: () => {},
  });
  box.setOwner('worker:farm');
  await box.add({
    farmId: 'farm',
    id: 'original',
    label: 'SC-01',
    kind: 'health-report',
    request: {
      path: '/work-tasks/readings',
      method: 'POST',
      body: {
        cattleId: 'cow',
        note: 'original',
        closeUps: [{ previewId: 'a' }, { previewId: 'b', side: 'LEFT', pinX: 0.5, pinY: 0.4 }],
      },
    },
    observation: { weightKg: 250, readings: { observedAt: '2026-12-22T08:00:00', proof: false } },
    cowPhoto: {
      cattleId: 'cow',
      photos: ['a', 'b'].map((localUri) => ({ localUri, width: 2, height: 2 })),
    },
  });
  await box.flush(
    async () => {
      throw { status, serverMessage };
    },
    () => 'failed',
  );
  return box;
}

test('only a confirmed preview refusal allows a reviewed replacement; other refusals and lost replies keep the original', async () => {
  for (const [status, message] of [
    [403, 'Forbidden'],
    [409, 'Conflict'],
    [0, 'Diagnosis preview has expired'],
  ] as const) {
    const box = await rejected(status, message);
    assert.notEqual(box.items()[0].issue, 'preview');
    await assert.rejects(box.replacePreviews('original', 'new', ['c', 'd']));
    assert.equal(box.items()[0].id, 'original');
  }
});

test('replacing expired previews preserves the original readings, evidence and pins under a new key', async () => {
  for (const [status, message] of [
    [403, 'Diagnosis preview is not accessible'],
    [409, 'Diagnosis preview has expired'],
  ] as const) {
    const box = await rejected(status, message);
    const old = box.items()[0];
    assert.equal(old.issue, 'preview');
    await assert.rejects(box.replacePreviews(old.id, old.id, ['c', 'd']));
    await box.replacePreviews(old.id, 'new', ['c', 'd']);
    const [next] = box.items();
    assert.equal(box.items().length, 1);
    assert.equal(next.id, 'new');
    assert.equal(next.state, 'waiting');
    assert.deepEqual(next.previous?.[0].request, old.request);
    assert.deepEqual(next.cowPhoto, old.cowPhoto);
    assert.deepEqual(next.request.body, {
      cattleId: 'cow',
      note: 'original',
      closeUps: [{ previewId: 'c' }, { previewId: 'd', side: 'LEFT', pinX: 0.5, pinY: 0.4 }],
    });
  }
});
