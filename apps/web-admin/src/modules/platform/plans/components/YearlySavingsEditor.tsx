import { useLingui } from '@lingui/react/macro';
import { AlertTriangle, Minus, Plus } from 'lucide-react';
import { useId } from 'react';
import { formatNumber, formatVnd } from '@/utils/format';
import type { FixedPeriodSavings, SavingsTarget, YearlyQuote } from '../fixedPlanModel';

interface Props {
  target: SavingsTarget | null;
  onChange: (target: SavingsTarget | null) => void;
  savings: FixedPeriodSavings | null;
  error?: YearlyQuote['error'];
}

const presetClass =
  'min-h-8 cursor-pointer rounded-lg border border-line bg-surface px-2 text-[13px] font-semibold text-ink transition-colors hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus aria-pressed:border-brand aria-pressed:bg-brand-soft aria-pressed:text-brand-ink';

export function YearlySavingsEditor({ target, onChange, savings, error }: Props) {
  const { t } = useLingui();
  const id = useId();
  const percent = target && 'percent' in target ? target.percent : '';
  const equivalent =
    savings?.hasSavings && savings.yearlyPriceVnd > 0
      ? savings.yearlySavingsVnd / savings.monthlyPriceVnd
      : null;
  const months =
    target && 'freeMonths' in target
      ? target.freeMonths
      : Number.isInteger(equivalent)
        ? String(equivalent)
        : '';
  const count = Number(months);
  const step = (delta: number) =>
    onChange({ freeMonths: String(Math.min(11, Math.max(0, count + delta))) });
  const paidMonths = 12 - count;
  const stepClass =
    'grid h-9 w-9 shrink-0 cursor-pointer place-items-center rounded-lg text-brand-ink hover:bg-brand-soft focus-visible:outline-2 focus-visible:outline-focus disabled:cursor-default disabled:opacity-35';
  const message =
    error === 'months'
      ? t`Nhập số tháng nguyên từ 0 đến 11.`
      : error === 'percent'
        ? t`Nhập từ 0 đến 99,99%, tối đa 2 chữ số thập phân.`
        : error === 'monthly'
          ? t`Nhập giá tháng lớn hơn 0 để tính giá năm.`
          : error === 'yearly'
            ? t`Giá năm phải từ 1 đến 999.999.999.999 đ.`
            : null;

  return (
    <div className="flex flex-col gap-3 px-4 py-3 text-[13px]">
      <div className="flex items-center justify-between gap-2">
        <label className="font-semibold text-ink" htmlFor={id}>
          {t`Tiết kiệm khi mua năm`}
        </label>
        <div className="relative w-24 shrink-0">
          <input
            id={id}
            inputMode="decimal"
            autoComplete="off"
            placeholder={formatNumber(savings?.savingsPercentRounded)}
            value={percent}
            onFocus={(event) => event.currentTarget.select()}
            onChange={(event) =>
              onChange(event.target.value ? { percent: event.target.value } : null)
            }
            aria-describedby={id + '-hint'}
            aria-invalid={error === 'percent'}
            className="h-9 w-full rounded-[9px] border border-line bg-surface-sunken pl-2 pr-7 text-right text-[14px] font-bold tabular-nums text-ink outline-none focus:border-brand focus:ring-2 focus:ring-brand/20 aria-invalid:border-danger"
          />
          <span
            aria-hidden
            className="pointer-events-none absolute inset-y-0 right-2.5 flex items-center font-semibold text-ink-muted"
          >
            %
          </span>
        </div>
      </div>
      <div className="grid grid-cols-3 gap-1.5">
        {['10', '15', '20'].map((value) => (
          <button
            type="button"
            key={value}
            aria-pressed={percent === value}
            onClick={() => onChange({ percent: value })}
            className={presetClass}
          >
            {value}%
          </button>
        ))}
      </div>
      <div className="flex items-center justify-between gap-2">
        <label className="font-semibold text-ink" htmlFor={id + '-months'}>
          {t`Số tháng tặng`}
        </label>
        <div className="flex shrink-0 items-center rounded-[9px] bg-surface-sunken ring-1 ring-inset ring-line focus-within:ring-brand">
          <button
            type="button"
            className={stepClass}
            onClick={() => step(-1)}
            aria-label={t`Giảm số tháng tặng`}
            disabled={!Number.isInteger(count) || count <= 0}
          >
            <Minus className="h-4 w-4" aria-hidden />
          </button>
          <input
            id={id + '-months'}
            inputMode="numeric"
            autoComplete="off"
            placeholder="—"
            value={months}
            onFocus={(event) => event.currentTarget.select()}
            onChange={(event) => onChange({ freeMonths: event.target.value })}
            aria-invalid={error === 'months'}
            aria-describedby={id + '-hint'}
            className="h-9 w-11 border-0 bg-transparent text-center text-sm font-bold tabular-nums text-ink outline-none aria-invalid:text-danger"
          />
          <button
            type="button"
            className={stepClass}
            onClick={() => step(1)}
            aria-label={t`Tăng số tháng tặng`}
            disabled={!Number.isInteger(count) || count >= 11}
          >
            <Plus className="h-4 w-4" aria-hidden />
          </button>
        </div>
      </div>
      <p id={id + '-hint'} className={`m-0 text-xs ${message ? 'text-danger' : 'text-ink-muted'}`}>
        {message ??
          (target && 'freeMonths' in target
            ? t`Trả tiền ${paidMonths} tháng, dùng đủ 12 tháng.`
            : target
              ? t`Giá năm tự cập nhật theo giá tháng. Nhập giá năm để tính thủ công.`
              : t`Nhập % hoặc số tháng tặng để tự tính giá năm.`)}
      </p>
      <div aria-live="polite" aria-atomic="true">
        {savings && savings.monthlyPriceVnd > 0 && savings.yearlyPriceVnd > 0 && (
          <div className="flex flex-col gap-1.5 rounded-xl bg-surface-sunken px-3 py-2.5 tabular-nums">
            <div className="flex flex-wrap items-baseline justify-between gap-x-2 text-ink-muted">
              <span>{t`Mua 12 tháng lẻ`}</span>
              <span>{formatVnd(savings.twelveMonthRetailVnd)}</span>
            </div>
            <div className="flex flex-wrap items-baseline justify-between gap-x-2 font-semibold text-ink">
              <span>{t`Giá cả năm`}</span>
              <span>{formatVnd(savings.yearlyPriceVnd)}</span>
            </div>
            <div className="flex flex-wrap items-baseline justify-between gap-x-2 text-ink-muted">
              <span>{t`Bình quân tháng`}</span>
              <span>{formatVnd(savings.monthlyEquivalentRoundedVnd)}</span>
            </div>
            {savings.hasSavings ? (
              <div className="mt-1 flex flex-wrap items-baseline justify-between gap-x-2 border-t border-line pt-2 font-semibold text-brand-ink">
                <span>{t`Tiết kiệm`}</span>
                <span>
                  {formatVnd(savings.yearlySavingsVnd)} ·{' '}
                  {formatNumber(savings.savingsPercentRounded)}%
                </span>
              </div>
            ) : (
              <div className="mt-1 flex items-start gap-2 border-t border-line pt-2 font-medium text-warning">
                <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden />
                <span>{t`Giá 12 tháng không rẻ hơn 12 × giá tháng — hệ thống sẽ ẩn nhãn tiết kiệm.`}</span>
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
