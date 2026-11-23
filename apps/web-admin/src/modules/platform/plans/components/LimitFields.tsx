import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { formatNumber } from '@/utils/format';
import { digits, isCapacity, LIMIT_KEYS, limitLabel, type LimitDraft } from '../planModel';

const fieldClass =
  'h-9 w-[132px] rounded-[9px] border-0 bg-surface-sunken px-3 text-right text-[14.5px] font-bold tabular-nums text-ink shadow-[inset_0_0_0_1px_var(--color-line)] outline-none placeholder:font-medium placeholder:text-ink-placeholder focus:bg-surface focus:shadow-[inset_0_0_0_1.5px_var(--color-brand),0_0_0_3px_color-mix(in_srgb,var(--color-brand)_14%,transparent)]';

/** The four limits as number fields on iOS grouped rows. Cattle and workers: blank = no limit. */
export const LimitFields: React.FC<{
  value: LimitDraft;
  onChange: (value: LimitDraft) => void;
  disabled?: boolean;
}> = ({ value, onChange, disabled }) => {
  const { t } = useLingui();
  return (
    <>
      {LIMIT_KEYS.map((key) => (
        <label
          key={key}
          className="flex min-h-12 items-center justify-between gap-4 px-4 py-1.5 text-[14.5px]"
        >
          <span className="shrink-0 text-ink-muted">{limitLabel(key)}</span>
          <input
            inputMode="numeric"
            value={value[key] === '' ? '' : formatNumber(Number(value[key]))}
            disabled={disabled}
            placeholder={isCapacity(key) ? t`Không giới hạn` : '0'}
            aria-label={limitLabel(key)}
            onChange={(e) => onChange({ ...value, [key]: digits(e.target.value) })}
            className={fieldClass}
          />
        </label>
      ))}
    </>
  );
};
