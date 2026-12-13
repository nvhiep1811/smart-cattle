import { useLingui, Trans } from '@lingui/react/macro';
import React, { useState } from 'react';
import { FileText, Image as ImageIcon, Loader2 } from 'lucide-react';
import { fetchWithAuth } from '@/api/apiClient';
import type { TicketAttachment } from '@/api/tickets';

const sizeText = (bytes: number) =>
  bytes >= 1_048_576
    ? `${(bytes / 1_048_576).toFixed(1).replace('.', ',')} MB`
    : `${Math.max(1, Math.round(bytes / 1024))} KB`;

/**
 * Opens a private file: downloadPath is an authenticated API path ("/api/v1/…/content", the admin alias for
 * the support desk), so it is fetched with the session and handed to the browser as a blob.
 */
const openFile = async (file: TicketAttachment, farmId?: string) => {
  const base = farmId ? '/attachments' : '/admin/attachments';
  const response = await fetchWithAuth(base + '/' + encodeURIComponent(file.id) + '/content', {
    headers: farmId ? { 'X-Farm-Id': farmId } : {},
  });
  if (!response.ok) throw new Error(String(response.status));
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement('a');
  link.href = url;
  link.download = file.fileName;
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 60_000);
};

/** Files sent with a ticket or one of its messages (docs/api/core-attachments-handoff.md). */
export const TicketAttachments: React.FC<{
  items: TicketAttachment[] | undefined;
  farmId?: string;
}> = ({ items, farmId }) => {
  const { t } = useLingui();
  const [opening, setOpening] = useState<string | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  if (!items?.length) return null;

  const open = async (file: TicketAttachment) => {
    setOpening(file.id);
    setFailed(null);
    try {
      await openFile(file, farmId);
    } catch {
      setFailed(file.id);
    } finally {
      setOpening(null);
    }
  };

  return (
    <ul aria-label={t`Tệp đính kèm`} className="m-0 flex list-none flex-wrap gap-2 p-0">
      {items.map((file) => {
        const Icon = file.mediaType === 'application/pdf' ? FileText : ImageIcon;
        return (
          <li key={file.id} className="flex flex-col gap-0.5">
            <button
              type="button"
              onClick={() => void open(file)}
              disabled={opening === file.id}
              className="inline-flex max-w-[260px] cursor-pointer items-center gap-2 rounded-lg border border-line bg-surface px-2.5 py-1.5 text-xs text-ink hover:bg-surface-sunken disabled:cursor-wait focus-visible:outline-2 focus-visible:outline-focus"
            >
              {opening === file.id ? (
                <Loader2 className="h-3.5 w-3.5 shrink-0 animate-spin text-ink-muted" aria-hidden />
              ) : (
                <Icon className="h-3.5 w-3.5 shrink-0 text-ink-muted" aria-hidden />
              )}
              <span className="truncate font-semibold">{file.fileName}</span>
              <span className="shrink-0 tabular-nums text-ink-muted">
                {sizeText(file.sizeBytes)}
              </span>
            </button>
            {failed === file.id && (
              <span role="alert" className="text-[11px] font-semibold text-danger">
                <Trans>Không mở được tệp.</Trans>
              </span>
            )}
          </li>
        );
      })}
    </ul>
  );
};
