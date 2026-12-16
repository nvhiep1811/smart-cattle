import { translate } from '@smartcattle/i18n';
import * as Crypto from 'expo-crypto';
import { File } from 'expo-file-system';
import { Platform } from 'react-native';
import { ApiError } from '@/api/errors';
import { createUpload, getAttachment, putContent } from '@/api/support.api';
import { preparePhoto, type Photo } from '@/features/scan';
import { compressPhoto } from '@/utils/compressPhoto';
import { EVIDENCE_PHOTO_PRESET, needsEvidenceCompression } from '@/utils/photoCompression';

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
  if (Platform.OS !== 'web' && photo.uri.startsWith('file://') && !new File(photo.uri).exists) {
    throw new ApiError(
      410,
      'LOCAL_FILE_MISSING',
      translate(
        /*i18n*/ {
          id: 'field.stepPhotoUpload.missing',
          message: 'Ảnh tạm trên máy không còn, cần chụp lại.',
        },
      ),
    );
  }
  const jpeg =
    purpose === 'LOT_DOCUMENT'
      ? await preparePhoto(photo)
      : needsEvidenceCompression(photo, EVIDENCE_PHOTO_PRESET.maxEdge)
        ? await compressPhoto(photo, EVIDENCE_PHOTO_PRESET)
        : photo;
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
  // The server triggers scanning right after upload: poll quickly at first (250 ms → 1 s cap) for up to ~90 s.
  for (
    let attempt = 0, delay = 250;
    attempt < 95;
    attempt++, delay = Math.min(Math.round(delay * 1.4), 1000)
  ) {
    const status = await getAttachment(farmId, meta.statusPath);
    if (status.state === 'READY' || status.state === 'BOUND') return meta.id;
    if (status.state === 'REJECTED' || status.state === 'DELETED')
      throw new ApiError(
        422,
        'PHOTO_REJECTED',
        translate(
          /*i18n*/ {
            id: 'field.stepPhotoUpload.invalid',
            message: 'Ảnh không hợp lệ, cần chụp lại.',
          },
        ),
      );
    await wait(delay);
  }
  throw new ApiError(
    504,
    'PHOTO_SCAN_TIMEOUT',
    translate(
      /*i18n*/ { id: 'field.stepPhotoUpload.timeout', message: 'Kiểm tra ảnh quá thời gian chờ.' },
    ),
  );
}

/** One step photo of my task, to bind to the step. */
export const uploadStepPhoto = (farmId: string, taskId: string, photo: Photo) =>
  uploadPhoto(farmId, taskId, photo, 'WORK_TASK_EVIDENCE', `buoc-${Date.now()}.jpg`);

/** One page of an intake's purchase paper, to keep with the paper (tủ hồ sơ của lô). */
export const uploadPaperPage = (farmId: string, taskId: string, photo: Photo) =>
  uploadPhoto(farmId, taskId, photo, 'LOT_DOCUMENT', `trang-${Date.now()}.jpg`);
