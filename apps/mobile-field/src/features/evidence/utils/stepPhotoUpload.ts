import { translate } from '@smartcattle/i18n';
import * as Crypto from 'expo-crypto';
import { File } from 'expo-file-system';
import { Platform } from 'react-native';
import { ApiError } from '@/api/errors';
import { createUpload, getAttachment, putContent } from '@/api/support.api';
import { preparePhoto, type Photo } from '@/features/scan';
import { compressPhoto } from '@/utils/compressPhoto';
import { isRetryable } from '@/sync';
import { EVIDENCE_PHOTO_PRESET, needsEvidenceCompression } from '@/utils/photoCompression';
import { pollPhoto } from './pollPhoto';

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

type ScanCheckpoint = {
  scanId?: string;
  onUploaded: (id: string) => void | Promise<void>;
};

/** A completed PUT can resume at the scan, even if the local copy is no longer available. */
async function uploadPhoto(
  farmId: string,
  taskId: string,
  photo: Photo,
  purpose: 'WORK_TASK_EVIDENCE' | 'LOT_DOCUMENT',
  fileName: string,
  checkpoint?: ScanCheckpoint,
): Promise<string> {
  if (checkpoint?.scanId) {
    const id = checkpoint.scanId;
    return awaitScan(farmId, id, `/attachments/${encodeURIComponent(id)}`);
  }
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
  await checkpoint?.onUploaded(meta.id);
  return awaitScan(farmId, meta.id, meta.statusPath);
}

async function awaitScan(farmId: string, id: string, path: string) {
  const result = await pollPhoto(
    async () => (await getAttachment(farmId, path))?.state,
    wait,
    (error) => error instanceof ApiError && isRetryable(error),
  );
  if (result === 'ready') return id;
  if (result === 'rejected') {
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
export const uploadStepPhoto = (
  farmId: string,
  taskId: string,
  photo: Photo,
  checkpoint?: ScanCheckpoint,
) => uploadPhoto(farmId, taskId, photo, 'WORK_TASK_EVIDENCE', `buoc-${Date.now()}.jpg`, checkpoint);

/** One page of an intake's purchase paper, to keep with the paper (tủ hồ sơ của lô). */
export const uploadPaperPage = (farmId: string, taskId: string, photo: Photo) =>
  uploadPhoto(farmId, taskId, photo, 'LOT_DOCUMENT', `trang-${Date.now()}.jpg`);
