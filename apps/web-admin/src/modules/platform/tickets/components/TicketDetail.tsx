import { useReadNoticeSubject } from '@/hooks/queries/admin/usePlatformNotices';
import { subjectToRead } from '@/layouts/platform/noticeLinks';
import { useLingui, Trans } from '@lingui/react/macro';
import { t as tr } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { ChevronLeft, Lock } from 'lucide-react';
import type { TicketCategory, TicketDetail as Ticket, TicketPriority } from '@/api/admin/tickets';
import { ChatComposer } from '@/components/domain/ChatComposer';
import { TicketStepper } from '@/components/domain/TicketStepper';
import { TicketStripe } from '@/components/domain/TicketStripe';
import { TicketTimeline } from '@/components/domain/TicketTimeline';
import {
  initialsOf,
  MEMBER_ROLE,
  TICKET_CATEGORY,
  TICKET_IMPACT,
  TICKET_STATUS,
  ticketCode,
} from '@/components/domain/ticketLabels';
import { QueryState } from '@/components/ui/QueryState';
import { Select } from '@/components/ui/Select';
import { useFarm } from '@/hooks/queries/admin/useFarms';
import {
  useTicket,
  useTicketActions,
  useTicketEvents,
  useTicketMessages,
} from '@/hooks/queries/admin/useSupportTickets';
import { useNow } from '@/hooks/useNow';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { formatDateTime, formatDuration } from '@/utils/format';
import { actionErrorText } from '../errors';
import { TicketActionBanner } from './TicketActionBanner';
import { TicketInfoMenu } from './TicketInfoMenu';

/** The status as the desk names it: a resolved ticket is waiting for the customer. */
const deskStatus = (status: Ticket['status']) =>
  status === 'RESOLVED'
    ? tr`Chờ xác nhận`
    : status === 'OPEN'
      ? tr`Mới`
      : TICKET_STATUS[status].label;

/** "Loại  Kỹ thuật ▾": a classification the admin can change while the ticket is open. */
function ClassChip<T extends string>({
  label,
  value,
  options,
  disabled,
  danger,
  onChange,
}: {
  label: string;
  value: T;
  options: Record<T, string>;
  disabled: boolean;
  /** Option shown in the danger colour (impact "Không dùng được"). */
  danger?: T;
  onChange: (next: T) => void;
}) {
  return (
    <Select
      aria-label={label}
      size="sm"
      prefix={label}
      value={value}
      disabled={disabled}
      onChange={onChange}
      options={(Object.keys(options) as T[]).map((key) => ({
        value: key,
        label: options[key],
        tone: key === danger ? ('danger' as const) : undefined,
      }))}
    />
  );
}

const impactLabels = () =>
  Object.fromEntries(Object.entries(TICKET_IMPACT).map(([k, v]) => [k, v.label])) as Record<
    TicketPriority,
    string
  >;

/** Who the ticket is waiting on, closing the exchange as an open-ended entry. */
const tailFor = (ticket: Ticket, now: number) => {
  if (ticket.status === 'OPEN') {
    return {
      tone: 'warning' as const,
      title: tr`Chưa có phản hồi`,
      sub: tr`Khách đang chờ bộ phận hỗ trợ tiếp nhận.`,
    };
  }
  if (
    ticket.status === 'IN_PROGRESS' &&
    ticket.lastMessageBy === 'MEMBER' &&
    ticket.lastMessageAt
  ) {
    const waited = formatDuration(now - new Date(ticket.lastMessageAt).getTime());
    return {
      tone: 'warning' as const,
      title: tr`Chờ bạn phản hồi`,
      sub: tr`Đã chờ ${waited}. Khách nhận thông báo ngay khi bạn gửi.`,
    };
  }
  if (ticket.status === 'RESOLVED') {
    return {
      tone: 'brand' as const,
      title: tr`Chờ khách xác nhận`,
      sub: tr`Khách chỉ nhắn lại được sau khi chọn “Chưa ổn”.`,
    };
  }
  return undefined;
};

/**
 * One ticket on the Super Admin desk: header, stepper and action banner stay put; only the exchange
 * scrolls (pinned to the newest entry), with the reply box under it. The farm and sender sit in the
 * "⋮" menu of the exchange header.
 */
export const TicketDetail: React.FC<{ id: string }> = ({ id }) => {
  const { t: tr } = useLingui();
  const { user } = usePlatformSession();
  const { search, pathname } = useLocation();
  const ticket = useTicket(id);
  const farm = useFarm(ticket.data?.farmId);
  const thread = useTicketMessages(id);
  useReadNoticeSubject(ticket.isSuccess && thread.isSuccess ? subjectToRead(pathname) : null);
  const events = useTicketEvents(id, ticket.data?.version);
  const actions = useTicketActions(id);
  const now = useNow(60_000);
  const [resolveOnSend, setResolveOnSend] = useState(false);
  const [taking, setTaking] = useState(false);
  const [takeError, setTakeError] = useState<unknown>(null);

  const take = async () => {
    setTaking(true);
    setTakeError(null);
    try {
      await actions.take(user?.id);
    } catch (e) {
      setTakeError(e);
    } finally {
      setTaking(false);
    }
  };

  return (
    <QueryState
      isLoading={ticket.isLoading}
      error={ticket.error}
      onRetry={() => void ticket.refetch()}
    >
      {ticket.data &&
        (() => {
          const t = ticket.data;
          const closed = t.status === 'CLOSED';
          const error =
            takeError ?? actions.status.error ?? actions.assign.error ?? actions.classify.error;
          const reclassify = (next: { category?: TicketCategory; priority?: TicketPriority }) =>
            actions.classify.mutate({
              category: next.category ?? t.category,
              priority: next.priority ?? t.priority,
              version: t.version,
            });
          return (
            <section
              aria-label={tr`Chi tiết đơn hỗ trợ`}
              className="flex h-full min-w-0 min-h-0 flex-1 flex-col overflow-hidden bg-surface"
            >
              <div className="flex shrink-0 flex-col gap-1 px-6 pb-3 pt-4">
                <Link
                  to={{ pathname: '/tickets', search }}
                  className="mb-1 inline-flex items-center gap-1 text-xs font-semibold text-ink-muted no-underline lg:hidden"
                >
                  <ChevronLeft className="h-4 w-4" aria-hidden />

                  <Trans>Danh sách đơn</Trans>
                </Link>
                <div className="flex items-start justify-between gap-4">
                  <h2 className="m-0 text-lg font-extrabold leading-[26px] tracking-[-0.01em] text-ink">
                    {t.title}
                  </h2>
                  <span className="mt-1 flex shrink-0 items-center gap-2.5 text-xs uppercase tracking-[0.04em]">
                    <span className="hidden text-ink-muted sm:inline">
                      <Trans>Mã</Trans>{' '}
                      <span className="font-mono font-bold text-ink">{ticketCode(t.id)}</span>
                    </span>
                    <span aria-hidden className="hidden h-3.5 w-px bg-line-strong sm:block" />
                    <span
                      className={`font-extrabold ${closed ? 'text-ink-muted' : 'text-brand-ink'}`}
                    >
                      {deskStatus(t.status)}
                    </span>
                  </span>
                </div>
                <span className="text-[13px] text-ink-muted">
                  <strong className="font-semibold text-brand-ink">
                    {farm.data?.name ?? tr`Trang trại`}
                  </strong>{' '}
                  · <span className="font-semibold text-ink">{t.createdByName}</span>
                  {t.createdByRole ? ` (${MEMBER_ROLE[t.createdByRole]})` : ''} <Trans>· gửi</Trans>{' '}
                  <span className="tabular-nums">{formatDateTime(t.createdAt)}</span>
                </span>
                <div className="mt-2 flex flex-wrap gap-2">
                  <ClassChip
                    label={tr`Loại`}
                    value={t.category}
                    options={TICKET_CATEGORY}
                    disabled={closed || actions.classify.isPending}
                    onChange={(category) => reclassify({ category })}
                  />
                  <ClassChip
                    label={tr`Ảnh hưởng`}
                    value={t.priority}
                    options={impactLabels()}
                    danger="HIGH"
                    disabled={closed || actions.classify.isPending}
                    onChange={(priority) => reclassify({ priority })}
                  />
                </div>
              </div>

              <div className="shrink-0 px-6 pb-3.5 pt-1">
                <TicketStepper ticket={t} memberLabel={tr`Khách`} />
              </div>

              <div className="shrink-0">
                <TicketActionBanner
                  ticket={t}
                  now={now}
                  pending={taking || actions.status.isPending}
                  onTake={() => void take()}
                  onReopen={() => actions.status.mutate({ to: 'IN_PROGRESS', version: t.version })}
                  onClose={() => actions.status.mutate({ to: 'CLOSED', version: t.version })}
                />
                <TicketStripe />
                {error != null && (
                  <p role="alert" className="m-0 px-6 pt-2 text-xs font-semibold text-danger">
                    {actionErrorText(error)}
                  </p>
                )}
              </div>

              <div className="flex min-h-0 flex-1 flex-col">
                <div className="relative z-10 flex shrink-0 items-center justify-between gap-3 border-b border-line py-2 pl-6 pr-3">
                  <h3 className="m-0 text-[15px] font-bold text-ink">
                    <Trans>Trao đổi và cập nhật</Trans>
                  </h3>
                  <span className="flex items-center gap-3">
                    {thread.hasPreviousPage ? (
                      <button
                        type="button"
                        onClick={() => void thread.fetchPreviousPage()}
                        disabled={thread.isFetchingPreviousPage}
                        className="text-xs font-semibold text-brand-ink cursor-pointer hover:underline disabled:text-ink-muted"
                      >
                        {thread.isFetchingPreviousPage ? tr`Đang tải…` : tr`Xem tin cũ hơn`}
                      </button>
                    ) : (
                      <span className="hidden text-xs text-ink-muted sm:inline">
                        <Trans>Cuộn lên để xem tin cũ</Trans>
                      </span>
                    )}
                    <TicketInfoMenu ticket={t} farm={farm.data} />
                  </span>
                </div>
                {/* column-reverse keeps the scroll pinned to the newest entry; mb-auto lifts a short
                    thread to the top instead of leaving it at the bottom under empty space */}
                <div className="flex min-h-0 flex-1 flex-col-reverse overflow-y-auto">
                  <div className="mb-auto px-6 py-5">
                    {/* Without the steps (still loading or failed) the timeline falls back to the
                        latest resolution and close read from the ticket. */}
                    <QueryState
                      isLoading={thread.isLoading || events.isLoading}
                      error={thread.error}
                      onRetry={() => void thread.refetch()}
                    >
                      <TicketTimeline
                        ticket={t}
                        messages={thread.messages}
                        memberInitials={initialsOf(t.createdByName)}
                        memberLabel={t.createdByName}
                        supportLabel={tr`Bạn`}
                        audience="admin"
                        tail={tailFor(t, now)}
                        events={events.data}
                      />
                    </QueryState>
                  </div>
                </div>
                <div className="shrink-0 bg-surface px-6 pb-4 pt-2">
                  {closed ? (
                    <div className="flex items-center gap-2 rounded-lg bg-surface-sunken px-3 py-2.5 text-xs text-ink-muted">
                      <Lock className="h-3.5 w-3.5" aria-hidden />

                      <Trans>
                        Yêu cầu đã đóng, chỉ để xem lại. Nếu vấn đề quay lại, khách sẽ tạo yêu cầu
                        tiếp theo.
                      </Trans>
                    </div>
                  ) : t.status === 'OPEN' ? (
                    <ChatComposer
                      scope={{ admin: true, ticketId: id }}
                      variant="card"
                      recipient={tr`khách`}
                      hint={tr`Gửi tin đầu tiên cũng nhận xử lý yêu cầu`}
                      onSend={async (payload) => {
                        await actions.reply.mutateAsync(payload);
                        await take();
                      }}
                    />
                  ) : t.status === 'IN_PROGRESS' ? (
                    <ChatComposer
                      scope={{ admin: true, ticketId: id }}
                      variant="card"
                      recipient={tr`khách`}
                      option={{
                        label: tr`Đánh dấu đã giải quyết khi gửi`,
                        checked: resolveOnSend,
                        onChange: setResolveOnSend,
                      }}
                      onSend={async (payload) => {
                        setTakeError(null);
                        await actions.reply.mutateAsync(payload);
                        if (resolveOnSend) {
                          await actions.resolveAfterReply().catch(setTakeError);
                          setResolveOnSend(false);
                        }
                      }}
                    />
                  ) : (
                    <ChatComposer
                      scope={{ admin: true, ticketId: id }}
                      variant="card"
                      recipient={tr`khách`}
                      placeholder={tr`Nhập tin nhắn`}
                      hint={tr`Khách vẫn nhận thông báo khi bạn gửi thêm`}
                      onSend={(content) => actions.reply.mutateAsync(content)}
                    />
                  )}
                </div>
              </div>
            </section>
          );
        })()}
    </QueryState>
  );
};
