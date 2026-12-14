import { useLingui } from '@lingui/react/macro';
import {
  Bell,
  CheckCheck,
  CreditCard,
  Inbox,
  MessageSquare,
  Ticket,
  TriangleAlert,
} from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import type { PlatformNotice } from '@/api/admin/notices';
import { QueryState } from '@/components/ui/QueryState';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { usePlatformNotices, useReadNotices } from '@/hooks/queries/admin/usePlatformNotices';
import { formatDateTime, formatInboxTime, formatNumber, formatVnd } from '@/utils/format';
import { noticeLink } from './noticeLinks';

const icons = { TICKETS: Ticket, MESSAGES: MessageSquare, BILLING: CreditCard };

function NoticeRow({ item, onOpen }: { item: PlatformNotice; onOpen: () => void }) {
  const { t } = useLingui();
  const titles: Record<PlatformNotice['kind'], string> = {
    TICKET_CREATED: t`Đơn hỗ trợ mới`,
    TICKET_REPLIED: t`Khách đã trả lời đơn hỗ trợ`,
    TICKET_REOPENED: t`Khách đã mở lại đơn hỗ trợ`,
    TICKET_ACCEPTED: t`Khách xác nhận đã giải quyết`,
    CONVERSATION_MESSAGE: t`Tin nhắn mới`,
    PLAN_PURCHASED: t`Đã mua gói dịch vụ`,
    PLAN_RENEWED: t`Đã gia hạn gói dịch vụ`,
    PLAN_CHANGED: t`Đã đổi gói dịch vụ`,
    PAYMENT_NEEDS_REVIEW: t`Thanh toán cần đối soát`,
  };
  const review = item.kind === 'PAYMENT_NEEDS_REVIEW';
  const Icon = review ? TriangleAlert : (icons[item.group] ?? Bell);
  const { amount, currency, rating, planName, snippet } = item.details;
  const money =
    amount == null
      ? null
      : currency && currency !== 'VND'
        ? `${formatNumber(amount)} ${currency}`
        : formatVnd(amount);
  const description = [
    item.farmName,
    planName,
    money,
    rating != null && t`Đánh giá ${rating}/5`,
    snippet,
  ]
    .filter(Boolean)
    .join(' · ');
  return (
    <li>
      <button
        type="button"
        onClick={onOpen}
        className="flex w-full cursor-pointer items-start gap-3 border-0 bg-transparent px-4 py-3 text-left text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
      >
        <span
          className={`mt-0.5 grid size-9 shrink-0 place-items-center rounded-xl ${review ? 'bg-danger/10 text-danger' : 'bg-brand/10 text-brand-ink'}`}
        >
          <Icon className="size-[18px]" aria-hidden />
        </span>
        <span className="min-w-0 flex-1">
          <span className="flex items-baseline gap-2">
            <span
              className={`flex-1 text-sm leading-5 ${item.readAt ? 'font-medium' : 'font-bold'}`}
            >
              {titles[item.kind] ?? t`Thông báo`}
              {item.count > 1 && <span className="ml-1 text-xs text-ink-muted">×{item.count}</span>}
            </span>
            <time
              dateTime={item.createdAt}
              title={formatDateTime(item.createdAt)}
              className="shrink-0 text-xs tabular-nums text-ink-muted"
            >
              {formatInboxTime(item.createdAt)}
            </time>
          </span>
          {description && (
            <span className="mt-0.5 line-clamp-2 text-[13px] leading-5 wrap-anywhere text-ink-muted">
              {description}
            </span>
          )}
        </span>
        {!item.readAt && (
          <span className="mt-1.5 size-2 shrink-0 rounded-full bg-brand">
            <span className="sr-only">{t`Chưa đọc`}</span>
          </span>
        )}
      </button>
    </li>
  );
}

export function PlatformNoticeBell({ className }: { className: string }) {
  const { t } = useLingui();
  const navigate = useNavigate();
  const { ref, open, close, onToggle } = useDetailsDismiss();
  const inbox = usePlatformNotices(true);
  const read = useReadNotices();
  const count = inbox.data?.unread ?? 0;
  const items = inbox.data?.items ?? [];

  const visit = (item: PlatformNotice) => {
    // Ticket and chat panes acknowledge the subject after loading the thread.
    if (item.group === 'BILLING' && !item.readAt) read.mutate({ id: item.id });
    close();
    navigate(noticeLink(item));
  };

  return (
    <details ref={ref} onToggle={onToggle} className="relative">
      <summary
        className={`${className} relative cursor-pointer list-none [&::-webkit-details-marker]:hidden`}
        aria-label={count ? t`Thông báo, ${count} chưa đọc` : t`Thông báo`}
        title={t`Thông báo`}
        onClick={() => {
          if (!open && inbox.isStale) void inbox.refetch();
        }}
      >
        <Bell className="size-[17px]" aria-hidden />
        {count > 0 && (
          <span
            aria-hidden
            className="absolute -top-1 -right-1 min-w-[18px] rounded-full bg-danger px-1 text-center text-[11px] leading-[18px] font-bold text-white tabular-nums ring-2 ring-surface"
          >
            {count > 99 ? '99+' : count}
          </span>
        )}
      </summary>
      {open && (
        <section
          aria-label={t`Thông báo`}
          className="absolute top-[calc(100%+10px)] right-0 z-50 flex max-h-[min(600px,calc(100dvh-72px))] w-[min(416px,calc(100vw-32px))] flex-col overflow-hidden rounded-2xl border border-line bg-surface text-ink shadow-xl"
        >
          <div className="flex shrink-0 flex-wrap items-center justify-between gap-2 border-b border-line px-4 py-3">
            <h2 className="m-0 text-base font-bold">{t`Thông báo`}</h2>
            {count > 0 && (
              <button
                type="button"
                disabled={read.isPending}
                onClick={() => read.mutate({ all: true })}
                className="inline-flex min-h-8 cursor-pointer items-center gap-1 rounded-lg border-0 bg-transparent px-1 text-[13px] font-semibold text-brand-ink hover:bg-brand/10 focus-visible:outline-2 focus-visible:outline-focus disabled:opacity-60"
              >
                <CheckCheck className="size-4" aria-hidden />
                {t`Đọc tất cả`}
              </button>
            )}
          </div>
          {read.isError && (
            <p
              role="alert"
              className="m-0 bg-danger/10 px-4 py-2 text-sm text-danger"
            >{t`Chưa thể đánh dấu đã đọc. Vui lòng thử lại.`}</p>
          )}
          <div className="min-h-0 overflow-y-auto overscroll-contain">
            <QueryState
              isLoading={inbox.isLoading}
              error={inbox.error}
              onRetry={() => void inbox.refetch()}
              isEmpty={!items.length}
              empty={{
                title: t`Chưa có thông báo nào.`,
                icon: <Inbox aria-hidden className="size-5" />,
              }}
            >
              <ul className="m-0 list-none divide-y divide-line p-0">
                {items.map((item) => (
                  <NoticeRow key={item.id} item={item} onOpen={() => visit(item)} />
                ))}
              </ul>
            </QueryState>
          </div>
        </section>
      )}
    </details>
  );
}
