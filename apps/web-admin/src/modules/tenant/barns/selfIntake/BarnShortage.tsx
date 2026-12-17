import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { Plus, X } from 'lucide-react';
import { Tooltip } from '@/components/ui/Tooltip';
import type { BarnRoom, barnPlan } from './rows';

const MAX_MORE_BARNS = 4;

export interface BarnShortageProps {
  need: number;
  plan: ReturnType<typeof barnPlan>;
  spare: BarnRoom[];
  more: string[];
  onMore: (ids: string[]) => void;
  newBarn: { name: string; capacity: string } | null;
  onNewBarn: (v: { name: string; capacity: string } | null) => void;
  error?: string;
  primaryName?: string;
  primaryFree?: number;
}

/**
 * Shortage resolution block placed directly under the Barn row in SelfIntakeDrawer:
 * lets the owner pick up to 4 additional empty barns and/or open 1 new barn in the same transaction.
 */
export const BarnShortage: React.FC<BarnShortageProps> = ({
  need,
  plan,
  spare,
  more,
  onMore,
  newBarn,
  onNewBarn,
  error,
  primaryName,
  primaryFree,
}) => {
  const { t } = useLingui();
  const baseName = primaryName ?? plan.rows[0]?.name ?? t`Chuồng`;
  const baseFree = primaryFree ?? plan.rows[0]?.cows ?? 0;
  const shortCount = plan.short;
  const availableSpare = spare.filter((b) => !more.includes(b.id));
  const newBarnCapNum = newBarn ? Number(newBarn.capacity) : 0;
  const newBarnNameBad = newBarn != null && newBarn.name.trim() === '';
  const newBarnCapBad =
    newBarn != null &&
    (!Number.isInteger(newBarnCapNum) || newBarnCapNum < 1 || newBarnCapNum > 1000);

  return (
    <div
      id="self-intake-barn-shortage"
      className="flex flex-col gap-2.5 border-t border-line bg-surface-sunken/60 px-4 py-3 text-[13.5px]"
    >
      {/* Summary line */}
      <div className="flex flex-wrap items-center justify-between gap-2">
        {shortCount > 0 ? (
          <span className="inline-flex items-center gap-1.5 font-semibold text-[#b45309] dark:text-[#fbbf24]">
            <span className="h-2 w-2 shrink-0 rounded-full bg-[#d97706]" aria-hidden />
            {t`${baseName} · còn ${baseFree} chỗ · nhập ${need} → thiếu ${shortCount} chỗ`}
          </span>
        ) : (
          <span className="inline-flex items-center gap-1.5 font-semibold text-brand-ink">
            <span className="h-2 w-2 shrink-0 rounded-full bg-brand" aria-hidden />
            {t`Đủ chỗ cho ${need} con`}
          </span>
        )}
      </div>

      {/* Allocation preview bars */}
      {plan.rows.length > 0 && (
        <div className="flex flex-col gap-1.5">
          {plan.rows.map((row, idx) => {
            const isNew = row.id === 'new';
            const barnLabel = row.name.trim() || t`Chuồng mới`;
            const cowCount = row.cows;
            return (
              <div key={row.id} className="flex items-center gap-2">
                <span className="flex min-w-0 flex-1 items-center gap-1.5">
                  <span className="truncate font-semibold text-ink">{barnLabel}</span>
                  {isNew && (
                    <span className="shrink-0 text-[12px] font-semibold text-brand-ink">
                      · {t`mới`}
                    </span>
                  )}
                </span>
                <span className="shrink-0 font-bold text-brand-ink tabular-nums">
                  {t`${cowCount} con`}
                </span>
                {idx > 0 && (
                  <Tooltip label={isNew ? t`Bỏ chuồng mới` : t`Bỏ ${barnLabel}`}>
                    <button
                      type="button"
                      aria-label={isNew ? t`Bỏ chuồng mới` : t`Bỏ ${barnLabel}`}
                      onClick={() => {
                        if (isNew) onNewBarn(null);
                        else onMore(more.filter((id) => id !== row.id));
                      }}
                      className="inline-flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-ink-muted hover:bg-surface hover:text-ink"
                    >
                      <X className="h-3.5 w-3.5" aria-hidden />
                    </button>
                  </Tooltip>
                )}
              </div>
            );
          })}
        </div>
      )}

      {/* Option 1: pick additional empty barns */}
      {availableSpare.length > 0 && more.length < MAX_MORE_BARNS && shortCount > 0 && (
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="text-[12.5px] font-semibold text-ink-muted">{t`Chuồng trống:`}</span>
          {availableSpare.map((b) => {
            const name = b.name;
            const free = b.free;
            return (
              <button
                key={b.id}
                type="button"
                onClick={() => onMore([...more, b.id])}
                className="inline-flex h-7 cursor-pointer items-center gap-1 rounded-lg border border-line-strong bg-surface px-2.5 text-[12.5px] font-semibold text-ink hover:border-brand hover:text-brand-ink"
              >
                <Plus className="h-3.5 w-3.5" aria-hidden />
                <span>{t`${name} (${free})`}</span>
              </button>
            );
          })}
        </div>
      )}

      {/* Option 2: open a new barn in the same transaction */}
      {newBarn == null ? (
        shortCount > 0 && (
          <div>
            <button
              type="button"
              onClick={() => onNewBarn({ name: '', capacity: String(shortCount) })}
              className="inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-lg border border-line-strong bg-surface px-3 text-[13px] font-semibold text-brand-ink hover:bg-surface-sunken"
            >
              <Plus className="h-3.5 w-3.5" aria-hidden />
              {t`Tạo chuồng mới`}
            </button>
          </div>
        )
      ) : (
        <div className="flex flex-col gap-2 rounded-xl border border-line bg-surface p-3">
          <div className="flex items-center justify-between gap-2">
            <span className="text-[12.5px] font-semibold text-ink">{t`Tạo chuồng mới`}</span>
            <Tooltip label={t`Bỏ chuồng mới`}>
              <button
                type="button"
                aria-label={t`Bỏ chuồng mới`}
                onClick={() => onNewBarn(null)}
                className="inline-flex h-6 w-6 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink"
              >
                <X className="h-3.5 w-3.5" aria-hidden />
              </button>
            </Tooltip>
          </div>
          <div className="grid grid-cols-[minmax(0,1fr)_130px] gap-2">
            <div className="flex flex-col gap-1">
              <input
                id="self-intake-new-barn-name"
                type="text"
                value={newBarn.name}
                maxLength={150}
                aria-label={t`Tên chuồng mới`}
                aria-invalid={newBarnNameBad || undefined}
                onChange={(e) => onNewBarn({ ...newBarn, name: e.target.value })}
                placeholder={t`Nhập tên chuồng`}
                className={`h-9 rounded-lg border bg-surface px-2.5 text-[13.5px] font-semibold text-ink outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                  newBarnNameBad ? 'border-danger' : 'border-line-strong'
                }`}
              />
              {newBarnNameBad && (
                <span className="text-[12px] font-medium text-danger">{t`Nhập tên chuồng mới`}</span>
              )}
            </div>
            <div className="flex flex-col gap-1">
              <input
                id="self-intake-new-barn-capacity"
                type="text"
                inputMode="numeric"
                value={newBarn.capacity}
                aria-label={t`Sức chứa chuồng mới`}
                aria-invalid={newBarnCapBad || undefined}
                onChange={(e) =>
                  onNewBarn({ ...newBarn, capacity: e.target.value.replace(/\D/g, '').slice(0, 4) })
                }
                placeholder={t`Nhập sức chứa`}
                className={`h-9 rounded-lg border bg-surface px-2.5 text-[13.5px] font-semibold text-ink tabular-nums outline-none placeholder:font-normal placeholder:text-ink-placeholder focus:border-focus ${
                  newBarnCapBad ? 'border-danger' : 'border-line-strong'
                }`}
              />
              {newBarnCapBad && (
                <span className="text-[12px] font-medium text-danger">{t`Từ 1 đến 1.000`}</span>
              )}
            </div>
          </div>
        </div>
      )}

      {error && (
        <p role="alert" className="m-0 text-[12.5px] font-semibold text-danger">
          {error}
        </p>
      )}
    </div>
  );
};
