import React, { useMemo } from 'react';
import { CheckCircle2, Lock, Star } from 'lucide-react';
import type { TicketDetail, TicketMessage } from '@/api/tickets';
import { formatDayLabel, formatTime } from '@/utils/format';

interface TimelineProps {
  ticket: TicketDetail;
  messages: TicketMessage[];
  /** Initials shown on the ticket creator's rail marker. */
  memberInitials: string;
  /** Wording for the viewer; the farm portal says "Bạn", the admin desk the customer's name. */
  memberLabel?: string;
  supportLabel?: string;
}

type Entry =
  | { kind: 'origin'; at: string }
  | { kind: 'message'; at: string; message: TicketMessage; fromMember: boolean; result: boolean }
  | {
      kind: 'event';
      at: string;
      tone: 'brand' | 'muted';
      icon: 'check' | 'lock';
      text: React.ReactNode;
    };

const Stars = ({ value }: { value: number }) => (
  <span aria-label={`${value}/5 sao`} className="inline-flex gap-px align-[-2px]">
    {[1, 2, 3, 4, 5].map((n) => (
      <Star
        key={n}
        className={`h-3 w-3 ${n <= value ? 'fill-amber-400 text-amber-400' : 'text-line-strong'}`}
        aria-hidden
      />
    ))}
  </span>
);

const Marker = ({ initials, support }: { initials: string; support: boolean }) => (
  <span
    aria-hidden
    className={`relative z-[1] flex h-7 w-7 items-center justify-center rounded-full text-[10px] font-bold ${
      support ? 'bg-brand text-on-brand' : 'bg-brand-soft text-brand-ink'
    }`}
  >
    {initials}
  </span>
);

/**
 * Vertical activity timeline (oldest first): the original request, replies and lifecycle marks share one
 * rail. The last support reply before resolution is framed as the "Kết quả xử lý".
 */
export const TicketTimeline: React.FC<TimelineProps> = ({
  ticket,
  messages,
  memberInitials,
  memberLabel = 'Bạn',
  supportLabel = 'Hỗ trợ SmartCattle',
}) => {
  const entries = useMemo(() => {
    const resolvedAt = ticket.resolvedAt ?? (ticket.status === 'CLOSED' ? ticket.closedAt : null);
    const resultId =
      resolvedAt &&
      [...messages]
        .reverse()
        .find((m) => m.senderUserId !== ticket.createdBy && m.createdAt <= resolvedAt)?.id;
    const list: Entry[] = [
      { kind: 'origin', at: ticket.createdAt },
      ...messages.map((m): Entry => ({
        kind: 'message',
        at: m.createdAt,
        message: m,
        fromMember: m.senderUserId === ticket.createdBy,
        result: m.id === resultId,
      })),
    ];
    if (ticket.resolvedAt) {
      list.push({
        kind: 'event',
        at: ticket.resolvedAt,
        tone: 'brand',
        icon: 'check',
        text: ticket.status === 'RESOLVED' ? 'Đã giải quyết, chờ bạn xác nhận' : 'Đã giải quyết',
      });
    }
    if (ticket.status === 'CLOSED' && ticket.closedAt) {
      list.push({
        kind: 'event',
        at: ticket.closedAt,
        tone: 'muted',
        icon: 'lock',
        text:
          ticket.closeReason === 'MEMBER_ACCEPTED' ? (
            <>
              {memberLabel} xác nhận đã ổn {ticket.rating ? <Stars value={ticket.rating} /> : null},
              yêu cầu đã đóng
            </>
          ) : ticket.closeReason === 'AUTO' ? (
            'Không có xác nhận sau 72 giờ, yêu cầu tự đóng'
          ) : (
            'Hỗ trợ đã đóng yêu cầu'
          ),
      });
    }
    list.sort((a, b) => a.at.localeCompare(b.at));
    // Day dividers: a label wherever the calendar day changes.
    return list.map((entry, i) => {
      const day = formatDayLabel(entry.at);
      return { entry, day, newDay: i === 0 || day !== formatDayLabel(list[i - 1].at) };
    });
  }, [ticket, messages, memberLabel]);

  return (
    <ol className="relative m-0 flex list-none flex-col gap-4 p-0">
      <span aria-hidden className="absolute bottom-3 left-[13.5px] top-3 w-px bg-line-strong" />
      {entries.map(({ entry, day, newDay }, i) => {
        const divider = newDay ? (
          <li key={`day-${i}`} className="relative grid grid-cols-[28px_minmax(0,1fr)] gap-3">
            <span />
            <span className="text-[11px] font-bold uppercase tracking-[0.06em] text-ink-muted">
              {day}
            </span>
          </li>
        ) : null;

        if (entry.kind === 'event') {
          return (
            <React.Fragment key={`event-${i}`}>
              {divider}
              <li className="relative grid grid-cols-[28px_minmax(0,1fr)] items-center gap-3">
                <span
                  aria-hidden
                  className={`relative z-[1] mx-auto flex h-[22px] w-[22px] items-center justify-center rounded-full shadow-[0_0_0_4px_var(--color-surface)] ${
                    entry.tone === 'brand'
                      ? 'bg-brand text-on-brand'
                      : 'bg-surface-sunken text-ink-muted'
                  }`}
                >
                  {entry.icon === 'check' ? (
                    <CheckCircle2 className="h-3.5 w-3.5" />
                  ) : (
                    <Lock className="h-3 w-3" />
                  )}
                </span>
                <span
                  className={`flex items-baseline gap-2 text-[13px] font-semibold ${entry.tone === 'brand' ? 'text-brand-ink' : 'text-ink-muted'}`}
                >
                  <span className="min-w-0">{entry.text}</span>
                  <span className="ml-auto shrink-0 text-xs font-normal tabular-nums text-ink-muted">
                    {formatTime(entry.at)}
                  </span>
                </span>
              </li>
            </React.Fragment>
          );
        }

        const fromMember = entry.kind === 'origin' || entry.fromMember;
        const header = (
          <span className="flex flex-wrap items-baseline gap-x-2 gap-y-1">
            <strong className="text-[13px] font-bold text-ink">
              {fromMember ? memberLabel : supportLabel}
            </strong>
            <span
              className={`rounded px-1.5 text-[11px] font-semibold leading-[18px] ${
                fromMember ? 'bg-surface-sunken text-ink-muted' : 'bg-brand-soft text-brand-ink'
              }`}
            >
              {fromMember ? 'Người gửi' : 'Hỗ trợ'}
            </span>
            <span className="ml-auto text-xs tabular-nums text-ink-muted">
              {formatTime(entry.at)}
            </span>
          </span>
        );

        let body: React.ReactNode;
        if (entry.kind === 'origin') {
          body = (
            <div className="flex flex-col gap-2 rounded-[10px] border border-line bg-surface-sunken px-3 py-2.5">
              <span className="text-[11px] font-bold uppercase tracking-[0.06em] text-ink-muted">
                Yêu cầu ban đầu
              </span>
              <p className="m-0 whitespace-pre-wrap text-sm leading-[21px] text-ink">
                {ticket.content}
              </p>
            </div>
          );
        } else if (entry.result) {
          body = (
            <div className="flex flex-col gap-2 rounded-[10px] border border-brand/35 bg-brand-soft/60 px-3 py-2.5">
              <span className="inline-flex items-center gap-1.5 text-[13px] font-extrabold text-brand-ink">
                <CheckCircle2 className="h-[15px] w-[15px]" aria-hidden />
                Kết quả xử lý
              </span>
              <p className="m-0 whitespace-pre-wrap text-sm leading-[21px] text-ink">
                {entry.message.content}
              </p>
            </div>
          );
        } else {
          body = (
            <p className="m-0 whitespace-pre-wrap text-sm leading-[21px] text-ink">
              {entry.message.content}
            </p>
          );
        }

        return (
          <React.Fragment key={entry.kind === 'origin' ? 'origin' : entry.message.id}>
            {divider}
            <li className="relative grid grid-cols-[28px_minmax(0,1fr)] items-start gap-3">
              <Marker initials={fromMember ? memberInitials : 'SC'} support={!fromMember} />
              <div className="flex min-w-0 flex-col gap-2 pt-1">
                {header}
                {body}
              </div>
            </li>
          </React.Fragment>
        );
      })}
    </ol>
  );
};
