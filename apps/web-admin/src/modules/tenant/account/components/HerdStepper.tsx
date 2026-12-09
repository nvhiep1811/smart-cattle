import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { Minus, Plus } from 'lucide-react';
import { glassGroupClass, glassGroupItemClass } from '@/components/ui/classes';
import { formatNumber } from '@/utils/format';
import { COW_STEP, MAX_SELF_BUY_COWS } from '../accountModel';

/** "Xem giá cho − N con +": the herd size the prices are read for, in steps; sits in a green head band. */
export const HerdStepper: React.FC<{ cows: number; min: number; onChange: (cows: number) => void }> = ({
  cows,
  min,
  onChange,
}) => {
  const { t } = useLingui();
  const step = COW_STEP;
  const cowsText = formatNumber(cows);
  const item = `${glassGroupItemClass} cursor-pointer border-0 bg-transparent disabled:cursor-default disabled:opacity-40`;
  return (
    <span className="flex items-center gap-2 text-[13px] font-semibold text-white">
      {t`Xem giá cho`}
      <span className={glassGroupClass}>
        <button
          type="button"
          aria-label={t`Bớt ${step} con`}
          disabled={cows <= min}
          onClick={() => onChange(Math.max(min, cows - step))}
          className={item}
        >
          <Minus className="h-[18px] w-[18px]" aria-hidden />
        </button>
        <b className="min-w-[68px] text-center text-[14px] tabular-nums">{t`${cowsText} con`}</b>
        <button
          type="button"
          aria-label={t`Thêm ${step} con`}
          disabled={cows >= MAX_SELF_BUY_COWS}
          onClick={() => onChange(Math.min(MAX_SELF_BUY_COWS, cows + step))}
          className={item}
        >
          <Plus className="h-[18px] w-[18px]" aria-hidden />
        </button>
      </span>
    </span>
  );
};
