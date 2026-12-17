import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { Receipt } from 'lucide-react';
import type { PaymentEntry } from '@/api/tenant/account';
import { QueryState } from '@/components/ui/QueryState';
import { panelClass } from '@/components/ui/classes';
import { usePayments } from '@/hooks/queries/tenant/useAccount';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatDateTime, formatVnd } from '@/utils/format';

type Dot = 'ok' | 'wait' | 'bad';
const DOT: Record<Dot, string> = { ok: 'bg-success', wait: 'bg-warning', bad: 'bg-danger' };
const INK: Record<Dot, string> = { ok: 'text-success', wait: 'text-warning', bad: 'text-danger' };

const dotOf = (e: PaymentEntry): Dot =>
  e.status === 'APPLIED' || e.status === 'VERIFIED' || e.status === 'RECORDED'
    ? 'ok'
    : e.status === 'REJECTED' || e.status === 'UNMATCHED'
      ? 'bad'
      : 'wait';

/** Lịch sử thanh toán: a plain timeline of what the farm paid, newest first (date, what, amount, state). */
export const HistoryTab: React.FC<{ farmId: string | null }> = ({ farmId }) => {
  const { t } = useLingui();
  const payments = usePayments(farmId);
  const items = payments.data?.items ?? [];

  const what = (e: PaymentEntry) => {
    const plan = e.planName ?? '';
    if (e.kind === 'MANUAL_REFUND') return t`Hoàn tiền`;
    if (e.kind.startsWith('CREDIT')) return t`Điều chỉnh số dư`;
    return e.operation === 'RENEW'
      ? t`Gia hạn ${plan}`
      : e.operation === 'UPGRADE' || e.operation === 'CHANGE'
        ? t`Đổi lên ${plan}`
        : t`Mua ${plan}`;
  };
  const state = (e: PaymentEntry) =>
    dotOf(e) === 'ok'
      ? t`Đã nhận`
      : dotOf(e) === 'bad'
        ? t`Không thành công`
        : t`Đang chờ xác nhận`;

  return (
    <div className="flex min-h-0 flex-1 px-4 pb-4 md:pl-[calc(1rem+var(--platform-pill-inset,0px))]">
      <section
        aria-label={t`Lịch sử thanh toán`}
        className={`${panelClass} flex min-h-0 min-w-0 flex-1 flex-col bg-surface`}
      >
        <CarePanelHeader
          tile={<Receipt className="h-[22px] w-[22px]" aria-hidden />}
          title={t`Lịch sử thanh toán`}
          sub={t`Các khoản đã trả cho trại đang chọn`}
        />
        <QueryState
          isLoading={payments.isLoading}
          error={payments.error}
          onRetry={() => void payments.refetch()}
          isEmpty={items.length === 0}
          empty={{ title: t`Chưa có khoản thanh toán nào` }}
        >
          <ul className="m-0 min-h-0 flex-1 list-none overflow-auto p-0 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden [&>li+li]:border-t [&>li+li]:border-line">
            {items.map((e) => {
              const dot = dotOf(e);
              return (
                <li
                  key={e.id}
                  className="grid min-h-14 grid-cols-[170px_minmax(0,1fr)_140px_170px] items-center gap-4 px-6 py-2 text-sm max-md:grid-cols-[minmax(0,1fr)_auto]"
                >
                  <span className="text-ink-muted max-md:hidden">
                    {formatDateTime(e.recordedAt)}
                  </span>
                  <span className="truncate font-semibold text-ink">{what(e)}</span>
                  <span className="text-right font-bold tabular-nums text-ink">
                    {formatVnd(e.amount)}
                  </span>
                  <span
                    className={`flex items-center justify-end gap-2 font-semibold max-md:hidden ${INK[dot]}`}
                  >
                    <span aria-hidden className={`h-2 w-2 rounded-full ${DOT[dot]}`} />
                    {state(e)}
                  </span>
                </li>
              );
            })}
          </ul>
        </QueryState>
      </section>
    </div>
  );
};
