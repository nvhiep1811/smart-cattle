import { t } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { Check, CheckCheck, Hand, Send, Star, Wrench, type LucideIcon } from 'lucide-react';
import type { TicketDetail } from '@/api/tickets';
import { formatShortDateTime } from '@/utils/format';

interface Step {
  icon: LucideIcon;
  label: string;
  time?: string;
}

/**
 * The five-stage ticket lifecycle as seen by the farm owner:
 * sent → in progress → resolved → you confirm → closed.
 */
const stepsFor = (
  ticket: TicketDetail,
  memberLabel: string,
): { steps: Step[]; current: number } => {
  const accepted = ticket.closeReason === 'MEMBER_ACCEPTED';
  const autoCloseTime = ticket.autoCloseAt
    ? formatShortDateTime(ticket.autoCloseAt).split(' ')[1]
    : '';
  const steps: Step[] = [
    { icon: Send, label: t`Đã gửi yêu cầu`, time: formatShortDateTime(ticket.createdAt) },
    { icon: Wrench, label: t`Đang xử lý`, time: formatShortDateTime(ticket.acceptedAt) },
    { icon: Check, label: t`Đã giải quyết`, time: formatShortDateTime(ticket.resolvedAt) },
    {
      icon: Hand,
      label: ticket.closeReason === 'AUTO' ? t`Tự xác nhận` : t`${memberLabel} xác nhận`,
      time: ticket.autoCloseAt
        ? t`trước ${autoCloseTime}`
        : accepted
          ? formatShortDateTime(ticket.closedAt)
          : '',
    },
    {
      icon: ticket.status === 'CLOSED' ? CheckCheck : Star,
      label: t`Đã đóng`,
      time: formatShortDateTime(ticket.closedAt),
    },
  ];
  const current = { OPEN: 0, IN_PROGRESS: 1, RESOLVED: 3, CLOSED: 5 }[ticket.status];
  return { steps, current };
};

/**
 * Icon-over-label stepper; completed stages are outlined, the current one filled.
 * `memberLabel` names who confirms: "Bạn" in the farm portal, "Khách" on the admin desk.
 */
export const TicketStepper: React.FC<{ ticket: TicketDetail; memberLabel?: string }> = ({
  ticket,
  memberLabel,
}) => {
  const { t } = useLingui();
  const { steps, current } = stepsFor(ticket, memberLabel ?? t`Bạn`);
  return (
    <ol aria-label={t`Tiến trình yêu cầu`} className="m-0 grid list-none grid-cols-5 p-0">
      {steps.map((step, i) => {
        const done = i < current;
        const active = i === current;
        return (
          <li
            key={step.label}
            aria-current={active ? 'step' : undefined}
            className="relative flex min-w-0 flex-col items-center gap-1.5 text-center"
          >
            {i < steps.length - 1 && (
              <span
                aria-hidden
                className={`absolute left-[calc(50%+26px)] right-[calc(-50%+26px)] top-[17px] h-0.5 rounded-sm ${done ? 'bg-brand' : 'bg-line-strong'}`}
              />
            )}
            <span
              className={`flex h-9 w-9 items-center justify-center rounded-full border-2 ${
                active
                  ? 'border-brand bg-brand text-on-brand shadow-[0_0_0_4px_color-mix(in_srgb,var(--color-brand)_16%,transparent)]'
                  : done
                    ? 'border-brand bg-surface text-brand-ink'
                    : 'border-line-strong bg-surface text-ink-muted'
              }`}
            >
              <step.icon className="h-4 w-4" aria-hidden />
            </span>
            {/* On phones only the current stage keeps its label; the icons carry the rest. */}
            <span className={`${active ? 'flex' : 'hidden sm:flex'} w-full min-w-0 flex-col`}>
              <span
                className={`text-xs leading-4 sm:truncate ${active ? 'font-bold text-brand-ink' : done ? 'font-semibold text-ink' : 'font-medium text-ink-muted'}`}
              >
                {step.label}
              </span>
              <span className="min-h-3.5 text-[11px] leading-[14px] tabular-nums text-ink-muted">
                {step.time}
              </span>
            </span>
          </li>
        );
      })}
    </ol>
  );
};
