import { useLingui, Trans } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import { Copy, EllipsisVertical } from 'lucide-react';
import type { TicketDetail } from '@/api/tickets';
import { TICKET_CATEGORY, TICKET_IMPACT, ticketCode } from '@/components/domain/ticketLabels';
import { formatDateTime } from '@/utils/format';

const Row = ({ label, children }: { label: string; children: React.ReactNode }) => (
  <div className="flex justify-between gap-3 border-b border-dashed border-line py-2 last:border-0">
    <dt className="text-xs text-ink-muted">{label}</dt>
    <dd className="m-0 text-right text-[13px] text-ink">{children}</dd>
  </div>
);

/** "⋮" in the exchange header: general ticket info. Attachments join here once the API supports them. */
export const TicketInfoMenu: React.FC<{ ticket: TicketDetail }> = ({ ticket }) => {
  const { t } = useLingui();
  const [open, setOpen] = useState(false);
  const [copied, setCopied] = useState(false);
  const root = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onPointer = (e: PointerEvent) =>
      !root.current?.contains(e.target as Node) && setOpen(false);
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    document.addEventListener('pointerdown', onPointer);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('pointerdown', onPointer);
      document.removeEventListener('keydown', onKey);
    };
  }, [open]);

  const code = ticketCode(ticket.id);
  return (
    <div ref={root} className="relative">
      <button
        type="button"
        aria-label={t`Thông tin yêu cầu`}
        aria-expanded={open}
        onClick={() => setOpen((v) => !v)}
        className="flex h-8 w-8 items-center justify-center rounded-lg border border-line bg-surface text-ink hover:bg-surface-sunken"
      >
        <EllipsisVertical className="h-[18px] w-[18px]" aria-hidden />
      </button>
      {open && (
        <div className="absolute right-0 top-[calc(100%+6px)] z-20 w-[300px] rounded-xl border border-line bg-surface p-4 shadow-[0_12px_32px_-8px_rgba(17,24,39,0.22)]">
          <span className="text-[11px] font-bold uppercase tracking-[0.06em] text-ink-muted">
            <Trans>Thông tin chung</Trans>
          </span>
          <dl className="m-0 mt-2">
            <Row label={t`Mã yêu cầu`}>
              <span className="font-mono font-bold">{code}</span>
              <button
                type="button"
                aria-label={t`Sao chép mã yêu cầu`}
                onClick={() =>
                  void navigator.clipboard?.writeText(code).then(() => setCopied(true))
                }
                className="ml-1.5 align-[-2px] text-brand-ink"
              >
                <Copy className="h-3.5 w-3.5" aria-hidden />
              </button>
              {copied && (
                <span className="sr-only">
                  <Trans>Đã sao chép</Trans>
                </span>
              )}
            </Row>
            <Row label={t`Loại vấn đề`}>{TICKET_CATEGORY[ticket.category]}</Row>
            <Row label={t`Mức ảnh hưởng`}>
              <span className={ticket.priority === 'HIGH' ? 'font-semibold text-danger' : ''}>
                {TICKET_IMPACT[ticket.priority].label}
              </span>
            </Row>
            <Row label={t`Gửi lúc`}>
              <span className="tabular-nums">{formatDateTime(ticket.createdAt)}</span>
            </Row>
            <Row label={t`Phụ trách`}>
              {ticket.assignedAdminId ? t`Hỗ trợ SmartCattle` : t`Chưa phân công`}
            </Row>
          </dl>
        </div>
      )}
    </div>
  );
};
