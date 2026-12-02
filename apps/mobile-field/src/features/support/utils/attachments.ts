import * as Crypto from 'expo-crypto';
import { ApiError } from '@/api/errors';
import { createDraft, createUpload, getAttachment, putContent } from '@/api/support.api';
import { compressPhoto } from '@/utils/compressPhoto';
import { EVIDENCE_PHOTO_PRESET } from '@/utils/photoCompression';

/** A photo picked on the create form, then uploaded and scanned by the server. */
export type PendingPhoto = {
  localId: string;
  uri: string;
  state: 'uploading' | 'ready' | 'failed';
  attachmentId?: string;
};

export const MAX_PHOTOS = 3;

/** True when the server says attachments are switched off or not ready (503, or 404 on the route). */
export const attachmentsUnavailable = (error: unknown) =>
  error instanceof ApiError && (error.status === 503 || error.status === 404);

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

/**
 * One create form owns one draft: every photo is an intent on that draft, uploaded as raw JPEG bytes,
 * then polled (with backoff, never a busy loop) until the scanner marks it READY.
 */
export class TicketPhotoUploader {
  private draft: Promise<string> | null = null;
  private readonly farmId: string;

  constructor(farmId: string) {
    this.farmId = farmId;
  }

  draftId() {
    if (!this.draft) {
      const key = Crypto.randomUUID();
      this.draft = createDraft(this.farmId, key).then((d) => d.id);
      // A failed draft is retried on the next photo with a fresh key.
      this.draft.catch(() => {
        this.draft = null;
      });
    }
    return this.draft;
  }

  async upload(photo: { uri: string; width: number; height: number }): Promise<string> {
    const draftId = await this.draftId();
    const jpeg = await compressPhoto(photo, EVIDENCE_PHOTO_PRESET);
    const bytes = await (await fetch(jpeg.uri)).arrayBuffer();
    const meta = await createUpload(
      this.farmId,
      {
        purpose: 'SUPPORT_TICKET_CREATE',
        draftId,
        fileName: `anh-${Date.now()}.jpg`,
        declaredMediaType: 'image/jpeg',
        expectedBytes: bytes.byteLength,
      },
      Crypto.randomUUID(),
    );
    if (!meta.uploadPath || !meta.statusPath) throw new Error('Upload path missing');
    await putContent(this.farmId, meta.uploadPath, bytes, 'image/jpeg');
    for (
      let attempt = 0, delay = 800;
      attempt < 12;
      attempt++, delay = Math.min(delay * 1.6, 5000)
    ) {
      const status = await getAttachment(this.farmId, meta.statusPath);
      if (status.state === 'READY' || status.state === 'BOUND') return meta.id;
      if (status.state === 'REJECTED' || status.state === 'DELETED')
        throw new Error('Photo rejected');
      await wait(delay);
    }
    throw new Error('Photo scan timed out');
  }
}
