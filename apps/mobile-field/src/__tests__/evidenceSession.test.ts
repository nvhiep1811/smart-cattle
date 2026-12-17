import assert from 'node:assert/strict';
import test from 'node:test';
import { captureSession } from '../features/evidence/utils/captureSession.ts';
import { pollPhoto } from '../features/evidence/utils/pollPhoto.ts';
import { readEvidenceBytes } from '../features/evidence/utils/readEvidenceBytes.ts';

const photo = { uri: 'file:///proof.jpg', width: 100, height: 200 };

test('reads native evidence directly even when fetch cannot resolve the scoped file URL', async () => {
  const jpeg = new Uint8Array([255, 216, 255, 217]).buffer;
  const uri = 'file:///ExperienceData/%2540anonymous%252Ffield/evidence/1.jpg';
  assert.deepEqual(
    await readEvidenceBytes(uri, async (path) => (path === uri ? jpeg : null)),
    jpeg,
  );
});

test('never treats a File not found response as evidence bytes', async (t) => {
  t.mock.method(globalThis, 'fetch', async () => new Response('File not found', { status: 404 }));
  assert.equal(await readEvidenceBytes('blob:missing'), null);
});

test('browser photos still use their blob contents', async () => {
  const uri = URL.createObjectURL(new Blob([new Uint8Array([255, 216, 255, 217])]));
  try {
    assert.deepEqual(await readEvidenceBytes(uri), new Uint8Array([255, 216, 255, 217]).buffer);
  } finally {
    URL.revokeObjectURL(uri);
  }
});

test('close during capture ignores the result and does not start compression', async () => {
  const session = captureSession();
  const result = session.take(
    async () => photo,
    async () => assert.fail('cancelled'),
  );
  session.close();
  assert.equal(await result, null);
});

test('releases only abandoned files, including when compression returns the raw shot', async () => {
  const removed: string[] = [];
  const session = captureSession((uri) => removed.push(uri));
  const compressed = { ...photo, uri: 'file:///small.jpg' };
  assert.equal(
    await session.take(
      async () => photo,
      async () => compressed,
    ),
    compressed,
  );
  assert.equal(removed.length, 0);
  for (const result of [compressed, photo]) {
    const attempt = captureSession((uri) => removed.push(uri));
    await attempt.take(
      async () => photo,
      async () => {
        attempt.close();
        return result;
      },
    );
  }
  assert.deepEqual(removed, [photo.uri, compressed.uri, photo.uri]);
});

test('a late compression cannot deliver into a reopened camera or unlock a second shot', async () => {
  const session = captureSession();
  const result = session.take(
    async () => photo,
    async () => {
      session.close();
      return photo;
    },
  );
  assert.equal(
    await session.take(
      async () => photo,
      async () => photo,
    ),
    null,
  );
  assert.equal(await result, null);
  assert.deepEqual(
    await captureSession().take(
      async () => photo,
      async () => photo,
    ),
    photo,
  );
});

test('failure and missing picture signal retry, leaving the shutter usable', async () => {
  const session = captureSession();
  const fail = async () => {
    throw new Error('native');
  };
  assert.equal(await session.take(fail, async () => photo), 'failed');
  assert.equal(
    await session.take(
      async () => undefined,
      async () => photo,
    ),
    'failed',
  );
  assert.equal(await session.take(async () => photo, fail), 'failed');
  assert.deepEqual(
    await session.take(
      async () => photo,
      async () => photo,
    ),
    photo,
  );
});

const pause = async () => {};
const transient = Object.assign(new Error('unavailable'), { status: 503 });
const retry = (e: unknown) => e === transient;

test('a dropped status read is retried without uploading again', async () => {
  let attempts = 0;
  assert.equal(
    await pollPhoto(
      async () => {
        if (++attempts === 1) throw transient;
        return attempts === 2 ? 'QUARANTINED' : 'READY';
      },
      pause,
      retry,
    ),
    'ready',
  );
  assert.equal(attempts, 3);
});

test('changing workers after PUT or between polls never reads the old scan as the next worker', async () => {
  for (const allowedReads of [0, 1]) {
    let reads = 0;
    let current = allowedReads > 0;
    const state = await pollPhoto(
      async () => {
        reads++;
        return reads > allowedReads ? 'READY' : 'PENDING';
      },
      async () => {
        current = false;
      },
      retry,
      () => current,
    );
    assert.equal(state, 'paused');
    assert.equal(reads, allowedReads);
  }
});

test('empty status bodies count toward the same retry limit as dropped reads', async () => {
  let reads = 0;
  const state = await pollPhoto(async () => (++reads < 4 ? undefined : 'READY'), pause, retry);
  assert.equal(state, 'timeout');
  assert.equal(reads, 3);
});

test('repeated outages defer scanning to the outbox after bounded retries', async () => {
  let reads = 0;
  const state = await pollPhoto(
    async () => {
      reads++;
      throw transient;
    },
    pause,
    retry,
  );
  assert.equal(state, 'timeout');
  assert.equal(reads, 3);
});

test('a scan only waits between reads, never after the last poll', async () => {
  let reads = 0;
  let waits = 0;
  const state = await pollPhoto(
    async () => {
      reads++;
      return 'PENDING';
    },
    async () => {
      waits++;
    },
    retry,
  );
  assert.equal(state, 'timeout');
  assert.equal(waits, reads - 1);
});

test('never approve a refused or pending photo and stop on permanent errors', async () => {
  for (const state of ['REJECTED', 'DELETED']) {
    assert.equal(await pollPhoto(async () => state, pause, retry), 'rejected');
  }
  assert.equal(await pollPhoto(async () => 'BOUND', pause, retry), 'ready');
  assert.equal(await pollPhoto(async () => 'PENDING', pause, retry), 'timeout');
  await assert.rejects(
    pollPhoto(
      async () => {
        throw new Error('403');
      },
      pause,
      retry,
    ),
    /403/,
  );
});
