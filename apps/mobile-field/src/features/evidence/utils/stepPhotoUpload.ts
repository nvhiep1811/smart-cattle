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
import { readEvidenceBytes } from './readEvidenceBytes';

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

export class PhotoUploadPaused extends Error {}

type ScanCheckpoint = {
  isCurrent: () => boolean;
  scanId?: string;
  onUploaded: (id: string) => void | Promise<void>;
};

/** A completed PUT can resume at the scan, even if the local copy is no longer available. */
async function uploadPhoto(
  farmId: string,
  taskId: string,
  photo: Photo,
  purpose:
    'WORK_TASK_EVIDENCE' | 'LOT_DOCUMENT' | 'HEALTH_RECORD_EVIDENCE' | 'LATE_HEALTH_EVIDENCE',
  fileName: string,
  checkpoint?: ScanCheckpoint,
): Promise<string> {
  if (checkpoint?.scanId) {
    const id = checkpoint.scanId;
    return awaitScan(farmId, id, `/attachments/${encodeURIComponent(id)}`, checkpoint.isCurrent);
  }
  const missingPhoto = () =>
    new ApiError(
      410,
      'LOCAL_FILE_MISSING',
      translate(
        /*i18n*/ {
          id: 'field.stepPhotoUpload.missing',
          message: 'Ảnh tạm trên máy không còn, cần chụp lại.',
        },
      ),
    );
  if (Platform.OS !== 'web' && photo.uri.startsWith('file://') && !new File(photo.uri).exists)
    throw missingPhoto();
  const jpeg =
    purpose === 'LOT_DOCUMENT'
      ? await preparePhoto(photo)
      : needsEvidenceCompression(photo, EVIDENCE_PHOTO_PRESET.maxEdge)
        ? await compressPhoto(photo, EVIDENCE_PHOTO_PRESET)
        : photo;
  const bytes = await readEvidenceBytes(
    jpeg.uri,
    Platform.OS === 'web'
      ? undefined
      : async (uri) => {
          const file = new File(uri);
          return file.exists ? file.arrayBuffer() : null;
        },
  );
  if (!bytes?.byteLength) throw missingPhoto();
  if (checkpoint && !checkpoint.isCurrent()) throw new PhotoUploadPaused();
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
  if (checkpoint && !checkpoint.isCurrent()) throw new PhotoUploadPaused();
  await putContent(farmId, meta.uploadPath, bytes, 'image/jpeg');
  // Save the original worker's scan even if they signed out while the PUT was in flight.
  await checkpoint?.onUploaded(meta.id);
  return awaitScan(farmId, meta.id, meta.statusPath, checkpoint?.isCurrent);
}

async function awaitScan(farmId: string, id: string, path: string, isCurrent?: () => boolean) {
  const result = await pollPhoto(
    async () => (await getAttachment(farmId, path))?.state,
    wait,
    (error) => error instanceof ApiError && isRetryable(error),
    isCurrent,
  );
  if (result === 'paused') throw new PhotoUploadPaused();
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

export const uploadHealthPhoto = (
  farmId: string,
  reportId: string,
  photo: Photo,
  late: boolean,
  checkpoint: ScanCheckpoint,
) =>
  uploadPhoto(
    farmId,
    reportId,
    photo,
    late ? 'LATE_HEALTH_EVIDENCE' : 'HEALTH_RECORD_EVIDENCE',
    `bao-${Date.now()}.jpg`,
    checkpoint,
  );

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
