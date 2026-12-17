import { fetchWithAuth } from '@/api/apiClient';
import { apiRequest, ApiError, newIdempotencyKey, unwrapResponse } from '@/api/http';

export type AttachmentState =
  | 'PENDING_UPLOAD'
  | 'UPLOADING'
  | 'QUARANTINED'
  | 'READY'
  | 'BOUND'
  | 'REJECTED'
  | 'EXPIRED'
  | 'CANCELLED'
  | 'DELETE_PENDING'
  | 'DELETED';

export interface AttachmentMetadata {
  id: string;
  state: AttachmentState;
  fileName: string;
  mediaType?: string | null;
  sizeBytes?: number | null;
}

export interface AttachmentDraft {
  id: string;
  purpose: string;
  expiresAt: string;
}

export const ALLOWED_PAPER_TYPES = new Set(['image/jpeg', 'image/png', 'application/pdf']);

/** Resolve a canonical MIME type from File.type or filename extension. */
export const resolvePaperMediaType = (file: File): string | null => {
  const raw = file.type.toLowerCase().trim();
  if (ALLOWED_PAPER_TYPES.has(raw)) return raw;
  const lower = file.name.toLowerCase();
  if (lower.endsWith('.pdf')) return 'application/pdf';
  if (lower.endsWith('.png')) return 'image/png';
  if (lower.endsWith('.jpg') || lower.endsWith('.jpeg')) return 'image/jpeg';
  return null;
};

/** Create a LOT_DOCUMENT_CREATE draft owned by the current user on this farm. */
export const createLotDocumentDraft = (farmId: string) =>
  apiRequest<AttachmentDraft>('/attachment-drafts', {
    method: 'POST',
    farmId,
    idempotencyKey: newIdempotencyKey(),
    body: { purpose: 'LOT_DOCUMENT_CREATE' },
  });

/** Upload a single image/PDF into a LOT_DOCUMENT_CREATE draft and wait until quarantine scan marks it READY. */
export const uploadLotPaperFile = async (
  farmId: string,
  draftId: string,
  file: File,
): Promise<AttachmentMetadata> => {
  const mediaType = resolvePaperMediaType(file);
  if (!mediaType) {
    throw new ApiError(400, 'UNSUPPORTED_MEDIA_TYPE', 'UNSUPPORTED_MEDIA_TYPE');
  }
  const maxBytes = mediaType === 'application/pdf' ? 10 * 1024 * 1024 : 5 * 1024 * 1024;
  if (file.size < 1 || file.size > maxBytes) {
    throw new ApiError(400, 'INVALID_INPUT', 'FILE_TOO_LARGE');
  }

  const intent = await apiRequest<AttachmentMetadata>('/attachments/uploads', {
    method: 'POST',
    farmId,
    idempotencyKey: newIdempotencyKey(),
    body: {
      purpose: 'LOT_DOCUMENT_CREATE',
      draftId,
      fileName: file.name,
      declaredMediaType: mediaType,
      expectedBytes: file.size,
    },
  });

  const putRes = await fetchWithAuth(`/attachments/${intent.id}/content`, {
    method: 'PUT',
    headers: {
      'X-Farm-Id': farmId,
      'Content-Type': mediaType,
    },
    body: file,
  });
  await unwrapResponse<AttachmentMetadata>(putRes);

  // Poll briefly until background validation/scanner transitions QUARANTINED -> READY.
  const deadline = Date.now() + 25_000;
  while (Date.now() < deadline) {
    const meta = await apiRequest<AttachmentMetadata>(`/attachments/${intent.id}`, { farmId });
    if (meta.state === 'READY') return meta;
    if (meta.state === 'REJECTED' || meta.state === 'EXPIRED' || meta.state === 'DELETED') {
      throw new ApiError(409, 'CONFLICT', 'ATTACHMENT_REJECTED');
    }
    await new Promise((r) => setTimeout(r, 350));
  }
  throw new ApiError(408, 'TIMEOUT', 'ATTACHMENT_TIMEOUT');
};

/** Cancel an unbound draft attachment when the user removes it before submitting. */
export const cancelDraftAttachment = (farmId: string, id: string) =>
  apiRequest<AttachmentMetadata>(`/attachments/${id}`, { method: 'DELETE', farmId }).catch(
    () => undefined,
  );

/** Fetch a bound attachment (PDF or image) with farm auth headers and open it in a new browser tab. */
export const openProtectedAttachment = async (farmId: string, downloadPath: string) => {
  const path = downloadPath.startsWith('/api/v1')
    ? downloadPath.slice('/api/v1'.length)
    : downloadPath;
  const res = await fetchWithAuth(path, { headers: { 'X-Farm-Id': farmId } });
  if (!res.ok) throw new ApiError(res.status, 'DOWNLOAD_FAILED', res.statusText);
  const blob = await res.blob();
  const url = URL.createObjectURL(blob);
  window.open(url, '_blank', 'noopener,noreferrer');
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
};
