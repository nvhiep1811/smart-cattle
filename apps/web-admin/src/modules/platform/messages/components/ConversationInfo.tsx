import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Link, useLocation } from 'react-router-dom';
import { BadgeCheck, CalendarDays, MapPin, UserRound } from 'lucide-react';
import type { PlatformFarm } from '@/api/admin/farms';
import type { Conversation } from '@/api/admin/support';
import { FarmStatusBadge } from '@/components/domain/FarmStatusBadge';
import { MEMBER_ROLE, ticketCode } from '@/components/domain/ticketLabels';
import { useTicketPage } from '@/hooks/queries/admin/useSupportTickets';
import { DESK_STATUS } from '@/modules/platform/tickets/statusLabels';
import { formatDate, formatDateTime, formatInboxTime } from '@/utils/format';

const Section: React.FC<{ title: string; children: React.ReactNode }> = ({ title, children }) => (
  <section className="flex flex-col gap-3 pt-5 border-t border-line">
    <h2 className="m-0 text-sm leading-5 font-bold text-ink">{title}</h2>
    {children}
  </section>
);

const Row: React.FC<{ icon: React.ReactNode; label: string; children: React.ReactNode }> = ({
  icon,
  label,
  children,
}) => (
  <div className="grid grid-cols-[16px_88px_minmax(0,1fr)] gap-2 items-start text-[13px] leading-5">
    <span className="mt-0.5 text-ink-muted" aria-hidden="true">
      {icon}
    </span>
    <span className="text-ink-muted">{label}</span>
    <span className="text-ink font-medium break-words">{children}</span>
  </div>
);

const FARM_TICKET_PREVIEW = 3;

/** The farm's latest tickets (newest activity first) and a link to all of them. */
const FarmTickets: React.FC<{ farmId: string }> = ({ farmId }) => {
  const { t } = useLingui();
  const { pathname } = useLocation();
  const tickets = useTicketPage({ farmId }, 0, FARM_TICKET_PREVIEW);
  const items = tickets.data?.items ?? [];

  if (tickets.isLoading) {
    return (
      <div className="h-16 rounded-2xl bg-surface-sunken animate-pulse" aria-label={t`Đang tải`} />
    );
  }
  if (tickets.error) {
    return (
      <p className="m-0 text-xs leading-4 text-danger">
        <Trans>Không tải được đơn hỗ trợ của trại.</Trans>
      </p>
    );
  }
  return (
    <div className="flex flex-col gap-1">
      {items.length === 0 ? (
        <p className="m-0 text-xs leading-4 text-ink-muted">
          <Trans>Trại chưa gửi đơn hỗ trợ nào.</Trans>
        </p>
      ) : (
        <ul className="m-0 list-none p-0">
          {items.map((t) => (
            <li key={t.id}>
              <Link
                to={`/tickets/${t.id}`}
                className="flex flex-col gap-0.5 rounded-lg py-2 no-underline hover:bg-surface-sunken"
              >
                <span className="truncate text-[13px] font-semibold leading-[18px] text-ink">
                  {t.title}
                </span>
                <span className="flex items-center gap-1.5 text-[11px] leading-4 text-ink-muted">
                  <span className="font-mono font-bold">{ticketCode(t.id)}</span>
                  <span aria-hidden>·</span>
                  <span
                    aria-hidden
                    className={`h-1.5 w-1.5 rounded-full ${DESK_STATUS[t.status].dot}`}
                  />
                  {DESK_STATUS[t.status].label}
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}
      {items.length > 0 && (
        <Link
          to={`/tickets/farm/${farmId}`}
          state={{ from: pathname, label: t`Tin nhắn` }}
          className="mt-1 w-fit text-xs font-bold leading-4 text-brand-ink no-underline hover:underline"
        >
          <Trans>Xem tất cả đơn của trại</Trans>
          {(tickets.data?.page.totalElements ?? 0) > items.length &&
            ` (${tickets.data?.page.totalElements})`}
        </Link>
      )}
    </div>
  );
};

interface ConversationInfoProps {
  conversation: Conversation;
  farm?: PlatformFarm;
}

export const ConversationInfo: React.FC<ConversationInfoProps> = ({ conversation, farm }) => {
  const { t } = useLingui();
  const icon = 'w-4 h-4';
  const stats = [
    { value: String(conversation.messageCount), label: t`Tin nhắn` },
    { value: formatDate(conversation.createdAt).slice(0, 5), label: t`Ngày mở` },
    { value: formatInboxTime(conversation.updatedAt), label: t`Cập nhật` },
  ];

  return (
    <div className="flex flex-col gap-5">
      <dl className="m-0 grid grid-cols-3 gap-2">
        {stats.map((s) => (
          <div
            key={s.label}
            className="flex flex-col-reverse gap-0.5 px-3 py-2.5 rounded-2xl bg-surface-sunken"
          >
            <dt className="text-[11px] leading-4 text-ink-muted">{s.label}</dt>
            <dd className="m-0 text-base leading-6 font-bold text-ink tabular-nums truncate">
              {s.value}
            </dd>
          </div>
        ))}
      </dl>

      <Section title={t`Trang trại`}>
        {farm ? (
          <div className="flex flex-col gap-2.5">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-sm leading-5 font-bold text-ink">{farm.name}</span>
              <FarmStatusBadge status={farm.status} />
            </div>
            <Row icon={<MapPin className={icon} />} label={t`Địa chỉ`}>
              {farm.address ?? t`Chưa cập nhật`}
            </Row>
            <Row icon={<CalendarDays className={icon} />} label="Tham gia">
              {formatDate(farm.createdAt)}
            </Row>
          </div>
        ) : (
          <div
            className="h-16 rounded-2xl bg-surface-sunken animate-pulse"
            aria-label={t`Đang tải`}
          />
        )}
      </Section>

      <Section title={t`Người gửi`}>
        <Row icon={<UserRound className={icon} />} label={t`Họ tên`}>
          {conversation.openedByName}
        </Row>
        <Row icon={<BadgeCheck className={icon} />} label={t`Vai trò`}>
          {conversation.openedByRole
            ? MEMBER_ROLE[conversation.openedByRole]
            : t`Không còn trong trại`}
        </Row>
        <Row icon={<CalendarDays className={icon} />} label={t`Mở hội thoại`}>
          {formatDateTime(conversation.createdAt)}
        </Row>
      </Section>

      <Section title={t`Đơn hỗ trợ của trại`}>
        <FarmTickets farmId={conversation.farmId} />
      </Section>
    </div>
  );
};
