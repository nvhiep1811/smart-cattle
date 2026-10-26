import React from 'react';
import { Hand, Inbox, Lock, MessageCircleReply, RotateCcw, Star, Wrench } from 'lucide-react';
import type { TicketDetail } from '@/api/admin/tickets';
import { Button } from '@/components/ui/Button';
import { formatDateTime, formatDuration, formatTime } from '@/utils/format';
import { reopenedByMember } from '../reopen';

const Banner = ({
  icon,
  title,
  sub,
  right,
  tone = 'brand',
}: {
  icon: React.ReactNode;
  title: string;
  sub: React.ReactNode;
  right?: React.ReactNode;
  tone?: 'brand' | 'warning' | 'muted';
}) => (
  <div
    className={`flex flex-wrap items-center justify-between gap-x-6 gap-y-3 px-6 py-3.5 ${
      tone === 'muted'
        ? 'bg-surface-sunken'
        : tone === 'warning'
          ? 'bg-[color-mix(in_srgb,var(--color-warning)_8%,var(--color-surface))]'
          : 'bg-brand-soft/50'
    }`}
  >
    <div className="flex min-w-0 items-start gap-3">
      <span
        className={`mt-px flex shrink-0 ${tone === 'muted' ? 'text-ink-muted' : tone === 'warning' ? 'text-warning' : 'text-brand-ink'}`}
      >
        {icon}
      </span>
      <div className="flex min-w-0 flex-col gap-0.5">
        <span className="text-base font-bold leading-[22px] text-ink">{title}</span>
        <span className="text-[13px] leading-5 text-ink-muted">{sub}</span>
      </div>
    </div>
    {right}
  </div>
);

interface TicketActionBannerProps {
  ticket: TicketDetail;
  now: number;
  pending: boolean;
  onTake: () => void;
  onReopen: () => void;
  onClose: () => void;
}

const RESOLVE_HINT = 'Giải quyết xong thì gửi kết quả và đánh dấu đã giải quyết.';

/** What is happening with the ticket now and what the Super Admin can do about it. */
export const TicketActionBanner: React.FC<TicketActionBannerProps> = ({
  ticket: t,
  now,
  pending,
  onTake,
  onReopen,
  onClose,
}) => {
  const since = (iso: string | null) => formatDuration(now - new Date(iso ?? now).getTime());

  if (t.status === 'OPEN') {
    return (
      <Banner
        icon={<Inbox className="h-5 w-5" aria-hidden />}
        title="Yêu cầu mới, chưa ai nhận"
        sub={
          <>
            Gửi <strong className="tabular-nums text-ink">{since(t.createdAt)}</strong> trước. Nhận
            xử lý để chuyển sang Đang xử lý và báo khách là đã có người tiếp nhận.
          </>
        }
        right={
          <Button variant="brand" size="sm" onClick={onTake} disabled={pending}>
            {pending ? 'Đang nhận…' : 'Nhận xử lý'}
          </Button>
        }
      />
    );
  }

  if (t.status === 'IN_PROGRESS') {
    if (reopenedByMember(t)) {
      return (
        <Banner
          tone="warning"
          icon={<RotateCcw className="h-5 w-5" aria-hidden />}
          title="Khách báo chưa ổn, yêu cầu mở lại"
          sub={
            <>
              {t.reopenCount > 1 ? `Lần mở lại thứ ${t.reopenCount}, lúc ` : 'Mở lại lúc '}
              <strong className="tabular-nums text-ink">{formatTime(t.lastReopenedAt)}</strong> · đã
              chờ {since(t.lastReopenedAt)}. Lý do nằm cuối phần trao đổi. {RESOLVE_HINT}
            </>
          }
        />
      );
    }
    if (t.lastMessageBy === 'MEMBER') {
      return (
        <Banner
          tone="warning"
          icon={<MessageCircleReply className="h-5 w-5" aria-hidden />}
          title="Khách vừa trả lời, đang chờ bạn"
          sub={
            <>
              Tin cuối của khách lúc{' '}
              <strong className="tabular-nums text-ink">{formatTime(t.lastMessageAt)}</strong> · đã
              chờ {since(t.lastMessageAt)}. {RESOLVE_HINT}
            </>
          }
        />
      );
    }
    return (
      <Banner
        icon={<Wrench className="h-5 w-5" aria-hidden />}
        title="Đang xử lý"
        sub={
          t.lastMessageBy === 'ADMIN' ? (
            <>
              Bạn trả lời lúc{' '}
              <strong className="tabular-nums text-ink">{formatTime(t.lastMessageAt)}</strong>,
              khách chưa phản hồi. {RESOLVE_HINT}
            </>
          ) : (
            <>Chưa có trao đổi nào. {RESOLVE_HINT}</>
          )
        }
      />
    );
  }

  if (t.status === 'RESOLVED') {
    const left = t.autoCloseAt ? new Date(t.autoCloseAt).getTime() - now : null;
    return (
      <Banner
        icon={<Hand className="h-5 w-5" aria-hidden />}
        title="Đang chờ khách xác nhận"
        sub={
          t.autoCloseAt ? (
            <>
              Tự đóng lúc{' '}
              <strong className="tabular-nums text-ink">{formatDateTime(t.autoCloseAt)}</strong>
              {left !== null && left > 0 ? ` (còn ${formatDuration(left)})` : ''} nếu khách không
              phản hồi. Cần sửa thêm thì mở lại xử lý.
            </>
          ) : (
            'Khách xác nhận thì yêu cầu đóng. Cần sửa thêm thì mở lại xử lý.'
          )
        }
        right={
          <div className="flex shrink-0 flex-wrap gap-2">
            <Button variant="secondary" size="sm" onClick={onReopen} disabled={pending}>
              Mở lại xử lý
            </Button>
            <Button variant="secondary" size="sm" onClick={onClose} disabled={pending}>
              Đóng yêu cầu
            </Button>
          </div>
        }
      />
    );
  }

  const closedAt = <strong className="tabular-nums text-ink">{formatDateTime(t.closedAt)}</strong>;
  return (
    <Banner
      tone="muted"
      icon={<Lock className="h-5 w-5" aria-hidden />}
      title="Yêu cầu đã đóng"
      sub={
        t.closeReason === 'MEMBER_ACCEPTED' ? (
          <>
            Khách xác nhận lúc {closedAt}
            {t.rating ? (
              <>
                {' '}
                · đánh giá{' '}
                <span className="inline-flex items-center gap-0.5 font-bold text-ink">
                  <Star className="h-3 w-3 fill-amber-400 text-amber-400" aria-hidden />
                  {t.rating}/5
                </span>
              </>
            ) : null}
            {t.ratingComment ? <> · “{t.ratingComment}”</> : null}
          </>
        ) : t.closeReason === 'AUTO' ? (
          <>Tự đóng lúc {closedAt} vì khách không phản hồi sau 72 giờ.</>
        ) : (
          <>Bạn đã đóng lúc {closedAt}.</>
        )
      }
    />
  );
};
