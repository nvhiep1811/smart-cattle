import * as Crypto from 'expo-crypto';
import { createUpload, getAttachment, putContent } from '@/api/support.api';
import { preparePhoto, type Photo } from '@/features/scan';

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

/**
 * Uploads one photo of my task for a purpose: an intent for the task, the JPEG bytes, then polling (with backoff) until
 * the server's scan marks it READY. Returns the attachment id to bind.
 */
async function uploadPhoto(
  farmId: string,
  taskId: string,
  photo: Photo,
  purpose: 'WORK_TASK_EVIDENCE' | 'LOT_DOCUMENT',
  fileName: string,
): Promise<string> {
  const jpeg = await preparePhoto(photo);
  const bytes = await (await fetch(jpeg.uri)).arrayBuffer();
  const meta = await createUpload(
    farmId,
    {
      purpose,
      parentId: taskId,
      fileName,
      declaredMediaType: 'image/jpeg',
      expectedBytes: bytes.byteLength,
    },
    Crypto.randomUUID(),
  );
  if (!meta.uploadPath || !meta.statusPath) throw new Error('Upload path missing');
  await putContent(farmId, meta.uploadPath, bytes, 'image/jpeg');
  // The scan takes seconds: ask often (every 1.5 s at most) so a ready photo is bound at once, for up to about 90 s.
  for (let attempt = 0, delay = 500; attempt < 60; attempt++, delay = Math.min(delay * 1.5, 1500)) {
    const status = await getAttachment(farmId, meta.statusPath);
    if (status.state === 'READY' || status.state === 'BOUND') return meta.id;
    if (status.state === 'REJECTED' || status.state === 'DELETED')
      throw new Error('Photo rejected');
    await wait(delay);
  }
  throw new Error('Photo scan timed out');
}

/** One step photo of my task, to bind to the step. */
export const uploadStepPhoto = (farmId: string, taskId: string, photo: Photo) =>
  uploadPhoto(farmId, taskId, photo, 'WORK_TASK_EVIDENCE', `buoc-${Date.now()}.jpg`);

/** One page of an intake's purchase paper, to keep with the paper (tủ hồ sơ của lô). */
export const uploadPaperPage = (farmId: string, taskId: string, photo: Photo) =>
  uploadPhoto(farmId, taskId, photo, 'LOT_DOCUMENT', `trang-${Date.now()}.jpg`);
