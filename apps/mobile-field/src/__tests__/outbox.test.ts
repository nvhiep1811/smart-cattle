import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { Outbox, sendOrQueue, type OutboxItem } from '../sync/outbox/outbox.ts';

const memory = () => {
  const map = new Map<string, string>();
  return {
    map,
    getItem: (k: string) => map.get(k) ?? null,
    setItem: (k: string, v: string) => void map.set(k, v),
    removeItem: (k: string) => void map.delete(k),
  };
};
const offline = Object.assign(new Error('fetch failed'), { status: 0 });
const refused = Object.assign(new Error('conflict'), { status: 409 });
const item = (id: string, farmId = 'farm') => ({
  id,
  farmId,
  kind: 'cow-record' as const,
  label: `Kiểm tra đàn · ${id}`,
  request: { method: 'POST' as const, path: `/work-tasks/t/targets/${id}`, body: { ok: true } },
});

const owned = (box: Outbox, owner = 'bao:farm') => {
  box.setOwner(owner);
  return box;
};

it('skips discarded photos both during a scan and later in the same flush', async () => {
  const box = owned(new Outbox(memory()));
  for (const id of ['first', 'second']) {
    await box.add({
      ...item(id),
      taskId: 't',
      kind: 'step-photo',
      photo: { localUri: id, width: 10, height: 10, step: 0, takenAt: '2026-12-17T10:00:00Z' },
    });
  }
  const started: string[] = [];
  const ready: string[] = [];
  const result = await box.flush(async (entry, isCurrent) => {
    started.push(entry.id);
    await box.markPhotoScanning(entry.id, entry.id, 'scan');
    if (isCurrent()) ready.push(entry.id);
    await box.discardByPhotoUri('t', 'first');
    await box.discardByPhotoUri('t', 'second');
    if (isCurrent()) ready.push(entry.id);
  }, String);
  assert.deepEqual(started, ['first']);
  assert.deepEqual(ready, ['first']);
  assert.equal(result.sent, 0);
  assert.deepEqual(box.items(), []);
});

it('keeps pending work for its owner if sign-out interrupts scanning', async () => {
  const box = owned(new Outbox(memory()));
  await box.add(item('pending'));
  let canBind = true;
  const result = await box.flush(async (_, isCurrent) => {
    box.setOwner(null);
    canBind = isCurrent();
    if (!canBind) return 'skipped';
  }, String);
  assert.equal(canBind, false);
  assert.equal(result.sent, 0);
  assert.equal(owned(box).items()[0].state, 'waiting');
});

it('serializes sends across workers without sharing receipts or replaying an inactive worker', async () => {
  const box = owned(new Outbox(memory()));
  await box.add(item('a'));
  await box.add({ ...item('b'), owner: 'an:farm' });
  await box.add({ ...item('c'), owner: 'chi:farm' });
  const sent: string[] = [];
  const first = box.flush(async (entry) => {
    sent.push(entry.id);
    box.setOwner('an:farm');
    await Promise.resolve();
  }, String);
  await Promise.resolve();
  const second = box.flush(async (entry) => void sent.push(entry.id), String);
  box.setOwner('chi:farm');
  const third = box.flush(async (entry) => void sent.push(entry.id), String);
  assert.deepEqual(sent, ['a']);
  assert.equal((await first).sent, 1);
  assert.equal((await second).sent, 0);
  assert.equal((await third).sent, 1);
  assert.deepEqual(sent, ['a', 'c']);
  box.setOwner('an:farm');
  assert.equal(box.waiting('farm'), true);
});

it('retires acknowledged work after switching owners, without sending the remaining items', async () => {
  const storage = memory();
  const box = owned(new Outbox(storage));
  await box.add(item('accepted'));
  await box.add(item('later'));
  const result = await box.flush(async (entry) => {
    assert.equal(entry.id, 'accepted');
    box.setOwner('an:farm');
  }, String);
  assert.equal(result.sent, 1);
  const reopened = owned(new Outbox(storage));
  await reopened.load();
  assert.deepEqual(
    reopened.items().map((i) => i.id),
    ['later'],
  );
});

it('keeps a delayed upload with the worker who started it even if queued after logout', async () => {
  const box = owned(new Outbox(memory()));
  const upload = box.forWorker('bao', 'farm');
  assert.equal(upload.isCurrent(), true);
  box.setOwner(null);
  assert.equal(upload.isCurrent(), false);
  await box.add({ ...item('one'), owner: upload.owner });
  box.setOwner('an:farm');
  assert.equal(upload.isCurrent(), false);
  await box.add({ ...item('two'), owner: upload.owner });
  assert.deepEqual(box.items(), []);
  box.setOwner('bao:other');
  assert.equal(upload.isCurrent(), false);
  box.setOwner('bao:farm');
  assert.deepEqual(
    box.items().map((i) => i.id),
    ['one', 'two'],
  );
});

it('does not retry a rejected scan after restart, but keeps unrelated failures retryable', async () => {
  const storage = memory();
  const box = owned(new Outbox(storage));
  await box.add({
    ...item('photo'),
    kind: 'cow-photo',
    cowPhoto: { cattleId: 'c', photos: [{ localUri: 'p', width: 10, height: 10, scanId: 's' }] },
  });
  await box.add(item('record'));
  await box.flush(async (entry) => {
    if (entry.id === 'photo')
      throw Object.assign(new Error(), { status: 422, code: 'PHOTO_REJECTED' });
    throw refused;
  }, String);
  const reopened = owned(new Outbox(storage));
  await reopened.retry('photo');
  await reopened.retry('record');
  const sent: string[] = [];
  await reopened.flush(async (entry) => void sent.push(entry.id), String);
  assert.deepEqual(sent, ['record']);
  assert.equal(reopened.items()[0].retake, 'PHOTO_REJECTED');
  await reopened.discard('photo');
  assert.deepEqual(reopened.items(), []);
});

it('pauses after a dropped connection even when the in-flight photo was discarded', async () => {
  const box = owned(new Outbox(memory()));
  await box.add(item('discarded'));
  await box.add(item('next'));
  const result = await box.flush(async (entry) => {
    if (entry.id !== 'discarded') return;
    await box.discard(entry.id);
    throw offline;
  }, String);
  assert.equal(result.offline, true);
  assert.deepEqual(
    box.items().map((i) => [i.id, i.attempts]),
    [['next', 0]],
  );
});

it('keeps a pending scan in memory when writing the checkpoint fails', async () => {
  const box = owned(
    new Outbox({
      ...memory(),
      setItem: () => {
        throw new Error('full');
      },
    }),
  );
  await box.add({
    ...item('step'),
    kind: 'step-photo',
    photo: { localUri: 'local', width: 10, height: 10, step: 0, takenAt: '2026-12-17T10:00:00Z' },
  });
  await box.markPhotoScanning('step', 'local', 'scan');
  assert.equal(box.items()[0].photo?.scanId, 'scan');
});

it('resumes a pending scan after restart without treating its id as ready', async () => {
  const storage = memory();
  const box = owned(new Outbox(storage));
  const photo = { localUri: 'file:///proof.jpg', width: 200, height: 300 };
  await box.add({
    ...item('step'),
    kind: 'step-photo',
    photo: { ...photo, step: 0, takenAt: '2026-12-17T10:00:00Z' },
  });
  await box.add({
    ...item('cow'),
    kind: 'cow-photo',
    cowPhoto: { cattleId: 'c', photos: [photo, { ...photo, localUri: 'other' }] },
  });
  await box.markPhotoScanning('step', photo.localUri, 's');
  await box.markPhotoScanning('cow', photo.localUri, 'c');
  const next = owned(new Outbox(storage));
  await next.load();
  const [step, cow] = next.items();
  assert.equal(step.photo?.scanId, 's');
  assert.equal(step.photo?.attachmentId, undefined);
  assert.equal(cow.cowPhoto?.photos[0].scanId, 'c');
  assert.equal(cow.cowPhoto?.photos[1].scanId, undefined);
  await next.updatePhotoAttachment('step', 's');
  await next.updateCowPhotoAttachment('cow', photo.localUri, 'c');
  await next.markPhotoScanning('step', photo.localUri, 'late');
  await next.markPhotoScanning('cow', photo.localUri, 'late');
  assert.equal(next.items()[0].photo?.scanId, undefined);
  assert.equal(next.items()[1].cowPhoto?.photos[0].scanId, undefined);
});
describe('work done with no signal', () => {
  it('keeps when Nộp was pressed: a hand-in replayed hours later still says the time it was done', async () => {
    const storage = memory();
    const box = owned(new Outbox(storage));
    const pressed = '2026-11-30T09:05:00.000Z';
    await sendOrQueue(
      box,
      {
        id: 'h1',
        farmId: 'farm',
        kind: 'hand-in',
        label: 'Cho ăn chiều',
        taskId: 't',
        request: {
          method: 'POST',
          path: '/work-tasks/t/hand-in',
          body: { note: null, doneAt: pressed },
        },
      },
      () => Promise.reject(offline),
    );
    // The app is closed and opened again later, with signal: the body still carries the press time.
    const reopened = owned(new Outbox(storage));
    const bodies: unknown[] = [];
    await reopened.flush(async (i: OutboxItem) => {
      bodies.push(i.request.body);
    }, String);
    assert.deepEqual(bodies, [{ note: null, doneAt: pressed }]);
  });

  it('is kept on the phone when the call gets no answer, and survives the app closing', async () => {
    const storage = memory();
    const box = owned(new Outbox(storage));
    const out = await sendOrQueue(box, item('c1'), () => Promise.reject(offline));
    assert.deepEqual(out, { queued: true });
    const reopened = owned(new Outbox(storage));
    await reopened.load();
    assert.deepEqual(
      reopened.items().map((i) => [i.id, i.state]),
      [['c1', 'waiting']],
    );
  });

  it('goes out in the order it was done once back online, each under its first key', async () => {
    const box = owned(new Outbox(memory()));
    await sendOrQueue(box, item('c1'), () => Promise.reject(offline));
    // Later work waits behind it even with signal, so a hand-in never overtakes its cows.
    let called = false;
    await sendOrQueue(box, item('hand-in'), async () => {
      called = true;
    });
    assert.equal(called, false);
    const sent: string[] = [];
    const result = await box.flush(async (i: OutboxItem) => {
      sent.push(i.id);
    }, String);
    assert.deepEqual(sent, ['c1', 'hand-in']);
    assert.deepEqual(result, { sent: 2, failed: 0, offline: false });
    assert.equal(box.items().length, 0);
  });

  it('stops at the first item still without an answer and keeps the rest for the next try', async () => {
    const box = owned(new Outbox(memory()));
    await box.add(item('c1'));
    await box.add(item('c2'));
    const result = await box.flush(() => Promise.reject(offline), String);
    assert.equal(result.offline, true);
    assert.deepEqual(
      box.items().map((i) => [i.id, i.attempts]),
      [
        ['c1', 1],
        ['c2', 0],
      ],
    );
  });

  it('sends a lost answer again under the same key, so the server applies it once', async () => {
    const box = owned(new Outbox(memory()));
    await box.add(item('c1'));
    const keys: string[] = [];
    // First try: the server wrote it but the answer never came back.
    await box.flush(async (i) => {
      keys.push(i.id);
      throw offline;
    }, String);
    await box.flush(async (i) => {
      keys.push(i.id);
    }, String);
    assert.deepEqual(keys, ['c1', 'c1']);
    assert.equal(box.items().length, 0);
  });

  it('marks a refused item failed with why, goes on with the rest, and never adds the same key twice', async () => {
    const box = owned(new Outbox(memory()));
    await box.add(item('c1'));
    await box.add(item('c1'));
    await box.add(item('c2'));
    const result = await box.flush(
      async (i) => {
        if (i.id === 'c1') throw refused;
      },
      (e) => (e as Error).message,
    );
    assert.deepEqual(result, { sent: 1, failed: 1, offline: false });
    assert.deepEqual(
      box.items().map((i) => [i.id, i.state, i.error]),
      [['c1', 'failed', 'conflict']],
    );
    // A failed item does not hold the farm's new work back.
    assert.equal(box.waiting('farm'), false);
  });

  it('shows the server refusal to the caller when online, and keeps nothing', async () => {
    const box = owned(new Outbox(memory()));
    await assert.rejects(
      sendOrQueue(box, item('c1'), () => Promise.reject(refused)),
      /conflict/,
    );
    assert.equal(box.items().length, 0);
  });

  it("is sent only under its own worker's session, never under whoever signs in next", async () => {
    const storage = memory();
    const bao = owned(new Outbox(storage), 'bao:farm');
    await sendOrQueue(bao, item('c1'), () => Promise.reject(offline));

    const an = owned(new Outbox(storage), 'an:farm');
    await an.load();
    assert.deepEqual(an.items(), []);
    assert.equal(an.waiting('farm'), false);
    const sent: string[] = [];
    await an.flush(async (i) => void sent.push(i.id), String);
    assert.equal(sent.length, 0);

    an.setOwner('bao:farm');
    await an.flush(async (i) => void sent.push(i.id), String);
    assert.deepEqual(sent, ['c1']);
  });

  it('keeps nothing in view and sends nothing while signed out', async () => {
    const box = owned(new Outbox(memory()));
    await box.add(item('c1'));
    box.setOwner(null);
    assert.deepEqual(box.items(), []);
    const result = await box.flush(async () => assert.fail('sent while signed out'), String);
    assert.deepEqual(result, { sent: 0, failed: 0, offline: false });
  });

  it('keeps each farm apart for the same worker, and gives work kept by an older build to its own farm', async () => {
    const storage = memory();
    const farmA = owned(new Outbox(storage), 'bao:farm');
    await sendOrQueue(farmA, item('c1'), () => Promise.reject(offline));
    // Stored before the farm was part of the owner.
    await storage.setItem(
      'smartcattle_outbox_v1',
      JSON.stringify([
        ...JSON.parse(String(storage.getItem('smartcattle_outbox_v1'))),
        {
          ...item('old', 'farm'),
          owner: 'bao',
          createdAt: '2026-11-23T08:00:00Z',
          attempts: 0,
          state: 'waiting',
        },
      ]),
    );
    const sameWorkerOtherFarm = owned(new Outbox(storage), 'bao:farm-b');
    await sameWorkerOtherFarm.load();
    assert.deepEqual(sameWorkerOtherFarm.items(), []);
    const back = owned(new Outbox(storage), 'bao:farm');
    await back.load();
    assert.deepEqual(
      back.items().map((i) => i.id),
      ['c1', 'old'],
    );
  });

  it('queues offline step-photo, step-evidence, and hand-in in strict FIFO order and checkpoints attachmentId', async () => {
    const storage = memory();
    const box = owned(new Outbox(storage));
    const takenAt = '2026-12-01T14:00:00.000Z';
    const doneAt = '2026-12-01T14:02:00.000Z';

    await box.add({
      id: 'p1',
      farmId: 'farm',
      kind: 'step-photo',
      label: 'Cho ăn chiều',
      taskId: 't1',
      request: { method: 'POST', path: '/work-tasks/t1/steps/0/photos', body: {} },
      photo: {
        localUri: 'file:///evidence/t1/0-1.jpg',
        step: 0,
        width: 1200,
        height: 900,
        takenAt,
      },
    });
    await box.add({
      id: 'e1',
      farmId: 'farm',
      kind: 'step-evidence',
      label: 'Cho ăn chiều',
      taskId: 't1',
      request: {
        method: 'POST',
        path: '/work-tasks/t1/evidence',
        body: { items: [{ index: 1, value: 4 }] },
      },
    });
    await box.add({
      id: 'h1',
      farmId: 'farm',
      kind: 'hand-in',
      label: 'Cho ăn chiều',
      taskId: 't1',
      request: { method: 'POST', path: '/work-tasks/t1/hand-in', body: { note: null, doneAt } },
    });

    // Simulate upload+scan succeeding then network dropping before bind -> checkpoint attachmentId survives restart.
    await box.updatePhotoAttachment('p1', 'att-999');
    const reopened = owned(new Outbox(storage));
    await reopened.load();
    assert.equal(reopened.items()[0]?.photo?.attachmentId, 'att-999');

    const order: string[] = [];
    const res = await reopened.flush(async (i) => {
      order.push(`${i.kind}:${i.id}`);
    }, String);
    assert.deepEqual(order, ['step-photo:p1', 'step-evidence:e1', 'hand-in:h1']);
    assert.deepEqual(res, { sent: 3, failed: 0, offline: false });
  });

  it('discards a queued step-photo when worker deletes or retakes it while still offline', async () => {
    const storage = memory();
    const box = owned(new Outbox(storage));
    await box.add({
      id: 'p1',
      farmId: 'farm',
      kind: 'step-photo',
      label: 'Máng nước',
      taskId: 't1',
      request: { method: 'POST', path: '/work-tasks/t1/steps/0/photos', body: {} },
      photo: {
        localUri: 'file:///evidence/t1/0-old.jpg',
        step: 0,
        width: 800,
        height: 600,
        takenAt: '2026-12-01T14:00:00.000Z',
      },
    });
    await box.add({
      id: 'p2',
      farmId: 'farm',
      kind: 'step-photo',
      label: 'Máng nước',
      taskId: 't1',
      request: { method: 'POST', path: '/work-tasks/t1/steps/0/photos', body: {} },
      photo: {
        localUri: 'file:///evidence/t1/0-new.jpg',
        step: 0,
        width: 800,
        height: 600,
        takenAt: '2026-12-01T14:01:00.000Z',
      },
    });

    await box.discardByPhotoUri('t1', 'file:///evidence/t1/0-old.jpg');
    assert.deepEqual(
      box.items().map((i) => i.id),
      ['p2'],
    );
  });

  it('checkpoints individual files of a queued cow-photo item across restarts', async () => {
    const storage = memory();
    const box = owned(new Outbox(storage));
    await box.add({
      id: 'cp1',
      farmId: 'farm',
      kind: 'cow-photo',
      label: 'BL-001',
      taskId: 't2',
      request: { method: 'POST', path: '/work-tasks/t2/targets/c1/photos', body: {} },
      cowPhoto: {
        cattleId: 'c1',
        photos: [
          { localUri: 'file:///evidence/t2/cow-c1-1.jpg', width: 800, height: 600 },
          { localUri: 'file:///evidence/t2/cow-c1-2.jpg', width: 800, height: 600 },
        ],
      },
    });
    await box.updateCowPhotoAttachment('cp1', 'file:///evidence/t2/cow-c1-1.jpg', 'att-c1-1');

    const reopened = owned(new Outbox(storage));
    await reopened.load();
    const photos = reopened.items()[0]?.cowPhoto?.photos ?? [];
    assert.equal(photos[0]?.attachmentId, 'att-c1-1');
    assert.equal(photos[1]?.attachmentId, undefined);
  });
});
