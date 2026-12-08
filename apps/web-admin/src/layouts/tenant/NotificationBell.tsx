import { i18n } from '@lingui/core';
import { msg } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { useMemo, useState } from 'react';
import {
  Bell,
  CalendarClock,
  ClipboardList,
  CreditCard,
  HeartPulse,
  Inbox,
  LifeBuoy,
  Syringe,
  WandSparkles,
  type LucideIcon,
} from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import type { AppNotification } from '@/api/tenant/notifications';
import { glassSheetClass } from '@/components/ui/classes';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { useFarmSession } from '@/hooks/useFarmSession';
import {
  useMarkRead,
  useNotificationList,
  useUnreadCount,
} from '@/hooks/queries/tenant/useNotifications';
import { useReviews } from '@/hooks/queries/tenant/useTaskReviews';

const summaryReset = 'list-none [&::-webkit-details-marker]:hidden';

interface Kind {
  icon: LucideIcon;
  /** Tile tone: attention (red), request (amber) or plain. */
  tone: 'alert' | 'ask' | 'plain';
  /** Solid, high-contrast tile background for the icon. */
  tileClass: string;
  /** Where a tap leads (an owner's work notices open the task in the review queue); null keeps the reader in the panel. */
  to: (id: string, owner: boolean) => string | null;
}

/** What each related resource looks like and where it opens. */
const KINDS: Record<string, Kind> = {
  WORK_TASK: {
    icon: ClipboardList,
    tone: 'plain',
    tileClass: 'bg-blue-600 text-white shadow-sm ring-1 ring-white/20',
    to: (id, owner) => (owner && id ? `/app/approvals?id=${id}` : '/app/tasks'),
  },
  CARE_SCHEDULE: {
    icon: CalendarClock,
    tone: 'plain',
    tileClass: 'bg-emerald-600 text-white shadow-sm ring-1 ring-white/20',
    to: () => '/app/tasks',
  },
  FEEDING_SCHEDULE: {
    icon: CalendarClock,
    tone: 'plain',
    tileClass: 'bg-emerald-600 text-white shadow-sm ring-1 ring-white/20',
    to: () => '/app/tasks',
  },
  VACCINATION_SCHEDULE: {
    icon: Syringe,
    tone: 'plain',
    tileClass: 'bg-teal-600 text-white shadow-sm ring-1 ring-white/20',
    to: () => '/app/lots',
  },
  VACCINATION_SESSION: {
    icon: Syringe,
    tone: 'ask',
    tileClass: 'bg-amber-600 text-white shadow-sm ring-1 ring-white/20',
    to: () => '/app/approvals',
  },
  CATTLE: {
    icon: HeartPulse,
    tone: 'alert',
    tileClass: 'bg-rose-600 text-white shadow-sm ring-1 ring-white/20',
    to: (id) => `/app/cattle/${id}`,
  },
  HEALTH_RECORD: {
    icon: HeartPulse,
    tone: 'alert',
    tileClass: 'bg-rose-600 text-white shadow-sm ring-1 ring-white/20',
    to: () => '/app/cattle',
  },
  FIELD_REQUEST: {
    icon: Inbox,
    tone: 'ask',
    tileClass: 'bg-violet-600 text-white shadow-sm ring-1 ring-white/20',
    to: (id) => (id ? `/app/approvals?tab=requests&id=${id}` : '/app/approvals?tab=requests'),
  },
  DELEGATED_PROPOSAL: {
    icon: WandSparkles,
    tone: 'ask',
    tileClass: 'bg-purple-600 text-white shadow-sm ring-1 ring-white/20',
    to: () => '/app/approvals',
  },
  SUPPORT_TICKET: {
    icon: LifeBuoy,
    tone: 'plain',
    tileClass: 'bg-sky-600 text-white shadow-sm ring-1 ring-white/20',
    to: (id) => `/app/support/${id}`,
  },
  // The owner's plan: upgrades, booked downgrades, expiry reminders, grace, back to Free, over the limit.
  OWNER_PLAN_TERM: {
    icon: CreditCard,
    tone: 'plain',
    tileClass: 'bg-amber-700 text-white shadow-sm ring-1 ring-white/20',
    to: () => '/app/account',
  },
  FARM: {
    icon: CreditCard,
    tone: 'plain',
    tileClass: 'bg-amber-700 text-white shadow-sm ring-1 ring-white/20',
    to: () => '/app/account',
  },
};
const FALLBACK: Kind = {
  icon: Bell,
  tone: 'plain',
  tileClass: 'bg-zinc-600 text-white shadow-sm ring-1 ring-white/20',
  to: () => null,
};
const kindOf = (n: AppNotification) => KINDS[n.relatedResourceType ?? ''] ?? FALLBACK;

const TILE: Record<Kind['tone'], string> = {
  alert: 'bg-rose-600 text-white shadow-sm ring-1 ring-white/20',
  ask: 'bg-amber-600 text-white shadow-sm ring-1 ring-white/20',
  plain: 'bg-emerald-600 text-white shadow-sm ring-1 ring-white/20',
};

/**
 * Needs the owner: urgent, health, a request waiting for a decision, or work still in the review queue (read or not,
 * until it is decided).
 */
const needsYou = (n: AppNotification, waiting: ReadonlySet<string>) =>
  (n.relatedResourceType === 'WORK_TASK' && waiting.has(n.relatedResourceId ?? '')) ||
  (!n.readAt && (n.priority === 'URGENT' || n.priority === 'HIGH' || kindOf(n).tone !== 'plain'));

const pad = (n: number) => String(n).padStart(2, '0');
/** "Vừa xong", "12 phút", "09:40" today, "Hôm qua", or "28/10". */
const whenText = (at: string, now: number) => {
  const d = new Date(at);
  const mins = Math.floor((now - d.getTime()) / 60_000);
  if (mins < 1) return i18n._(msg`Vừa xong`);
  if (mins < 60) return i18n._(msg`${mins} phút`);
  const today = new Date(now);
  if (d.toDateString() === today.toDateString())
    return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
  today.setDate(today.getDate() - 1);
  if (d.toDateString() === today.toDateString()) return i18n._(msg`Hôm qua`);
  return `${pad(d.getDate())}/${pad(d.getMonth() + 1)}`;
};

/**
 * The header bell (design TaskBell): a red count of unread notifications, and a panel with what needs the owner on
 * top ("Cần bạn xử lý": urgent, health, field requests, work waiting for review), the rest below. A tap marks it read and opens its page;
 * "Đọc hết" clears the count. Owners get a footer link to the review queue.
 */
export const NotificationBell = ({ className }: { className: string }) => {
  const { t } = useLingui();
  const { ref, open, close, onToggle } = useDetailsDismiss();
  const { role } = useFarmSession();
  const navigate = useNavigate();
  const [tab, setTab] = useState<'unread' | 'all'>('unread');
  const unread = useUnreadCount();
  const list = useNotificationList(open);
  const markRead = useMarkRead();
  const queue = useReviews('SUBMITTED', open && role === 'FARM_OWNER');
  const waiting = useMemo(() => new Set((queue.data ?? []).map((i) => i.workTaskId)), [queue.data]);
  const count = unread.data ?? 0;
  // Read once per render from the list's own fetch time, so relative times stay pure.
  const now = list.dataUpdatedAt || 0;

  const items = list.data?.items ?? [];
  const shown = tab === 'unread' ? items.filter((n) => !n.readAt) : items;
  const urgent = shown.filter((n) => needsYou(n, waiting));
  const rest = shown.filter((n) => !needsYou(n, waiting));
  const unreadIds = items.filter((n) => !n.readAt).map((n) => n.id);

  const openItem = (n: AppNotification) => {
    if (!n.readAt) markRead.mutate([n.id]);
    const to = kindOf(n).to(n.relatedResourceId ?? '', role === 'FARM_OWNER');
    if (to) {
      close();
      // The review queue opens the notice's own task or request (see ApprovalCenterPage).
      navigate(to, { state: { notice: true } });
    }
  };

  const row = (n: AppNotification) => {
    const kind = kindOf(n);
    const Icon = kind.icon;
    const fresh = !n.readAt;
    const tileClass = kind.tileClass ?? TILE[kind.tone];
    return (
      <li key={n.id} className="border-t border-black/[.08] dark:border-white/[.08]">
        <button
          type="button"
          onClick={() => openItem(n)}
          className="flex w-full cursor-pointer items-start gap-3 border-0 bg-transparent px-4 py-3 text-left transition-colors hover:bg-surface-sunken focus-visible:bg-surface-sunken focus-visible:outline-none dark:hover:bg-white/10 dark:focus-visible:bg-white/10"
        >
          <span
            className={`mt-0.5 inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-full ${tileClass}`}
          >
            <Icon className="h-4 w-4" aria-hidden />
          </span>
          <span className="flex min-w-0 flex-1 flex-col gap-0.5">
            <span className="flex items-baseline gap-2">
              <span
                className={`min-w-0 flex-1 text-[14px] leading-5 ${fresh ? 'font-bold text-ink dark:text-white' : 'font-semibold text-ink/90 dark:text-white/90'}`}
              >
                {n.title}
              </span>
              <span className="shrink-0 text-[12px] font-medium tabular-nums text-ink-muted dark:text-white/70">
                {whenText(n.sentAt, now)}
              </span>
            </span>
            {n.content && (
              <span className="line-clamp-2 text-[13px] leading-[18px] text-ink/80 dark:text-white/85">
                {n.content}
              </span>
            )}
            {(n.priority === 'URGENT' || n.priority === 'HIGH') && (
              <span
                className={`mt-0.5 inline-flex w-fit items-center rounded-[5px] px-2 py-0.5 text-[11px] font-black uppercase tracking-wide text-white shadow-sm ring-1 ring-white/20 ${
                  n.priority === 'URGENT'
                    ? 'bg-red-600 shadow-red-900/40'
                    : 'bg-orange-600 shadow-orange-900/40'
                }`}
              >
                {n.priority === 'URGENT' ? t`Khẩn` : t`Gấp`}
              </span>
            )}
          </span>
          {fresh && (
            <span
              aria-label={t`Chưa đọc`}
              className="mt-2 h-2 w-2 shrink-0 rounded-full bg-brand shadow-[0_0_6px_rgba(0,135,90,.8)]"
            />
          )}
        </button>
      </li>
    );
  };

  const group = (title: string, rows: AppNotification[]) =>
    rows.length > 0 && (
      <section>
        <h3 className="m-0 px-4 pb-1 pt-3 text-[12.5px] font-bold tracking-wide text-ink-muted dark:text-white/80">
          {title} · {rows.length}
        </h3>
        <ul className="m-0 list-none p-0">{rows.map(row)}</ul>
      </section>
    );

  const label = count ? t`Thông báo, ${count} chưa đọc` : t`Thông báo`;
  return (
    <details ref={ref} onToggle={onToggle} className="relative">
      <summary
        aria-label={label}
        title={label}
        className={`${summaryReset} ${className} relative cursor-pointer`}
      >
        <Bell className="h-[17px] w-[17px]" aria-hidden />
        {count > 0 && (
          <span className="absolute -right-1 -top-1 inline-flex h-[18px] min-w-[18px] items-center justify-center rounded-full bg-[#ff3b30] px-1 text-[11px] font-extrabold text-white shadow-[0_0_0_2px_var(--color-surface)] tabular-nums">
            {count > 99 ? '99+' : count}
          </span>
        )}
      </summary>
      {/* Built only while open, so a closed panel costs nothing. */}
      {open && (
        <div
          role="dialog"
          aria-label={t`Thông báo`}
          className={`${glassSheetClass} absolute right-0 top-[calc(100%+8px)] z-50 flex max-h-[min(620px,calc(100dvh-80px))] w-[min(420px,calc(100vw-24px))] flex-col transition-[opacity,translate] duration-150 ease-out starting:-translate-y-1 starting:opacity-0`}
        >
          <header className="flex shrink-0 items-center gap-3 border-b border-black/[.08] px-4 py-3 dark:border-white/[.08]">
            <strong className="text-[16px] font-bold text-ink dark:text-white">{t`Thông báo`}</strong>
            <div role="tablist" aria-label={t`Lọc`} className="flex items-center gap-1">
              {(
                [
                  ['unread', t`Chưa đọc`, unreadIds.length || count],
                  ['all', t`Tất cả`, items.length],
                ] as const
              ).map(([key, text, n]) => (
                <button
                  key={key}
                  type="button"
                  role="tab"
                  aria-selected={tab === key}
                  onClick={() => setTab(key)}
                  className={`h-7 cursor-pointer rounded-[8px] border-0 px-2.5 text-[13px] font-semibold transition-colors ${
                    tab === key
                      ? 'bg-surface-sunken font-bold text-ink dark:bg-white/20 dark:text-white'
                      : 'bg-transparent text-ink-muted hover:bg-surface-sunken dark:text-white/70 dark:hover:bg-white/10'
                  }`}
                >
                  {text}
                  {n > 0 && <span className="ml-1 tabular-nums opacity-90">{n}</span>}
                </button>
              ))}
            </div>
            <button
              type="button"
              disabled={unreadIds.length === 0 || markRead.isPending}
              onClick={() => markRead.mutate(unreadIds)}
              className="ml-auto cursor-pointer border-0 bg-transparent p-0 text-[13px] font-bold text-brand-ink hover:underline dark:text-white/85 dark:hover:text-white disabled:cursor-default disabled:opacity-40 disabled:no-underline"
            >
              {t`Đọc hết`}
            </button>
          </header>

          <div className="min-h-0 flex-1 overflow-y-auto pb-2">
            {list.isLoading && (
              <p className="m-0 px-4 py-6 text-[13.5px] opacity-75">{t`Đang tải…`}</p>
            )}
            {list.isError && (
              <p className="m-0 px-4 py-6 text-[13.5px] opacity-75">{t`Chưa tải được thông báo.`}</p>
            )}
            {list.isSuccess && shown.length === 0 && (
              <p className="m-0 px-4 py-8 text-center text-[13.5px] opacity-75">
                {tab === 'unread' ? t`Đã đọc hết, không còn gì mới.` : t`Chưa có thông báo nào.`}
              </p>
            )}
            {group(t`Cần bạn xử lý`, urgent)}
            {group(tab === 'unread' ? t`Mới` : t`Trước đó`, rest)}
          </div>

          {role === 'FARM_OWNER' && (
            <footer className="flex shrink-0 items-center border-t border-black/[.08] p-3 dark:border-white/[.08]">
              <Link
                to="/app/approvals"
                onClick={close}
                className="inline-flex h-9 w-full items-center justify-center rounded-[10px] bg-brand text-[13.5px] font-bold text-on-brand no-underline hover:bg-brand-hover"
              >
                {t`Mở hàng chờ duyệt`}
              </Link>
            </footer>
          )}
        </div>
      )}
    </details>
  );
};
