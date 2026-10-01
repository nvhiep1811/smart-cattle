import React from 'react';
import { Paperclip } from 'lucide-react';
import type { TicketAttachment } from '@/api/tickets';

const sizeText = (bytes: number) =>
  bytes >= 1_048_576
    ? `${(bytes / 1_048_576).toFixed(1).replace('.', ',')} MB`
    : `${Math.max(1, Math.round(bytes / 1024))} KB`;

/**
 * Files sent with a ticket message. The API returns an empty list until uploads exist, so this
 * renders nothing today; it is the slot the upload work will fill.
 */
export const TicketAttachments: React.FC<{ items: TicketAttachment[] | undefined }> = ({
  items,
}) => {
  if (!items?.length) return null;
  return (
    <ul aria-label="Tệp đính kèm" className="m-0 flex list-none flex-wrap gap-2 p-0">
      {items.map((file) => (
        <li key={file.id}>
          <a
            href={file.url}
            target="_blank"
            rel="noreferrer"
            className="inline-flex max-w-[260px] items-center gap-2 rounded-lg border border-line bg-surface px-2.5 py-1.5 text-xs text-ink no-underline hover:bg-surface-sunken"
          >
            <Paperclip className="h-3.5 w-3.5 shrink-0 text-ink-muted" aria-hidden />
            <span className="truncate font-semibold">{file.name}</span>
            <span className="shrink-0 tabular-nums text-ink-muted">{sizeText(file.size)}</span>
          </a>
        </li>
      ))}
    </ul>
  );
};
