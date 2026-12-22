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

const progress = (id: string, note: string) => ({
  ...item(id),
  taskId: 'task',
  kind: 'task-progress' as const,
  request: {
    method: 'PATCH' as const,
    path: '/work-tasks/task/progress',
    body: { expectedVersion: 5, progressPercent: 42, progressNote: note },
  },
});
const stale = { status: 409, code: 'CONFLICT', serverMessage: 'Work task version conflict' };

it('S08: a cold start resumes the accepted report and the scanned photo, only for that worker and farm', async () => {
  const disk = memory();
  const first = owned(new Outbox(disk));
  const payload = {
    ...item('late-key'),
    kind: 'health-report' as const,
    request: {
      method: 'POST' as const,
      path: '/health-records',
      body: { cattleId: 'cow', symptoms: 'A' },
    },
    observation: { weightKg: 310 },
    cowPhoto: {
      cattleId: 'cow',
      photos: [{ localUri: 'file:///kept.jpg', width: 600, height: 450 }],
    },
  };
  await first.add(payload);
  await first.recordHealthReceipt(payload.id, { kind: 'late', id: 'review-id' });
  await first.markPhotoScanning(payload.id, 'file:///kept.jpg', 'image');
  const reopened = owned(new Outbox(disk), 'someone:farm');
  await reopened.load();
  assert.equal(reopened.items().length, 0);
  reopened.setOwner('bao:other');
  assert.equal(reopened.items().length, 0);
  reopened.setOwner('bao:farm');
  assert.deepEqual(reopened.items()[0].observation?.receipt, { kind: 'late', id: 'review-id' });
  assert.equal(reopened.items()[0].cowPhoto?.photos[0].scanId, 'image');
  await reopened.updateCowPhotoAttachment(payload.id, 'file:///kept.jpg', 'image');
  await reopened.flush(async () => {
    throw offline;
  }, String);
  const retry = owned(new Outbox(disk));
  await retry.load();
  assert.equal(retry.items()[0].cowPhoto?.photos[0].attachmentId, 'image');
  assert.deepEqual(retry.items()[0].request, payload.request);
  assert.equal(retry.items()[0].id, payload.id);
  await assert.rejects(retry.add({ ...payload, observation: { weightKg: 311 } }), /OUTBOX_KEY/);
});

const shot = (localUri: string) => ({ localUri, width: 600, height: 450 });
async function failedReport(
  code: 'PHOTO_REJECTED' | 'LOCAL_FILE_MISSING',
  readings?: { proof: boolean; observedAt: string },
) {
  const disk = memory();
  const box = owned(new Outbox(disk));
  await box.add({
    ...item('report'),
    kind: 'health-report',
    request: {
      method: 'POST',
      path: readings ? '/work-tasks/readings' : '/health-records',
      body: { cattleId: 'cow' },
    },
    observation: { weightKg: null, readings },
    cowPhoto: {
      cattleId: 'cow',
      photos: [shot('first'), shot('second'), shot('third')],
    },
  });
  await box.flush(async () => {
    await box.recordHealthReceipt('report', { kind: readings ? 'normal' : 'late', id: 'receipt' });
    if (!readings) await box.updateCowPhotoAttachment('report', 'first', 'approved');
    if (code === 'PHOTO_REJECTED') await box.markPhotoScanning('report', 'second', 'rejected');
    throw { status: code === 'PHOTO_REJECTED' ? 422 : 410, code };
  }, String);
  const reopened = owned(new Outbox(disk));
  await reopened.load();
  return { disk, reopened, row: reopened.items()[0] };
}

it('S08: replace only the rejected file and resume the same late report after restart', async () => {
  const { disk, reopened, row } = await failedReport('PHOTO_REJECTED');
  assert.equal(row.retake, 'PHOTO_REJECTED');
  await reopened.replaceHealthPhoto(row, shot('fresh'));
  const next = owned(new Outbox(disk));
  await next.load();
  const [saved] = next.items();
  assert.equal(saved.id, 'report');
  assert.equal(saved.state, 'waiting');
  assert.equal(saved.retake, undefined);
  assert.deepEqual(saved.request, row.request);
  assert.deepEqual(saved.observation?.receipt, { kind: 'late', id: 'receipt' });
  assert.deepEqual(saved.cowPhoto?.photos, [
    { ...shot('first'), attachmentId: 'approved' },
    shot('fresh'),
    shot('third'),
  ]);
  await assert.rejects(reopened.replaceHealthPhoto(row, shot('extra')), /OUTBOX_STALE/);
});

it('S08: missing proof on a normal reading must not replace skin photos', async () => {
  const { reopened, row } = await failedReport('LOCAL_FILE_MISSING', {
    proof: true,
    observedAt: '2026-12-22T09:00:00',
  });
  await reopened.replaceHealthPhoto(row, shot('new-proof'));
  assert.deepEqual(reopened.items()[0].cowPhoto?.photos, [
    shot('first'),
    shot('second'),
    shot('new-proof'),
  ]);
});

it('S08: a stale camera, different worker or failed write cannot consume a retake', async () => {
  const { disk, reopened, row } = await failedReport('LOCAL_FILE_MISSING');
  reopened.setOwner('other:farm');
  await assert.rejects(reopened.replaceHealthPhoto(row, shot('foreign')), /OUTBOX_STALE/);
  reopened.setOwner('bao:farm');
  disk.setItem = () => {
    throw new Error('disk full');
  };
  await assert.rejects(reopened.replaceHealthPhoto(row, shot('lost')), /OUTBOX_STORAGE_ERROR/);
  assert.equal(reopened.items()[0], row);
  const next = owned(new Outbox(disk));
  await next.load();
  assert.deepEqual(next.items()[0], row);
});

it('S04: a pending read is not an empty queue, even if two screens load it', async () => {
  let resolve!: (data: string) => void;
  const read = new Promise<string>((done) => {
    resolve = done;
  });
  const box = owned(new Outbox({ ...memory(), getItem: () => read }));
  const pending = box.load();
  assert.equal(pending, box.load());
  assert.equal(box.restored, false);
  resolve('[]');
  await pending;
  assert.equal(box.restored, true);
  assert.deepEqual(box.items(), []);
});

it('S04: never reports a failed write as queued or publishes the rejected edit', async () => {
  const store = memory();
  const box = owned(
    new Outbox({
      ...store,
      setItem() {
        throw new Error('full');
      },
    }),
  );
  await assert.rejects(
    sendOrQueue(box, item('a'), async () => {
      throw offline;
    }),
  );
  assert.deepEqual(box.items(), []);
});
it('S04: damaged or unreadable queues block new writes without overwriting the original', async () => {
  const store = memory();
  const key = 'smartcattle_outbox_v1';
  for (const raw of ['', '{', '{}', '[{}]']) {
    store.setItem(key, raw);
    const box = owned(new Outbox(store));
    await assert.rejects(box.add(item('a')));
    assert.equal(store.getItem(key), raw);
  }
  const box = owned(
    new Outbox({
      ...store,
      getItem() {
        throw new Error('busy');
      },
    }),
  );
  await assert.rejects(box.add(item('a')));
  assert.equal(store.getItem(key), '[{}]');
});
it('S01/S03: a rejected edit survives restart and only an explicit replacement can use a newer version', async () => {
  const store = memory();
  const a = owned(new Outbox(store));
  await a.add(progress('b', 'original'));
  await a.flush(async () => {
    throw stale;
  }, String);
  const b = owned(new Outbox(store));
  await b.load();
  assert.equal(b.items()[0].issue, 'version');
  await b.retry('b');
  assert.equal(b.items()[0].state, 'failed');
  await b.replaceConflict('b', 'next', 6, { progressPercent: 55, progressNote: 'edited' });
  await assert.rejects(
    b.replaceConflict('b', 'double', 6, { progressPercent: 55, progressNote: 'edited' }),
  );
  const seen: OutboxItem[] = [];
  await b.flush(async (i) => {
    seen.push(i);
    throw stale;
  }, String);
  assert.deepEqual(
    seen.map((i) => i.id),
    ['next'],
  );
  assert.deepEqual(seen[0].request.body, {
    expectedVersion: 6,
    progressPercent: 55,
    progressNote: 'edited',
  });
  assert.deepEqual(b.items()[0].previous?.[0].request.body, progress('b', 'original').request.body);
  assert.equal(b.items()[0].issue, 'version');
});
it('S02: uncertain replies replay the same key and body, not a version repair', async () => {
  const box = owned(new Outbox(memory()));
  await sendOrQueue(box, progress('b', 'original'), async () => {
    throw { status: 504 };
  });
  assert.equal(box.items()[0].issue, 'uncertain');
  const seen: OutboxItem[] = [];
  await box.flush(async (i) => {
    seen.push(i);
  }, String);
  assert.equal(seen[0].id, 'b');
  assert.deepEqual(seen[0].request, progress('b', 'original').request);
  assert.deepEqual(box.items(), []);
});
it('isolates an unreadable photo across restarts without sending its hand-in ahead of it', async () => {
  const storage = memory();
  const box = owned(new Outbox(storage));
  const photo = {
    localUri: 'file:///evidence/task/1.jpg',
    step: 0,
    width: 600,
    height: 450,
    takenAt: '2026-12-22T07:00:00Z',
  };
  await box.add({ ...item('photo'), kind: 'step-photo', taskId: 'task', photo });
  await box.add({ ...item('submit'), kind: 'hand-in', taskId: 'task' });
  const sent: string[] = [];
  for (const id of ['other', 'after-restart']) {
    const runner = owned(new Outbox(storage));
    await runner.add({ ...progress(id, 'independent'), taskId: id });
    const result = await runner.flush(async (i) => {
      if (i.id === 'photo') throw new Error('File read failed');
      sent.push(i.id);
    }, String);
    assert.deepEqual(result, { sent: 1, failed: 0, offline: false });
    assert.deepEqual(
      runner.items().map((i) => [i.id, i.state]),
      [
        ['photo', 'waiting'],
        ['submit', 'waiting'],
      ],
    );
  }
  const recovered = owned(new Outbox(storage));
  await recovered.flush(async (i) => {
    if (i.id === 'photo') assert.deepEqual(i.photo, photo);
    sent.push(i.id);
  }, String);
  assert.deepEqual(sent, ['other', 'after-restart', 'photo', 'submit']);
  assert.deepEqual(recovered.items(), []);
});

it('keeps a pending scan local to its task and rejects a changed step under the same key', async () => {
  const box = owned(new Outbox(memory()));
  const photo = {
    localUri: 'file:///proof.jpg',
    width: 600,
    height: 450,
    takenAt: '2026-12-22T07:00:00Z',
    step: 1,
  };
  const entry = { ...item('scan'), kind: 'step-photo' as const, taskId: 'job', photo };
  await box.add(entry);
  await box.add(progress('other', 'done'));
  const result = await box.flush(async (i) => {
    if (i.id !== 'scan') return;
    await box.markPhotoScanning(i.id, photo.localUri, 'pending');
    throw { status: 504, code: 'PHOTO_SCAN_TIMEOUT' };
  }, String);
  assert.deepEqual(result, { sent: 1, failed: 0, offline: false });
  await box.add(entry);
  await assert.rejects(box.add({ ...entry, photo: { ...photo, step: 2 } }), /OUTBOX_KEY/);
  assert.equal(box.items()[0].photo?.scanId, 'pending');
});

it('rejects a reused readings key with changed inputs but preserves delivery checkpoints on replay', async () => {
  const box = owned(new Outbox(memory()));
  const readings = { observedAt: '2026-12-22T08:00:00', proof: true };
  const observation = { weightKg: 310, readings };
  const photo = { localUri: 'file:///proof.jpg', width: 600, height: 450 };
  const entry = {
    ...item('read'),
    kind: 'health-report' as const,
    request: {
      method: 'POST' as const,
      path: '/work-tasks/readings',
      body: { cattleId: 'cow', photos: 1 },
    },
    observation,
    cowPhoto: { cattleId: 'cow', photos: [photo] },
  };
  await box.add(entry);
  const receipt = { kind: 'normal' as const, id: 'task' };
  await box.recordHealthReceipt(entry.id, receipt);
  await box.updateCowPhotoAttachment(entry.id, photo.localUri, 'proof');
  const before = box.items();
  await box.add(entry);
  for (const change of [
    { observation: { ...observation, readings: { ...readings, proof: false } } },
    {
      observation: { ...observation, readings: { ...readings, observedAt: '2026-12-22T09:00:00' } },
    },
    { observation: { ...observation, receipt: { ...receipt, id: 'other' } } },
    { cowPhoto: { cattleId: 'cow', photos: [{ ...photo, localUri: 'file:///other.jpg' }] } },
    { kind: 'cow-photo' as const },
    { taskId: 'other' },
  ]) {
    await assert.rejects(box.add({ ...entry, ...change }), /OUTBOX_KEY/);
  }
  assert.deepEqual(box.items(), before);
  assert.equal(box.items()[0].cowPhoto?.photos[0].attachmentId, 'proof');
  assert.deepEqual(box.items()[0].observation?.receipt, receipt);
});

it('S05: evidence refusal blocks only its dependent hand-in, not other tasks', async () => {
  const box = owned(new Outbox(memory()));
  await box.add({ ...item('proof'), taskId: 'task', kind: 'step-evidence' });
  await box.add({ ...item('submit'), taskId: 'task', kind: 'hand-in' });
  await box.add({ ...item('other'), taskId: 'other' });
  const calls: string[] = [];
  await box.flush(async (i) => {
    calls.push(i.id);
    if (i.id === 'proof') throw refused;
  }, String);
  assert.deepEqual(calls, ['proof', 'other']);
  assert.equal(box.items()[0].issue, 'conflict');
  assert.equal(box.items()[1].issue, 'dependency');
});

it('distinguishes missing access, business conflicts and version conflicts without retrying denied updates', async () => {
  for (const [code, status, serverMessage, issue] of [
    ['FORBIDDEN', 403, 'Denied', 'access'],
    ['RESOURCE_NOT_FOUND', 404, 'Missing', 'access'],
    ['CONFLICT', 409, 'Idempotency key was used with a different request', 'key'],
    ['CONFLICT', 409, 'Progress cannot decrease', 'conflict'],
    ['CONFLICT', 409, 'Work task version conflict', 'version'],
  ] as const) {
    const box = owned(new Outbox(memory()));
    await box.add(progress('x', 'test'));
    await box.flush(async () => {
      throw { code, status, serverMessage };
    }, String);
    assert.equal(box.items()[0].issue, issue);
    await box.retry('x');
    assert.equal(box.items()[0].state, 'failed');
  }
});
it('binds a lost response to the original worker and farm even when the account changes during the call', async () => {
  const box = owned(new Outbox(memory()));
  await sendOrQueue(box, item('owned'), async () => {
    box.setOwner('an:farm');
    throw offline;
  });
  assert.equal(box.items().length, 0);
  box.setOwner('bao:farm');
  assert.equal(box.items()[0].id, 'owned');
});
it('serializes persistence and never publishes changes before the storage acknowledgement', async () => {
  const store = memory();
  let release!: () => void;
  const lock = new Promise<void>((r) => {
    release = r;
  });
  let writes = 0;
  const box = owned(
    new Outbox({
      ...store,
      async setItem(k, v) {
        if (++writes === 1) await lock;
        store.setItem(k, v);
      },
    }),
  );
  await box.load();
  const first = box.add(item('first'));
  const second = box.add(item('second'));
  await new Promise((resolve) => setTimeout(resolve, 5));
  assert.deepEqual(box.items(), []);
  release();
  await Promise.all([first, second]);
  const recovered = owned(new Outbox(store));
  await recovered.load();
  assert.deepEqual(
    recovered.items().map((i) => i.id),
    ['first', 'second'],
  );
});

it('keeps the original conflict if the replacement write fails; foreign accounts cannot read or discard it', async () => {
  const store = memory();
  const box = owned(new Outbox(store));
  await sendOrQueue(box, progress('first', 'local'), async () => {
    throw stale;
  });
  const original = box.items();
  box.setOwner('an:farm');
  await box.discard('first');
  await assert.rejects(
    box.replaceConflict('first', 'bad', 6, { progressPercent: 51, progressNote: 'other' }),
  );
  box.setOwner('bao:farm');
  await assert.rejects(
    box.replaceConflict('first', 'first', 6, { progressPercent: 51, progressNote: 'same' }),
  );
  await assert.rejects(
    box.replaceConflict('first', 'next', 5, { progressPercent: 51, progressNote: 'old' }),
  );
  store.setItem = () => {
    throw Error('full');
  };
  await assert.rejects(
    box.replaceConflict('first', 'next', 6, { progressPercent: 51, progressNote: 'fixed' }),
  );
  assert.deepEqual(box.items(), original);
  const restored = owned(new Outbox(store));
  await restored.load();
  assert.deepEqual(restored.items(), original);
});

it('a failed local acknowledgement replays only the original operation after restart', async () => {
  const storage = memory();
  const box = owned(new Outbox(storage));
  const seen: string[] = [];
  const send = async (i: OutboxItem) => {
    seen.push(i.id);
  };
  await box.add(item('same'));
  const save = storage.setItem;
  storage.setItem = () => {
    throw Error('full');
  };
  await assert.rejects(box.flush(send, String));
  storage.setItem = save;
  assert.equal(box.storageFailed, true);
  const restored = owned(new Outbox(storage));
  await restored.flush(send, String);
  assert.deepEqual(seen, ['same', 'same']);
  assert.deepEqual(restored.items(), []);
});

it('recovers the original list after a transient read failure', async () => {
  const storage = memory();
  await owned(new Outbox(storage)).add(item('one'));
  const read = storage.getItem;
  const box = owned(new Outbox(storage));
  storage.getItem = () => {
    throw Error('busy');
  };
  await assert.rejects(box.load());
  storage.getItem = read;
  await box.add(item('two'));
  assert.deepEqual(
    box.items().map((i) => i.id),
    ['one', 'two'],
  );
});

it('serializes one bounded SQLite busy retry and never retries a disk-full write', async () => {
  for (const issue of ['SQLITE_BUSY', 'SQLITE_FULL']) {
    const store = memory();
    let calls = 0;
    const box = owned(
      new Outbox({
        ...store,
        setItem(k, v) {
          if (++calls === 1) throw new Error(issue);
          store.setItem(k, v);
        },
      }),
    );
    if (issue === 'SQLITE_BUSY') {
      await box.add(item('busy'));
      assert.equal(calls, 2);
      assert.deepEqual(
        box.items().map((i) => i.id),
        ['busy'],
      );
    } else {
      await assert.rejects(box.add(item('full')));
      assert.equal(calls, 1);
      assert.equal(box.items().length, 0);
    }
  }
});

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
    throw { status: 422 };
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

it('does not expose a scan checkpoint that failed to persist', async () => {
  const store = memory();
  const box = owned(new Outbox(store));
  await box.add({
    ...item('step'),
    kind: 'step-photo',
    photo: { localUri: 'local', width: 10, height: 10, step: 0, takenAt: '2026-12-17T10:00:00Z' },
  });
  store.setItem = () => {
    throw new Error('full');
  };
  await assert.rejects(box.markPhotoScanning('step', 'local', 'scan'));
  assert.equal(box.items()[0].photo?.scanId, undefined);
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
