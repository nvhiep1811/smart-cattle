import assert from 'node:assert/strict';
import { test } from 'node:test';
import { prepareFiles, validateFile, type PendingFile, type UploadApi } from './uploads.ts';

test('leaving during intent creation stops before byte upload', async () => {
  let active = true;
  const api: UploadApi<string> = {
    intent: async () => {
      active = false;
      return { id: 'no-upload' };
    },
    put: async () => assert.fail('must not upload'),
    status: async () => assert.fail('must not poll'),
  };
  await assert.rejects(
    prepareFiles(
      [file()],
      api,
      { purpose: 'SUPPORT_TICKET_MESSAGE', parentId: 'ticket' },
      () => active,
    ),
    /CANCELLED/,
  );
});
const file = (): PendingFile<string> => ({
  name: 'Máng.jpg',
  type: 'image/jpeg',
  size: 123,
  source: 'bytes',
  key: 'k',
});

test('boundaries and filename match', () => {
  assert.equal(validateFile({ ...file(), size: 5242880 }), null);
  assert.equal(validateFile({ ...file(), size: 5242881 }), 'size');
  assert.equal(validateFile({ ...file(), name: 'a.pdf' }), 'type');
  assert.equal(
    validateFile({ ...file(), name: 'a.pdf', type: 'application/pdf', size: 10485760 }),
    null,
  );
  assert.equal(validateFile({ ...file(), name: 'a/b.jpg' }), 'type');
});

test('retry after lost PUT response keeps draft, intent and byte order; never bind rejected files', async () => {
  const log: string[] = [];
  let lose = true;
  const api: UploadApi<string> = {
    draft: async (key) => {
      log.push(key);
      return { id: 'draft' };
    },
    intent: async (body, key) => {
      log.push(key);
      assert.equal(body.draftId, 'draft');
      return { id: key };
    },
    put: async (id) => {
      log.push('put:' + id);
      if (lose) {
        lose = false;
        throw Error('timeout');
      }
    },
    status: async (id) => ({ state: id === 'bad' ? 'REJECTED' : 'READY' }),
  };
  const batch = { key: 'draft-key' };
  const files = [file(), { ...file(), key: 'b' }];
  await assert.rejects(prepareFiles(files, api, batch), /timeout/);
  assert.deepEqual(await prepareFiles(files, api, batch), {
    attachmentDraftId: 'draft',
    attachmentIds: ['k', 'b'],
  });
  assert.deepEqual(log, ['draft-key', 'k', 'put:k', 'b', 'put:b']);
  await assert.rejects(prepareFiles([{ ...file(), key: 'bad' }], api, batch), /REJECTED/);
  assert.deepEqual(await prepareFiles([], api, batch), {});
});

test('file-only reply targets the ticket, never creates a draft', async () => {
  const api: UploadApi<string> = {
    intent: async (body) => {
      assert.equal(body.parentId, 't');
      assert.equal(body.purpose, 'SUPPORT_TICKET_MESSAGE');
      return { id: 'r' };
    },
    put: async () => {},
    status: async () => ({ state: 'READY' }),
  };
  assert.deepEqual(
    await prepareFiles([file()], api, { purpose: 'SUPPORT_TICKET_MESSAGE', parentId: 't' }),
    { attachmentIds: ['r'] },
  );
});
