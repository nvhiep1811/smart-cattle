import * as Crypto from 'expo-crypto';
import { createUpload, getAttachment, putContent } from '@/api/support.api';
import { preparePhoto, type Photo } from '@/features/scan';

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

/**
 * Uploads one step photo of my task: an intent for the task, the JPEG bytes, then polling (with backoff) until the
 * server's scan marks it READY. Returns the attachment id to bind to the step.
 */
export async function uploadStepPhoto(
  farmId: string,
  taskId: string,
  photo: Photo,
): Promise<string> {
  const jpeg = await preparePhoto(photo);
  const bytes = await (await fetch(jpeg.uri)).arrayBuffer();
  const meta = await createUpload(
    farmId,
    {
      purpose: 'WORK_TASK_EVIDENCE',
      parentId: taskId,
      fileName: `buoc-${Date.now()}.jpg`,
      declaredMediaType: 'image/jpeg',
      expectedBytes: bytes.byteLength,
    },
    Crypto.randomUUID(),
  );
  if (!meta.uploadPath || !meta.statusPath) throw new Error('Upload path missing');
  await putContent(farmId, meta.uploadPath, bytes, 'image/jpeg');
  for (let attempt = 0, delay = 800; attempt < 16; attempt++, delay = Math.min(delay * 1.6, 5000)) {
    const status = await getAttachment(farmId, meta.statusPath);
    if (status.state === 'READY' || status.state === 'BOUND') return meta.id;
    if (status.state === 'REJECTED' || status.state === 'DELETED')
      throw new Error('Photo rejected');
    await wait(delay);
  }
  throw new Error('Photo scan timed out');
}
