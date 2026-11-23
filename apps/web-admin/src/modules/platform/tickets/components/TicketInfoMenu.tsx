import { useLingui, Trans } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import { Copy, EllipsisVertical } from 'lucide-react';
import type { PlatformFarm } from '@/api/admin/farms';
import type { TicketDetail } from '@/api/admin/tickets';
import { FarmStatusBadge } from '@/components/domain/FarmStatusBadge';
import { MEMBER_ROLE, ticketCode } from '@/components/domain/ticketLabels';
import { formatDateTime } from '@/utils/format';

const Row = ({ label, children }: { label: string; children: React.ReactNode }) => (
  <div className="flex justify-between gap-3 border-b border-dashed border-line py-2 last:border-0">
    <dt className="shrink-0 text-xs text-ink-muted">{label}</dt>
    <dd className="m-0 min-w-0 text-right text-[13px] text-ink">{children}</dd>
  </div>
);

const Heading = ({ children }: { children: React.ReactNode }) => (
  <span className="text-[11px] font-bold uppercase tracking-[0.06em] text-ink-muted">
    {children}
  </span>
);

/** "⋮" in the exchange header: the farm and the sender behind the ticket. */
export const TicketInfoMenu: React.FC<{ ticket: TicketDetail; farm?: PlatformFarm }> = ({
  ticket,
  farm,
}) => {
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
        aria-label={t`Thông tin trại và người gửi`}
        aria-expanded={open}
        onClick={() => setOpen((v) => !v)}
        className="flex h-8 w-8 items-center justify-center rounded-lg border border-line bg-surface text-ink hover:bg-surface-sunken cursor-pointer"
      >
        <EllipsisVertical className="h-[18px] w-[18px]" aria-hidden />
      </button>
      {open && (
        <div className="absolute right-0 top-[calc(100%+6px)] z-20 flex w-[320px] flex-col gap-3 rounded-xl border border-line bg-surface p-4 shadow-[0_12px_32px_-8px_rgba(17,24,39,0.22)]">
          <div>
            <Heading>
              <Trans>Trang trại</Trans>
            </Heading>
            <dl className="m-0 mt-1">
              <Row label={t`Tên`}>{farm?.name ?? '—'}</Row>
              <Row label={t`Tỉnh`}>{farm?.provinceName ?? '—'}</Row>
              {farm?.address && <Row label={t`Địa chỉ`}>{farm.address}</Row>}
              {farm && (
                <Row label={t`Trạng thái`}>
                  <FarmStatusBadge status={farm.status} />
                </Row>
              )}
            </dl>
          </div>
          <div>
            <Heading>
              <Trans>Người gửi</Trans>
            </Heading>
            <dl className="m-0 mt-1">
              <Row label={t`Họ tên`}>{ticket.createdByName}</Row>
              <Row label={t`Vai trò`}>
                {ticket.createdByRole ? MEMBER_ROLE[ticket.createdByRole] : t`Không còn trong trại`}
              </Row>
              <Row label={t`Mã đơn`}>
                <span className="font-mono font-bold">{code}</span>
                <button
                  type="button"
                  aria-label={t`Sao chép mã đơn`}
                  onClick={() =>
                    void navigator.clipboard?.writeText(code).then(() => setCopied(true))
                  }
                  className="ml-1.5 align-[-2px] text-brand-ink cursor-pointer"
                >
                  <Copy className="h-3.5 w-3.5" aria-hidden />
                </button>
                {copied && (
                  <span className="sr-only">
                    <Trans>Đã sao chép</Trans>
                  </span>
                )}
              </Row>
              <Row label={t`Gửi lúc`}>
                <span className="tabular-nums">{formatDateTime(ticket.createdAt)}</span>
              </Row>
              {ticket.reopenCount > 0 && (
                <Row label={t`Mở lại`}>
                  <span className="tabular-nums">
                    {ticket.reopenCount} <Trans>lần</Trans>
                  </span>
                </Row>
              )}
            </dl>
          </div>
        </div>
      )}
    </div>
  );
};
