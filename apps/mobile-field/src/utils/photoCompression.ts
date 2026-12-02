export interface PhotoPreset {
  readonly maxEdge: number;
  readonly compress: number;
}

/**
 * Operational evidence photos (feeding, cleaning, vaccination, health reports, support tickets):
 * 1280px long edge at 0.78 JPEG cuts 4032x3024 (~4 MB) down to ~150-250 KB while staying sharp
 * on both mobile and web-admin, saving Outbox disk space and mobile data.
 */
export const EVIDENCE_PHOTO_PRESET: PhotoPreset = {
  maxEdge: 1280,
  compress: 0.78,
};

/** AI Vision skin screening & A4 document pages keep higher resolution for fine texture/text. */
export const SCAN_PHOTO_PRESET: PhotoPreset = {
  maxEdge: 1600,
  compress: 0.85,
};

/** Returns the target resize dimension if the image exceeds maxEdge, or null when already small enough. */
export function computePhotoResize(
  width: number,
  height: number,
  maxEdge: number,
): { width: number } | { height: number } | null {
  if (!Number.isFinite(width) || !Number.isFinite(height) || width <= 0 || height <= 0) {
    return null;
  }
  const long = Math.max(width, height);
  if (long <= maxEdge) return null;
  return width >= height ? { width: maxEdge } : { height: maxEdge };
}

/**
 * True when an evidence photo still needs resize or JPEG re-encoding before upload.
 * Skips double-compression for photos already saved as <= maxEdge JPEG right after capture.
 */
export function needsEvidenceCompression(
  photo: { uri: string; width: number; height: number },
  maxEdge = EVIDENCE_PHOTO_PRESET.maxEdge,
): boolean {
  if (!Number.isFinite(photo.width) || !Number.isFinite(photo.height)) return true;
  if (photo.width <= 0 || photo.height <= 0) return true;
  if (Math.max(photo.width, photo.height) > maxEdge) return true;
  const cleanUri = photo.uri.split('?')[0].toLowerCase();
  return !(cleanUri.endsWith('.jpg') || cleanUri.endsWith('.jpeg'));
}
