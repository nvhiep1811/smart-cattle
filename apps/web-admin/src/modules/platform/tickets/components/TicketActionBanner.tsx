import { t } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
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

const resolveHint = () => t`Giải quyết xong thì gửi kết quả và đánh dấu đã giải quyết.`;

/** What is happening with the ticket now and what the Super Admin can do about it. */
export const TicketActionBanner: React.FC<TicketActionBannerProps> = ({
  ticket: t,
  now,
  pending,
  onTake,
  onReopen,
  onClose,
}) => {
  const { t: tr } = useLingui();
  const since = (iso: string | null) => formatDuration(now - new Date(iso ?? now).getTime());

  if (t.status === 'OPEN') {
    return (
      <Banner
        icon={<Inbox className="h-5 w-5" aria-hidden />}
        title={tr`Yêu cầu mới, chưa ai nhận`}
        sub={
          <>
            <Trans>Gửi</Trans>{' '}
            <strong className="tabular-nums text-ink">{since(t.createdAt)}</strong>{' '}
            <Trans>
              trước. Nhận xử lý để chuyển sang Đang xử lý và báo khách là đã có người tiếp nhận.
            </Trans>
          </>
        }
        right={
          <Button variant="brand" size="sm" onClick={onTake} disabled={pending}>
            {pending ? tr`Đang nhận…` : tr`Nhận xử lý`}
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
          title={tr`Khách báo chưa ổn, yêu cầu mở lại`}
          sub={
            <>
              {t.reopenCount > 1 ? tr`Lần mở lại thứ ${t.reopenCount}, lúc ` : tr`Mở lại lúc `}
              <strong className="tabular-nums text-ink">{formatTime(t.lastReopenedAt)}</strong>{' '}
              <Trans>· đã chờ</Trans> {since(t.lastReopenedAt)}
              <Trans>. Lý do nằm cuối phần trao đổi.</Trans> {resolveHint()}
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
          title={tr`Khách vừa trả lời, đang chờ bạn`}
          sub={
            <>
              <Trans>Tin cuối của khách lúc</Trans>{' '}
              <strong className="tabular-nums text-ink">{formatTime(t.lastMessageAt)}</strong>{' '}
              <Trans>· đã chờ</Trans> {since(t.lastMessageAt)}. {resolveHint()}
            </>
          }
        />
      );
    }
    return (
      <Banner
        icon={<Wrench className="h-5 w-5" aria-hidden />}
        title={tr`Đang xử lý`}
        sub={
          t.lastMessageBy === 'ADMIN' ? (
            <>
              <Trans>Bạn trả lời lúc</Trans>{' '}
              <strong className="tabular-nums text-ink">{formatTime(t.lastMessageAt)}</strong>
              <Trans>, khách chưa phản hồi.</Trans> {resolveHint()}
            </>
          ) : (
            <>
              <Trans>Chưa có trao đổi nào.</Trans> {resolveHint()}
            </>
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
        title={tr`Đang chờ khách xác nhận`}
        sub={
          t.autoCloseAt ? (
            <>
              <Trans>Tự đóng lúc</Trans>{' '}
              <strong className="tabular-nums text-ink">{formatDateTime(t.autoCloseAt)}</strong>
              {left !== null && left > 0 ? tr` (còn ${formatDuration(left)})` : ''}{' '}
              <Trans>nếu khách không phản hồi. Cần sửa thêm thì mở lại xử lý.</Trans>
            </>
          ) : (
            tr`Khách xác nhận thì yêu cầu đóng. Cần sửa thêm thì mở lại xử lý.`
          )
        }
        right={
          <div className="flex shrink-0 flex-wrap gap-2">
            <Button variant="secondary" size="sm" onClick={onReopen} disabled={pending}>
              <Trans>Mở lại xử lý</Trans>
            </Button>
            <Button variant="secondary" size="sm" onClick={onClose} disabled={pending}>
              <Trans>Đóng yêu cầu</Trans>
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
      title={tr`Yêu cầu đã đóng`}
      sub={
        t.closeReason === 'MEMBER_ACCEPTED' ? (
          <>
            <Trans>Khách xác nhận lúc</Trans> {closedAt}
            {t.rating ? (
              <>
                {' '}
                <Trans>· đánh giá</Trans>{' '}
                <span className="inline-flex items-center gap-0.5 font-bold text-ink">
                  <Star className="h-3 w-3 fill-amber-400 text-amber-400" aria-hidden />
                  {t.rating}/5
                </span>
              </>
            ) : null}
            {t.ratingComment ? <> · “{t.ratingComment}”</> : null}
          </>
        ) : t.closeReason === 'AUTO' ? (
          <>
            <Trans>Tự đóng lúc</Trans> {closedAt} <Trans>vì khách không phản hồi sau 72 giờ.</Trans>
          </>
        ) : (
          <>
            <Trans>Bạn đã đóng lúc</Trans> {closedAt}.
          </>
        )
      }
    />
  );
};
