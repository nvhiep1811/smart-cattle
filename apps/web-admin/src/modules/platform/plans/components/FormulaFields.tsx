import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { IosSection } from '@/components/ui/IosPanel';
import { formatNumber, formatVnd } from '@/utils/format';
import type { FlagKey, FormulaDraft, FormulaErrors, NumberKey } from '../planFormulaDraft';
import { parseDecimal } from '../planFormulaDraft';
import { quotePlan, roundHalfUp, STAFF_STEP_COWS, type PlanFormula } from '../planFormulaModel';

// Design: canvas "Super Admin · cấu hình gói" — the right panel's editable groups (Giá, Chức năng, AI) as iOS grouped
// rows. The plan's name and description live outside the formula and are edited by the panel.

const inputClass =
  'h-9 min-w-0 rounded-[9px] border-0 bg-surface-sunken px-3 text-right text-[14.5px] font-bold tabular-nums text-ink shadow-[inset_0_0_0_1px_var(--color-line)] outline-none placeholder:font-medium placeholder:text-ink-placeholder focus:bg-surface focus:shadow-[inset_0_0_0_1.5px_var(--color-brand),0_0_0_3px_color-mix(in_srgb,var(--color-brand)_14%,transparent)] disabled:opacity-45 aria-invalid:shadow-[inset_0_0_0_1.5px_var(--color-danger)]';

const checkClass = 'h-[18px] w-[18px] shrink-0 cursor-pointer accent-brand disabled:cursor-default';

interface Ctx {
  draft: FormulaDraft;
  errors: FormulaErrors;
  disabled?: boolean;
  /** Messages the server sent for a field the page could not catch itself. */
  serverErrors?: Partial<Record<NumberKey, string>>;
  setNumber: (key: NumberKey, value: string) => void;
  setFlag: (key: FlagKey, value: boolean) => void;
}

/** Digits (and one comma for fractions) only, so a stray letter never reaches the draft. */
const clean = (v: string, decimal: boolean) =>
  (decimal ? v.replace(/[^\d,.]/g, '') : v.replace(/\D/g, '')).slice(0, 14);

const NumberInput: React.FC<
  Ctx & { name: NumberKey; label: string; width: string; decimal?: boolean; money?: boolean; off?: boolean }
> = ({ name, label, width, decimal, money, off, draft, errors, disabled, setNumber }) => (
  <input
    inputMode={decimal ? 'decimal' : 'numeric'}
    value={money && /^\d+$/.test(draft[name]) ? formatNumber(Number(draft[name])) : draft[name]}
    disabled={disabled || off}
    aria-label={label}
    aria-invalid={errors[name] ? true : undefined}
    placeholder="0"
    onChange={(e) => setNumber(name, clean(e.target.value, !!decimal))}
    className={inputClass}
    style={{ width }}
  />
);

const useErrorText = () => {
  const { t } = useLingui();
  return (e: FormulaErrors[NumberKey]) =>
    e === 'required'
      ? t`Nhập giá trị`
      : e === 'invalid'
        ? t`Nhập số hợp lệ`
        : e === 'min'
          ? t`Số quá nhỏ`
          : e === 'max'
            ? t`Số quá lớn`
            : '';
};

export const FormulaFields: React.FC<Ctx & { cows: number }> = (ctx) => {
  const { t } = useLingui();
  const { draft, errors, disabled, setFlag, cows } = ctx;
  const sayCode = useErrorText();
  const say = (key: NumberKey | undefined) =>
    (key && (sayCode(errors[key]) || ctx.serverErrors?.[key])) || '';
  const n = (key: NumberKey) => parseDecimal(draft[key]);
  const vnd = (v: number | null) => (v === null ? '—' : formatVnd(v));
  const count = (v: number | null) => (v === null ? '—' : formatNumber(v));
  const sample = (base: NumberKey, per: NumberKey) => {
    const b = n(base);
    const p = n(per);
    return b === null || p === null ? null : roundHalfUp(b + p * cows);
  };
  const cowsText = formatNumber(cows);
  const forCows = <span className="text-[12.5px] font-medium">{t`tính cho ${cowsText} con`}</span>;

  /** One line: what it is, where to type, and what it comes to for the herd shown. */
  const line = (
    key: string,
    label: string,
    input: React.ReactNode,
    result: React.ReactNode,
    error?: string,
  ) => (
    <div key={key} className="flex flex-col">
      <div className="grid min-h-[48px] grid-cols-[minmax(0,1fr)_120px_96px] items-center gap-2 px-4 py-1 text-[14px]">
        <span className="leading-snug text-ink-muted">{label}</span>
        <span className="flex items-center justify-end gap-1">{input}</span>
        <span className="text-right text-[14px] font-semibold tabular-nums text-ink">{result}</span>
      </div>
      {error && (
        <p role="alert" className="m-0 px-4 pb-2 text-right text-[12.5px] font-semibold text-danger">
          {error}
        </p>
      )}
    </div>
  );
  const field = (name: NumberKey, label: string, unit: string, opts?: { money?: boolean; decimal?: boolean; off?: boolean }) => (
    <>
      <NumberInput {...ctx} name={name} label={label} width={opts?.money ? '96px' : '64px'} {...opts} />
      <span className="w-7 text-[12px] text-ink-muted">{unit}</span>
    </>
  );
  const flag = (name: FlagKey, label: string) => (
    <label key={name} className="flex min-h-[48px] cursor-pointer items-center gap-2.5 px-4 py-1 text-[14px]">
      <input
        type="checkbox"
        className={checkClass}
        checked={draft[name]}
        disabled={disabled}
        onChange={(e) => setFlag(name, e.target.checked)}
      />
      <span className="font-semibold text-ink">{label}</span>
    </label>
  );
  const ai = (on: FlagKey, base: NumberKey, per: NumberKey, label: string, headUnit: string, unit: string, perUnit: string) => {
    const off = !draft[on];
    const total = count(sample(base, per));
    const perCowTotal = n(per) === null ? '—' : count(roundHalfUp(n(per)! * cows));
    return (
      <div key={on} className="divide-y divide-line">
        <label className="flex min-h-[48px] cursor-pointer items-center gap-2.5 px-4 py-1 text-[14px]">
          <input
            type="checkbox"
            className={checkClass}
            checked={draft[on]}
            disabled={disabled}
            onChange={(e) => setFlag(on, e.target.checked)}
          />
          <span className="min-w-0 flex-1 font-semibold text-ink">{label}</span>
          <b className={`whitespace-nowrap tabular-nums ${off ? 'text-ink-muted' : 'text-brand'}`}>
            {off ? t`Tắt` : `${total} ${headUnit}`}
          </b>
        </label>
        {line(`${on}-base`, t`Cho sẵn mỗi tháng`, field(base, `${label}: ${t`cố định`}`, unit, { decimal: true, off }), off ? '' : count(n(base)), off ? '' : say(base))}
        {line(`${on}-per`, t`Thêm cho mỗi con bò`, field(per, `${label}: ${t`mỗi con`}`, perUnit, { decimal: true, off }), off ? '' : perCowTotal, off ? '' : say(per))}
      </div>
    );
  };

  const baseFee = n('baseFeeVnd');
  const perCow = n('perCowVnd');
  const free = n('freeCows');
  const staffBase = n('staffBase');
  const staffExtra = n('staffPerStep');
  const staffAdded = staffExtra === null ? null : staffExtra * Math.floor(cows / STAFF_STEP_COWS);
  const staffTotal = staffBase === null || staffAdded === null ? null : staffBase + staffAdded;
  const freeValue = perCow === null || free === null ? null : perCow * Math.min(free, cows);
  const staffTotalText = count(staffTotal);
  const payCows = free === null ? null : Math.max(0, cows - free);
  const price = baseFee === null || perCow === null || payCows === null ? null : baseFee + perCow * payCows;
  const baseText = vnd(baseFee);
  const perText = vnd(perCow);
  const payText = count(payCows);
  const formulaText = price === null ? '' : t`${baseText} + ${perText} × ${payText} con`;
  const formulaTotal = price === null ? '—' : `= ${formatVnd(price)}`;

  return (
    <>
      <IosSection title={t`Giá một năm`} aside={forCows}>
        <div className="divide-y divide-line">
        {line('base', t`Phí chung của gói`, field('baseFeeVnd', t`Phí chung của gói`, '₫', { money: true }), vnd(baseFee), say('baseFeeVnd'))}
        {line(
          'per',
          t`Tiền mỗi con bò`,
          field('perCowVnd', t`Tiền mỗi con bò`, '₫', { money: true }),
          vnd(perCow === null ? null : perCow * cows),
          say('perCowVnd'),
        )}
        {line(
          'free',
          t`Số con không tính tiền`,
          field('freeCows', t`Số con không tính tiền`, t`con`),
          freeValue === null ? '—' : freeValue > 0 ? `− ${formatVnd(freeValue)}` : formatVnd(0),
          say('freeCows'),
        )}
        {line('step', t`Chủ trại chọn số con theo nấc`, field('stepCows', t`Chủ trại chọn số con theo nấc`, t`con`), '', say('stepCows'))}
        <div className="flex min-h-[48px] items-center justify-between gap-3 bg-brand-soft px-4 py-2 text-[13px] text-ink">
          <span className="tabular-nums">{formulaText}</span>
          <b className="whitespace-nowrap text-[14px] tabular-nums text-brand">{formulaTotal}</b>
        </div>
      </div>
      </IosSection>

      <IosSection title={t`Chủ trại được dùng`} aside={forCows}>
        <div className="divide-y divide-line">
        {line('staff', t`Nhân viên cho sẵn`, field('staffBase', t`Nhân viên cho sẵn`, t`người`), count(staffBase), say('staffBase'))}
        {line(
          'staffExtra',
          t`Thêm nhân viên cho mỗi ${STAFF_STEP_COWS} con`,
          field('staffPerStep', t`Thêm nhân viên cho mỗi ${STAFF_STEP_COWS} con`, t`người`),
          staffAdded === null ? '—' : `+ ${formatNumber(staffAdded)}`,
          say('staffPerStep'),
        )}
        {line('staffTotal', t`Tổng nhân viên`, null, t`${staffTotalText} người`)}
        {line('farms', t`Số trại được tạo`, field('farms', t`Số trại được tạo`, t`trại`), count(n('farms')), say('farms'))}
        {flag('fcrReport', t`Báo cáo tăng trọng & FCR`)}
        {flag('lotProfit', t`Lời lỗ theo lô`)}
      </div>
      </IosSection>

      <IosSection title={t`Lượt AI mỗi tháng`} aside={forCows}>
        <div className="divide-y divide-line">
        {ai('scanOn', 'scanBase', 'scanPerCow', t`Quét da AI`, t`ảnh quét`, t`ảnh`, t`ảnh/con`)}
        {ai('botOn', 'botBase', 'botPerCow', t`Trợ lý AI`, t`câu hỏi`, t`câu`, t`câu/con`)}
      </div>
      </IosSection>
    </>
  );
};

/** The pinned total above the footer buttons: price for N cows, and the per-month reading. */
export const FormulaTotal: React.FC<{
  formula: PlanFormula | null;
  cows: number;
}> = ({ formula, cows }) => {
  const { t } = useLingui();
  const quote = formula && safeQuote(formula, cows);
  const monthly = quote && quote.priceVnd > 0 ? Math.round(quote.priceVnd / 12 / 1000) * 1000 : null;
  const monthlyText = monthly === null ? '' : formatVnd(monthly);
  return (
    <div className="flex shrink-0 items-center justify-between gap-3 border-t border-line px-4 pt-3.5">
      <span className="flex flex-col gap-0.5">
        <span className="text-[13px] text-ink-muted">{t`Tổng giá cho ${cows} con`}</span>
        {monthly !== null && (
          <span className="text-[12.5px] tabular-nums text-ink-muted">{t`≈ ${monthlyText} / tháng`}</span>
        )}
      </span>
      <span className="flex items-baseline gap-1 whitespace-nowrap">
        <b className="text-2xl tabular-nums text-brand">{quote ? formatVnd(quote.priceVnd) : '—'}</b>
        <span className="text-[13px] text-ink-muted">{t`/ năm`}</span>
      </span>
    </div>
  );
};

const safeQuote = (f: PlanFormula, cows: number) => {
  try {
    return quotePlan(f, cows);
  } catch {
    return null;
  }
};
