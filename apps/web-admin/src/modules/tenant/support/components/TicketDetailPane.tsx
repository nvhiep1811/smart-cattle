import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { ChevronLeft, Info, Lock } from 'lucide-react';
import { ChatComposer } from '@/components/domain/ChatComposer';
import { TicketStepper } from '@/components/domain/TicketStepper';
import { TicketTimeline } from '@/components/domain/TicketTimeline';
import {
  TICKET_CATEGORY,
  TICKET_IMPACT,
  TICKET_STATUS,
  ticketCode,
} from '@/components/domain/ticketLabels';
import { QueryState } from '@/components/ui/QueryState';
import { useAuth } from '@/hooks/useAuth';
import {
  useMyTicket,
  useMyTicketActions,
  useMyTicketMessages,
} from '@/hooks/queries/tenant/useSupportTickets';
import { formatDateTime } from '@/utils/format';
import { RateTicketDialog } from './RateTicketDialog';
import { ReopenReasonForm } from './ReopenReasonForm';
import { TicketActionBar } from './TicketActionBar';
import { TicketInfoMenu } from './TicketInfoMenu';

/** Diagonal brand stripe under the action bar (the "shipping label" edge of the design). */
const Stripe = () => (
  <div
    aria-hidden
    className="h-[3px] shrink-0"
    style={{
      backgroundImage:
        'repeating-linear-gradient(45deg, var(--color-brand) 0 16px, transparent 16px 24px, color-mix(in srgb, var(--color-brand) 45%, var(--color-surface)) 24px 40px, transparent 40px 48px)',
      backgroundSize: '68px 3px',
    }}
  />
);

const Note = ({ icon, children }: { icon: React.ReactNode; children: React.ReactNode }) => (
  <div className="flex items-center gap-2 rounded-lg bg-surface-sunken px-3 py-2.5 text-xs text-ink-muted">
    {icon}
    <span>{children}</span>
  </div>
);

const initialsOf = (name: string) =>
  name
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((w) => w[0])
    .join('')
    .toUpperCase() || 'B';

/**
 * One ticket: fixed header, stepper and action bar; only the exchange scrolls (pinned to the newest entry),
 * with the reply box or the "Chưa ổn" reason form fixed at its bottom.
 */
export const TicketDetailPane: React.FC<{ ticketId: string }> = ({ ticketId }) => {
  const { user } = useAuth();
  const ticket = useMyTicket(ticketId);
  const thread = useMyTicketMessages(ticketId);
  const actions = useMyTicketActions(ticketId);
  const [reopening, setReopening] = useState(false);
  const [rating, setRating] = useState(false);

  return (
    <QueryState
      isLoading={ticket.isLoading}
      error={ticket.error}
      onRetry={() => void ticket.refetch()}
    >
      {ticket.data &&
        (() => {
          const t = ticket.data;
          const status = TICKET_STATUS[t.status];
          const showReopen = t.status === 'RESOLVED' && reopening;
          return (
            <section
              aria-label="Chi tiết yêu cầu"
              className="flex h-full min-h-0 flex-col overflow-hidden bg-surface"
            >
              <div className="flex shrink-0 items-start justify-between gap-4 px-6 pb-3 pt-3.5">
                <div className="flex min-w-0 flex-col gap-0.5">
                  <Link
                    to="/app/support"
                    className="mb-1 inline-flex items-center gap-1 text-xs font-semibold text-ink-muted no-underline lg:hidden"
                  >
                    <ChevronLeft className="h-4 w-4" aria-hidden />
                    Danh sách yêu cầu
                  </Link>
                  <h2 className="m-0 text-lg font-extrabold leading-[26px] tracking-[-0.01em] text-ink">
                    {t.title}
                  </h2>
                  <span className="text-xs text-ink-muted">
                    {TICKET_CATEGORY[t.category]} · {TICKET_IMPACT[t.priority].label} · gửi{' '}
                    <span className="tabular-nums">{formatDateTime(t.createdAt)}</span>
                  </span>
                </div>
                <span className="mt-1 flex shrink-0 items-center gap-2.5 text-xs uppercase tracking-[0.04em]">
                  <span className="hidden text-ink-muted sm:inline">
                    Mã <span className="font-mono font-bold text-ink">{ticketCode(t.id)}</span>
                  </span>
                  <span aria-hidden className="hidden h-3.5 w-px bg-line-strong sm:block" />
                  <span
                    className={`font-extrabold ${t.status === 'CLOSED' ? 'text-ink-muted' : 'text-brand-ink'}`}
                  >
                    {t.status === 'RESOLVED' ? 'Chờ bạn xác nhận' : status.label}
                  </span>
                </span>
              </div>

              <div className="shrink-0 px-6 pb-3.5 pt-1">
                <TicketStepper ticket={t} />
              </div>

              <div className="shrink-0">
                <TicketActionBar
                  ticket={t}
                  reopening={reopening}
                  onAccept={() => setRating(true)}
                  onNotOk={() => setReopening(true)}
                  onCancelReopen={() => setReopening(false)}
                />
                <Stripe />
              </div>

              <div className="flex min-h-0 flex-1 flex-col">
                <div className="relative z-10 flex shrink-0 items-center justify-between gap-3 border-b border-line py-2 pl-6 pr-3">
                  <h3 className="m-0 text-[15px] font-bold text-ink">Trao đổi và cập nhật</h3>
                  <span className="flex items-center gap-3">
                    <span className="hidden text-xs text-ink-muted sm:inline">
                      Cuộn lên để xem tin cũ
                    </span>
                    <TicketInfoMenu ticket={t} />
                  </span>
                </div>
                {/* column-reverse keeps the scroll pinned to the newest entry; mb-auto lifts a short
                    thread to the top instead of leaving it at the bottom under empty space */}
                <div className="flex min-h-0 flex-1 flex-col-reverse overflow-y-auto">
                  <div className="mb-auto px-6 py-5">
                    <TicketTimeline
                      ticket={t}
                      messages={thread.messages}
                      memberInitials={initialsOf(user?.fullName ?? '')}
                    />
                  </div>
                </div>
                <div className="shrink-0 border-t border-line bg-surface px-6 py-2.5">
                  {showReopen ? (
                    <ReopenReasonForm
                      onCancel={() => setReopening(false)}
                      onSubmit={async (reason) => {
                        await actions.reopen.mutateAsync({ version: t.version, reason });
                        setReopening(false);
                      }}
                    />
                  ) : t.status === 'CLOSED' ? (
                    <Note icon={<Lock className="h-3.5 w-3.5" aria-hidden />}>
                      Yêu cầu đã đóng, dòng trao đổi chỉ còn để xem lại.
                    </Note>
                  ) : t.status === 'RESOLVED' ? (
                    <Note icon={<Info className="h-3.5 w-3.5" aria-hidden />}>
                      Muốn trao đổi thêm? Chọn{' '}
                      <strong className="text-ink">Chưa ổn, cần hỗ trợ thêm</strong> ở trên.
                    </Note>
                  ) : (
                    <ChatComposer
                      recipient="bộ phận hỗ trợ"
                      onSend={(content) => actions.reply.mutateAsync(content)}
                    />
                  )}
                </div>
              </div>

              {rating && (
                <RateTicketDialog
                  onClose={() => setRating(false)}
                  onConfirm={(stars, comment) =>
                    actions.accept.mutateAsync({ version: t.version, rating: stars, comment })
                  }
                />
              )}
            </section>
          );
        })()}
    </QueryState>
  );
};
