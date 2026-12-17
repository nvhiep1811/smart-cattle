import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Link } from 'react-router-dom';
import { CheckCircle2, Clock, Info, Lock } from 'lucide-react';
import type { TicketDetail } from '@/api/tickets';
import { Button } from '@/components/ui/Button';
import { useNow } from '@/hooks/useNow';
import { formatDateTime, formatDuration } from '@/utils/format';

interface ActionBarProps {
  ticket: TicketDetail;
  reopening: boolean;
  onAccept: () => void;
  onNotOk: () => void;
  onCancelReopen: () => void;
}

const Bar = ({
  icon,
  title,
  sub,
  right,
  muted,
}: {
  icon: React.ReactNode;
  title: string;
  sub: React.ReactNode;
  right?: React.ReactNode;
  muted?: boolean;
}) => (
  <div
    className={`flex flex-wrap items-center justify-between gap-x-6 gap-y-3 border-t border-line px-6 py-3 ${muted ? 'bg-surface-sunken' : 'bg-brand-soft/50'}`}
  >
    <div className="flex min-w-0 items-start gap-3">
      <span className={`mt-px flex shrink-0 ${muted ? 'text-ink-muted' : 'text-brand-ink'}`}>
        {icon}
      </span>
      <div className="flex min-w-0 flex-col gap-0.5">
        <span className="text-[15px] font-bold leading-5 text-ink">{title}</span>
        <span className="text-xs leading-[18px] text-ink-muted">{sub}</span>
      </div>
    </div>
    {right}
  </div>
);

/** State-dependent strip under the stepper: what is happening now and what the member can do. */
export const TicketActionBar: React.FC<ActionBarProps> = ({
  ticket,
  reopening,
  onAccept,
  onNotOk,
  onCancelReopen,
}) => {
  const { t } = useLingui();
  const now = useNow(60_000);
  if (ticket.status === 'OPEN' || ticket.status === 'IN_PROGRESS') {
    return (
      <Bar
        icon={<Clock className="h-5 w-5" aria-hidden />}
        title={
          ticket.status === 'OPEN'
            ? t`Yêu cầu đã gửi, chờ bộ phận hỗ trợ tiếp nhận`
            : t`Bộ phận hỗ trợ đang xử lý yêu cầu của bạn`
        }
        sub={t`Thường phản hồi trong 2 giờ làm việc. Bạn sẽ nhận thông báo khi có cập nhật.`}
      />
    );
  }
  if (ticket.status === 'RESOLVED' && reopening) {
    return (
      <Bar
        icon={<Info className="h-5 w-5" aria-hidden />}
        title={t`Bạn chọn Chưa ổn, cần hỗ trợ thêm`}
        sub={t`Cho hỗ trợ biết điều gì chưa ổn ở cuối dòng trao đổi. Gửi xong, yêu cầu mở lại và chuyển về Đang xử lý.`}
        right={
          <Button variant="ghost" size="sm" onClick={onCancelReopen}>
            <Trans>Quay lại</Trans>
          </Button>
        }
      />
    );
  }
  if (ticket.status === 'RESOLVED') {
    const left = ticket.autoCloseAt ? new Date(ticket.autoCloseAt).getTime() - now : null;
    return (
      <Bar
        icon={<CheckCircle2 className="h-5 w-5" aria-hidden />}
        title={t`Vấn đề của bạn đã được giải quyết?`}
        sub={
          ticket.autoCloseAt ? (
            <>
              <Trans>Xác nhận trước</Trans>{' '}
              <strong className="tabular-nums text-ink">
                {formatDateTime(ticket.autoCloseAt)}
              </strong>
              {left !== null && left > 0 ? t` (còn ${{ remaining: formatDuration(left) }})` : ''}
              <Trans>, quá hạn yêu cầu tự đóng.</Trans>
            </>
          ) : (
            t`Xác nhận để đóng yêu cầu, hoặc báo cho hỗ trợ nếu vẫn chưa ổn.`
          )
        }
        right={
          <div className="flex shrink-0 flex-wrap gap-2">
            <Button variant="secondary" size="sm" onClick={onNotOk}>
              <Trans>Chưa ổn, cần hỗ trợ thêm</Trans>
            </Button>
            <Button variant="brand" size="sm" onClick={onAccept}>
              <Trans>Đã ổn, đóng yêu cầu</Trans>
            </Button>
          </div>
        }
      />
    );
  }
  const reason =
    ticket.closeReason === 'AUTO'
      ? t`tự đóng vì không có xác nhận`
      : ticket.closeReason === 'ADMIN'
        ? t`hỗ trợ đã đóng`
        : t`bạn đã xác nhận`;
  return (
    <Bar
      muted
      icon={<Lock className="h-5 w-5" aria-hidden />}
      title={t`Yêu cầu đã đóng`}
      sub={
        <>
          <Trans>Đóng lúc</Trans>{' '}
          <span className="tabular-nums">{formatDateTime(ticket.closedAt)}</span>, {reason}
          <Trans>. Vấn đề quay lại? Tạo yêu cầu mới để hỗ trợ xem lại lịch sử.</Trans>
        </>
      }
      right={
        <Link
          to="/app/support/new"
          className="shrink-0 rounded-xl border border-line-strong bg-surface px-4 py-2.5 text-xs font-bold text-ink no-underline hover:bg-surface-sunken"
        >
          <Trans>Tạo yêu cầu tiếp theo</Trans>
        </Link>
      }
    />
  );
};
