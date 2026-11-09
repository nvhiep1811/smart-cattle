import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { ArrowLeftRight, LogIn, Scale } from 'lucide-react';
import type { BarnSummary } from '@/api/tenant/barns';
import type { GrowthRecord, HistoryEvent, IntakeRecord, MovementRecord } from '@/api/tenant/herd';
import { QueryState } from '@/components/ui/QueryState';
import { SideSheet } from '@/components/ui/SideSheet';
import { useCattleHistory } from '@/hooks/queries/tenant/useBarns';
import { decimal } from '../barnLabels';

interface CowHistorySheetProps {
  cattleId: string;
  code: string;
  barns: BarnSummary[];
  onClose: () => void;
}

/** "2026-10-08T07:30:00" → "08/10/2026 07:30" (local business time, shown as recorded). */
const stamp = (at: string | undefined) =>
  at ? `${at.slice(8, 10)}/${at.slice(5, 7)}/${at.slice(0, 4)} ${at.slice(11, 16)}`.trim() : '—';

const kgText = (n: number | null | undefined) =>
  n == null ? '—' : `${n.toLocaleString('vi-VN', { maximumFractionDigits: 1 })} kg`;

/** One animal's record, newest first: intake, barn moves and weigh-ins, each with when and the details. */
export const CowHistorySheet: React.FC<CowHistorySheetProps> = ({
  cattleId,
  code,
  barns,
  onClose,
}) => {
  const { t } = useLingui();
  const history = useCattleHistory(cattleId);
  const barnName = (id: string | null | undefined) =>
    (id && barns.find((b) => b.id === id)?.name) || t`chuồng khác`;

  const row = (e: HistoryEvent) => {
    if (e.type === 'INTAKE') {
      const d = e.details as IntakeRecord;
      return {
        icon: <LogIn className="h-4 w-4" />,
        color: 'var(--color-brand)',
        title: t`Nhập trại`,
        lines: [`${d.source} · ${kgText(d.initialWeightKg)}`, d.initialHealthStatus],
      };
    }
    if (e.type === 'MOVEMENT') {
      const d = e.details as MovementRecord;
      return {
        icon: <ArrowLeftRight className="h-4 w-4" />,
        color: '#0284c7',
        title: `${d.fromBarnId ? barnName(d.fromBarnId) : t`Chưa có chuồng`} → ${barnName(d.toBarnId)}${d.toSlotNo != null ? t` · ô ${d.toSlotNo}` : ''}`,
        lines: [d.reason],
      };
    }
    const d = e.details as GrowthRecord;
    return {
      icon: <Scale className="h-4 w-4" />,
      color: '#64748b',
      title: t`Cân ${kgText(d.weightKg)}`,
      lines: [
        d.adgKgPerDay != null ? t`Tăng ${decimal(d.adgKgPerDay)} kg/ngày` : null,
        d.note || null,
      ],
    };
  };

  return (
    <SideSheet open onClose={onClose} title={t`Lịch sử bò ${code}`}>
      <QueryState
        isLoading={history.isLoading}
        error={history.error}
        onRetry={() => void history.refetch()}
        isEmpty={!!history.data && history.data.length === 0}
        empty={{
          title: t`Chưa có lịch sử`,
          description: t`Con này chưa có lần nhập, chuyển hay cân nào.`,
        }}
      >
        <ol aria-label={t`Lịch sử bò ${code}`} className="m-0 flex list-none flex-col p-0">
          {(history.data ?? []).map((e, i, all) => {
            const r = row(e);
            return (
              <li key={e.id ?? i} className="grid grid-cols-[30px_minmax(0,1fr)] gap-3">
                <span className="flex flex-col items-center">
                  <span
                    aria-hidden
                    style={{ background: r.color }}
                    className="inline-flex h-[30px] w-[30px] shrink-0 items-center justify-center rounded-lg text-white"
                  >
                    {r.icon}
                  </span>
                  {i < all.length - 1 && <span aria-hidden className="w-px flex-1 bg-line" />}
                </span>
                <div className="flex min-w-0 flex-col gap-0.5 pb-5">
                  <span className="text-xs text-ink-muted tabular-nums">{stamp(e.occurredAt)}</span>
                  <strong className="text-sm font-bold text-ink">{r.title}</strong>
                  {r.lines.filter(Boolean).map((line) => (
                    <span key={line} className="text-[13px] leading-[18px] text-ink-muted">
                      {line}
                    </span>
                  ))}
                </div>
              </li>
            );
          })}
        </ol>
      </QueryState>
    </SideSheet>
  );
};
