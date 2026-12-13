import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo } from 'react';
import { CheckCircle2, Lock, RotateCcw, Wrench } from 'lucide-react';
import type { TicketDetail, TicketEvent, TicketMessage } from '@/api/tickets';
import { formatDayLabel, formatTime } from '@/utils/format';
import { RatingStars } from './RatingStars';
import { buildTicketThread } from '@smartcattle/support-core';
import { TicketAttachments } from './TicketAttachments';

interface TimelineProps {
  ticket: TicketDetail;
  messages: TicketMessage[];
  /** Initials shown on the ticket creator's rail marker. */
  memberInitials: string;
  /** Wording for the viewer; the farm portal says "Bạn", the admin desk the customer's name. */
  memberLabel?: string;
  supportLabel?: string;
  /** Who reads the timeline; words the lifecycle marks for the member or for support. */
  audience?: 'member' | 'admin';
  /** A last, open-ended entry saying who the ticket is waiting on ("Chờ bạn phản hồi"). */
  tail?: { title: string; sub: string; tone: 'warning' | 'brand' };
  /**
   * Lifecycle steps from the audit log (admin desk). Without them the timeline shows only the latest
   * resolution and the close, read from the ticket itself.
   */
  events?: TicketEvent[];
}

type EventTone = 'brand' | 'muted' | 'warning';
type EventIcon = 'check' | 'lock' | 'wrench' | 'reopen';

type Entry =
  | { kind: 'origin'; at: string }
  | { kind: 'message'; at: string; message: TicketMessage; fromMember: boolean; result: boolean }
  | { kind: 'event'; at: string; tone: EventTone; icon: EventIcon; text: React.ReactNode };

const EVENT_ICONS: Record<EventIcon, React.ReactNode> = {
  check: <CheckCircle2 className="h-3.5 w-3.5" />,
  lock: <Lock className="h-3 w-3" />,
  wrench: <Wrench className="h-3 w-3" />,
  reopen: <RotateCcw className="h-3 w-3" />,
};

const EVENT_TONES: Record<EventTone, { dot: string; text: string }> = {
  brand: { dot: 'bg-brand text-on-brand', text: 'text-brand-ink' },
  muted: { dot: 'bg-surface-sunken text-ink-muted', text: 'text-ink-muted' },
  warning: {
    dot: 'bg-[color-mix(in_srgb,var(--color-warning)_14%,var(--color-surface))] text-warning',
    text: 'text-warning',
  },
};

// Entries at the same instant keep a reading order: the request, then a step, then the message it
// came with (a "Chưa ổn" step and its reason are written together).
const RANK: Record<Entry['kind'], number> = { origin: 0, event: 1, message: 2 };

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
  memberLabel: memberLabelProp,
  supportLabel: supportLabelProp,
  audience = 'member',
  tail,
  events,
}) => {
  const { t } = useLingui();
  const memberLabel = memberLabelProp ?? t`Bạn`;
  const supportLabel = supportLabelProp ?? t`Hỗ trợ SmartCattle`;
  const { openingFiles, replies } = useMemo(
    () => buildTicketThread(ticket.attachments, messages),
    [ticket.attachments, messages],
  );
  const entries = useMemo(() => {
    const closeText = (): React.ReactNode =>
      ticket.closeReason === 'MEMBER_ACCEPTED' ? (
        <>
          {memberLabel} <Trans>xác nhận đã ổn</Trans>{' '}
          {ticket.rating ? <RatingStars value={ticket.rating} /> : null}
          <Trans>, yêu cầu đã đóng</Trans>
        </>
      ) : ticket.closeReason === 'AUTO' ? (
        t`Không có xác nhận sau 72 giờ, yêu cầu tự đóng`
      ) : audience === 'admin' ? (
        t`Bạn đã đóng yêu cầu`
      ) : (
        t`Hỗ trợ đã đóng yêu cầu`
      );
    const support = audience === 'admin' ? t`Bạn` : t`Hỗ trợ`;
    const waiting = audience === 'admin' ? t`chờ khách xác nhận` : t`chờ bạn xác nhận`;
    const resolvedAt = ticket.resolvedAt ?? (ticket.status === 'CLOSED' ? ticket.closedAt : null);
    const resultId =
      resolvedAt &&
      [...replies]
        .reverse()
        .find((m) => m.senderUserId !== ticket.createdBy && m.createdAt <= resolvedAt)?.id;
    const list: Entry[] = [
      { kind: 'origin', at: ticket.createdAt },
      ...replies.map((m): Entry => ({
        kind: 'message',
        at: m.createdAt,
        message: m,
        fromMember: m.senderUserId === ticket.createdBy,
        result: m.id === resultId,
      })),
    ];
    if (events) {
      events.forEach((e, i) => {
        const last = i === events.length - 1;
        const step = (tone: EventTone, icon: EventIcon, text: React.ReactNode) =>
          list.push({ kind: 'event', at: e.at, tone, icon, text });
        switch (e.type) {
          case 'ACCEPTED':
            step('muted', 'wrench', t`${support} đã nhận xử lý`);
            break;
          case 'RESOLVED':
            step(
              'brand',
              'check',
              last && ticket.status === 'RESOLVED'
                ? t`Đã giải quyết, ${waiting}`
                : t`Đã giải quyết`,
            );
            break;
          case 'REOPENED':
            step(
              'warning',
              'reopen',
              e.actorRole === 'MEMBER'
                ? t`${memberLabel} báo chưa ổn, yêu cầu mở lại`
                : t`${support} đã mở lại xử lý`,
            );
            break;
          default:
            step('muted', 'lock', closeText());
        }
      });
    } else {
      if (ticket.resolvedAt) {
        list.push({
          kind: 'event',
          at: ticket.resolvedAt,
          tone: 'brand',
          icon: 'check',
          text: ticket.status === 'RESOLVED' ? t`Đã giải quyết, ${waiting}` : t`Đã giải quyết`,
        });
      }
      if (ticket.status === 'CLOSED' && ticket.closedAt) {
        list.push({
          kind: 'event',
          at: ticket.closedAt,
          tone: 'muted',
          icon: 'lock',
          text: closeText(),
        });
      }
    }
    list.sort((a, b) => Date.parse(a.at) - Date.parse(b.at) || RANK[a.kind] - RANK[b.kind]);
    // Day dividers: a label wherever the calendar day changes.
    return list.map((entry, i) => {
      const day = formatDayLabel(entry.at);
      return { entry, day, newDay: i === 0 || day !== formatDayLabel(list[i - 1].at) };
    });
  }, [ticket, replies, memberLabel, audience, events, t]);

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
                  className={`relative z-[1] mx-auto flex h-[22px] w-[22px] items-center justify-center rounded-full shadow-[0_0_0_4px_var(--color-surface)] ${EVENT_TONES[entry.tone].dot}`}
                >
                  {EVENT_ICONS[entry.icon]}
                </span>
                <span
                  className={`flex items-baseline gap-2 text-[13px] font-semibold ${EVENT_TONES[entry.tone].text}`}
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
              {fromMember ? t`Người gửi` : t`Hỗ trợ`}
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
                <Trans>Yêu cầu ban đầu</Trans>
              </span>
              <p className="m-0 whitespace-pre-wrap text-sm leading-[21px] text-ink">
                {ticket.content}
              </p>
            </div>
          );
        } else if (entry.message.kind === 'REOPEN_REASON') {
          body = (
            <div className="flex flex-col gap-2 rounded-[10px] border border-[color-mix(in_srgb,var(--color-warning)_35%,transparent)] bg-[color-mix(in_srgb,var(--color-warning)_7%,var(--color-surface))] px-3 py-2.5">
              <span className="inline-flex items-center gap-1.5 text-[13px] font-extrabold text-warning">
                <RotateCcw className="h-[15px] w-[15px]" aria-hidden />

                <Trans>Lý do chưa ổn</Trans>
              </span>
              <p className="m-0 whitespace-pre-wrap text-sm leading-[21px] text-ink">
                {entry.message.content}
              </p>
            </div>
          );
        } else if (entry.result) {
          body = (
            <div className="flex flex-col gap-2 rounded-[10px] border border-brand/35 bg-brand-soft/60 px-3 py-2.5">
              <span className="inline-flex items-center gap-1.5 text-[13px] font-extrabold text-brand-ink">
                <CheckCircle2 className="h-[15px] w-[15px]" aria-hidden />

                <Trans>Kết quả xử lý</Trans>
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
                <TicketAttachments
                  farmId={audience === 'member' ? ticket.farmId : undefined}
                  items={entry.kind === 'origin' ? openingFiles : entry.message.attachments}
                />
              </div>
            </li>
          </React.Fragment>
        );
      })}
      {tail && (
        <li className="relative grid grid-cols-[28px_minmax(0,1fr)] items-start gap-3">
          <span
            aria-hidden
            className={`relative z-[1] mx-auto mt-0.5 h-[18px] w-[18px] rounded-full border-[3.5px] bg-surface shadow-[0_0_0_4px_var(--color-surface)] ${
              tail.tone === 'warning' ? 'border-[#f97316]' : 'border-brand'
            }`}
          />
          <span className="flex flex-col gap-0.5">
            <strong
              className={`text-[13px] font-bold ${tail.tone === 'warning' ? 'text-warning' : 'text-brand-ink'}`}
            >
              {tail.title}
            </strong>
            <span className="text-[13px] text-ink-muted">{tail.sub}</span>
          </span>
        </li>
      )}
    </ol>
  );
};
