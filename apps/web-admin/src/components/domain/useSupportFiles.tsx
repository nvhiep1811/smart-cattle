import { useLingui } from '@lingui/react/macro';
import { useEffect, useRef, useState } from 'react';
import { Paperclip, X } from 'lucide-react';
import {
  MAX_FILES,
  prepareFiles,
  validateFile,
  type PendingFile,
  type UploadApi,
  type UploadTarget,
} from '@smartcattle/support-core';
import { fetchWithAuth } from '@/api/apiClient';
import { apiRequest, newIdempotencyKey, unwrapResponse } from '@/api/http';

export type Scope =
  | { farmId: string; ticketId?: string }
  | { admin: true; ticketId: string }
  | { admin: true; conversationId: string };

export function useSupportFiles(scope: Scope, disabled: boolean) {
  const active = useRef(true);
  useEffect(() => {
    active.current = true;
    return () => {
      active.current = false;
    };
  }, []);
  const { t } = useLingui();
  const [files, setFiles] = useState<PendingFile<File>[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const input = useRef<HTMLInputElement>(null);
  const [target] = useState<UploadTarget>(() =>
    'conversationId' in scope
      ? { purpose: 'SUPPORT_CONVERSATION_MESSAGE', parentId: scope.conversationId }
      : scope.ticketId
        ? { purpose: 'SUPPORT_TICKET_MESSAGE', parentId: scope.ticketId }
        : { key: newIdempotencyKey() },
  );
  const admin = 'admin' in scope;
  const farmId = admin ? undefined : scope.farmId;
  const base = admin ? '/admin/attachments' : '/attachments';
  const locked = busy || disabled;
  const limits = t`Tối đa 5 tệp. JPG, PNG đến 5 MB; PDF đến 10 MB.`;
  const api: UploadApi<File> = {
    draft: (key) =>
      apiRequest('/attachment-drafts', {
        method: 'POST',
        farmId,
        idempotencyKey: key,
        body: { purpose: 'SUPPORT_TICKET_CREATE' },
      }),
    intent: (body, key) =>
      apiRequest(base + '/uploads', { method: 'POST', farmId, idempotencyKey: key, body }),
    put: async (id, f) =>
      unwrapResponse(
        await fetchWithAuth(base + '/' + id + '/content', {
          method: 'PUT',
          headers: { 'Content-Type': f.type, ...(farmId ? { 'X-Farm-Id': farmId } : {}) },
          body: f.source,
        }),
      ),
    status: (id) => apiRequest(base + '/' + id, { farmId }),
  };
  const prepare = async () => {
    if (!files.length) return {};
    setError('');
    setBusy(true);
    try {
      const result = await prepareFiles(files, api, target, () => active.current);
      return active.current ? result : null;
    } catch (e) {
      setError(
        e instanceof Error && e.message === 'REJECTED'
          ? t`Tệp không qua kiểm tra. Hãy bỏ tệp đó và chọn lại.`
          : t`Chưa tải được tệp. Hãy thử lại hoặc bỏ tệp để gửi tin nhắn.`,
      );
      return null;
    } finally {
      setBusy(false);
    }
  };
  const remove = (f: PendingFile<File>) => {
    setFiles(files.filter((x) => x !== f));
    setError('');
    if (f.id)
      void apiRequest(base + '/' + f.id, { method: 'DELETE', farmId }).catch(() => undefined);
  };
  const picker = (
    <>
      <input
        ref={input}
        hidden
        multiple
        type="file"
        accept=".jpg,.jpeg,.png,.pdf"
        disabled={locked}
        onChange={(e) => {
          const selected = Array.from(e.target.files ?? []);
          e.target.value = '';
          if (!selected.length) return;
          const next = selected.map((source) => ({
            source,
            key: newIdempotencyKey(),
            type:
              source.type ||
              (/\.pdf$/i.test(source.name)
                ? 'application/pdf'
                : /\.png$/i.test(source.name)
                  ? 'image/png'
                  : 'image/jpeg'),
            name: source.name.normalize('NFC'),
            size: source.size,
          }));
          if (next.length + files.length > MAX_FILES || next.some((f) => validateFile(f))) {
            setError(limits);
            return;
          }
          setError('');
          setFiles([...files, ...next]);
        }}
      />
      <button
        type="button"
        aria-label={t`Đính kèm`}
        title={limits}
        onClick={() => input.current?.click()}
        disabled={locked || files.length >= MAX_FILES}
        className="inline-flex h-10 min-w-10 shrink-0 cursor-pointer items-center justify-center gap-2 rounded-full text-sm font-semibold text-brand-ink hover:bg-surface-sunken disabled:opacity-50 focus-visible:outline-2 focus-visible:outline-focus"
      >
        <Paperclip size={18} aria-hidden />
        {'key' in target ? t`Đính kèm` : null}
      </button>
    </>
  );
  const list = (
    <div aria-live="polite" className="flex flex-wrap gap-1.5 empty:hidden">
      {files.map((f) => {
        const { name } = f;
        return (
          <button
            key={f.key}
            type="button"
            disabled={locked}
            onClick={() => remove(f)}
            title={f.name}
            aria-label={t`Bỏ tệp ${name}`}
            className="inline-flex min-h-9 min-w-0 max-w-full items-center gap-2 rounded-xl bg-surface-sunken px-3 text-xs font-semibold text-ink focus-visible:outline-2 focus-visible:outline-focus"
          >
            <span className="truncate">{f.name}</span>
            <X size={15} className="shrink-0" aria-hidden />
          </button>
        );
      })}
      {busy && <span className="self-center text-xs text-ink-muted">{t`Đang kiểm tra tệp…`}</span>}
      {error && (
        <span role="alert" className="text-sm text-danger">
          {error}
        </span>
      )}
    </div>
  );
  return {
    picker,
    list,
    prepare,
    busy,
    hasFiles: files.length > 0,
    clear: () => {
      setFiles([]);
      setError('');
    },
  };
}
