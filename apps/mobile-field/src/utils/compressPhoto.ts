import { ImageManipulator, SaveFormat } from 'expo-image-manipulator';
import {
  computePhotoResize,
  EVIDENCE_PHOTO_PRESET,
  type PhotoPreset,
} from './photoCompression';

export interface LocalPhotoInput {
  uri: string;
  width: number;
  height: number;
}

/** Resizes (when larger than preset.maxEdge) and encodes a local photo as JPEG. */
export async function compressPhoto(
  photo: LocalPhotoInput,
  preset: PhotoPreset = EVIDENCE_PHOTO_PRESET,
): Promise<LocalPhotoInput> {
  const context = ImageManipulator.manipulate(photo.uri);
  const target = computePhotoResize(photo.width, photo.height, preset.maxEdge);
  if (target) context.resize(target);
  const image = await context.renderAsync();
  const saved = await image.saveAsync({ compress: preset.compress, format: SaveFormat.JPEG });
  return { uri: saved.uri, width: saved.width, height: saved.height };
}

/**
 * Compresses a freshly captured evidence photo before it enters durable Outbox storage.
 * Falls back to the raw capture if manipulation fails so field capture is never blocked.
 */
export async function compressEvidencePhoto(photo: LocalPhotoInput): Promise<LocalPhotoInput> {
  try {
    return await compressPhoto(photo, EVIDENCE_PHOTO_PRESET);
  } catch {
    return photo;
  }
}
