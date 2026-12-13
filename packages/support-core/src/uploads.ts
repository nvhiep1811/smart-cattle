export const MAX_FILES = 5;
export interface PendingFile<T> {
  source: T;
  key: string;
  name: string;
  type: string;
  size: number;
  id?: string;
  ready?: boolean;
}
export type UploadTarget =
  | { key: string; draftId?: string }
  | { purpose: 'SUPPORT_TICKET_MESSAGE' | 'SUPPORT_CONVERSATION_MESSAGE'; parentId: string };
export type SupportReply = { content: string; attachmentIds?: string[] };

export interface UploadApi<T> {
  draft?: (key: string) => Promise<{ id: string }>;
  intent: (
    body: {
      purpose: string;
      draftId?: string;
      parentId?: string;
      fileName: string;
      declaredMediaType: string;
      expectedBytes: number;
    },
    key: string,
  ) => Promise<{ id: string }>;
  put: (id: string, file: PendingFile<T>) => Promise<unknown>;
  status: (id: string) => Promise<{ state: string }>;
}

export function validateFile({
  name,
  type,
  size,
}: Pick<PendingFile<unknown>, 'name' | 'type' | 'size'>) {
  const pdf = type === 'application/pdf';
  const suffix = pdf
    ? /\.pdf$/i
    : type === 'image/png'
      ? /\.png$/i
      : type === 'image/jpeg'
        ? /\.jpe?g$/i
        : null;
  if (!suffix?.test(name) || name.length > 180 || /[\\/\p{Cc}\p{Cf}]/u.test(name)) return 'type';
  return size > 0 && size <= (pdf ? 10 : 5) * 1024 * 1024 ? null : 'size';
}

// Keep the same draft, intent and bytes on retries. A lost PUT may already have reached Core.
export async function prepareFiles<T>(
  files: PendingFile<T>[],
  api: UploadApi<T>,
  target: UploadTarget,
  active: () => boolean = () => true,
) {
  if (!files.length) return {};
  if (files.length > MAX_FILES || files.some((f) => validateFile(f))) throw Error('INVALID_FILE');
  if ('key' in target && !target.draftId) {
    if (!api.draft) throw Error('NO_DRAFT');
    target.draftId = (await api.draft(target.key)).id;
  }
  const scope =
    'key' in target ? { purpose: 'SUPPORT_TICKET_CREATE', draftId: target.draftId } : target;
  const attachmentIds: string[] = [];
  for (const file of files) {
    if (!active()) throw Error('CANCELLED');
    const fresh = !file.id;
    file.id ??= (
      await api.intent(
        {
          ...scope,
          fileName: file.name.normalize('NFC'),
          declaredMediaType: file.type,
          expectedBytes: file.size,
        },
        file.key,
      )
    ).id;
    if (!file.ready) {
      if (!active()) throw Error('CANCELLED');
      if (fresh || (await api.status(file.id)).state === 'PENDING_UPLOAD')
        await api.put(file.id, file);
      for (let n = 0; n < 14; n++) {
        if (!active()) throw Error('CANCELLED');
        const { state } = await api.status(file.id);
        if (state === 'READY') {
          file.ready = true;
          break;
        }
        if (!['PENDING_UPLOAD', 'UPLOADING', 'QUARANTINED'].includes(state))
          throw Error('REJECTED');
        await new Promise((resolve) => setTimeout(resolve, Math.min(800 * 2 ** n, 5000)));
      }
      if (!file.ready) throw Error('SCAN_TIMEOUT');
    }
    attachmentIds.push(file.id);
  }
  return 'key' in target ? { attachmentIds, attachmentDraftId: target.draftId } : { attachmentIds };
}
