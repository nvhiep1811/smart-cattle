import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useMemo, useState } from 'react';
import { Pencil, Wand2 } from 'lucide-react';
import { ApiError } from '@/api/http';
import { createPlanDraft, updatePlanPolicy, type AdminPlan } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Select } from '@/components/ui/Select';
import { TextField } from '@/components/ui/TextField';
import { controlClass } from '@/components/ui/classes';
import { closeDialog } from '@/components/ui/dialogActions';
import { formatNumber } from '@/utils/format';
import {
  cleanCode,
  codeFromName,
  codeProblem,
  digits,
  limitsOf,
  limitText,
  periodText,
  PERIODS,
  policyOf,
} from '../planModel';

// Design: "SmartCattle Super Admin" · A4 Tạo gói — a name, a code that follows the name until the admin edits it
// (locked once the plan exists), a price and period, and optionally the limits of a plan to start from. The plan is
// created as a draft: no farm sees it until it is published.

const NONE = '';

export const CreatePlanDialog: React.FC<{
  plans: AdminPlan[];
  /** "Đổi giá": start from this plan's name, period and limits. */
  from?: AdminPlan;
  onClose: () => void;
  onCreated: (plan: AdminPlan) => void;
}> = ({ plans, from, onClose, onCreated }) => {
  const { t } = useLingui();
  const taken = useMemo(() => new Set(plans.map((p) => p.plan.code)), [plans]);
  const [name, setName] = useState(from?.plan.name ?? '');
  const [typed, setTyped] = useState<string | null>(() => {
    if (!from) return null;
    const baseCode = codeFromName(from.plan.name);
    const conflict = codeProblem(baseCode, new Set(plans.map((p) => p.plan.code)));
    return conflict?.suggestion ?? null;
  });
  const [price, setPrice] = useState('');
  const [months, setMonths] = useState(from?.plan.billingPeriodMonths ?? 1);
  const [base, setBase] = useState(from?.plan.id ?? NONE);

  const code = typed ?? codeFromName(name);
  const problem = codeProblem(code, taken);
  const suggestion = problem?.suggestion;
  const withLimits = plans.filter((p) => p.policy);
  const copy = withLimits.find((p) => p.plan.id === base);
  const copied = copy ? limitsOf(copy) : null;
  const valid = name.trim() !== '' && !problem && Number(price) >= 1;

  const create = useMutation({
    mutationFn: async () => {
      const draft = await createPlanDraft({
        code,
        name: name.trim(),
        price: Number(price),
        billingPeriodMonths: months,
      });
      if (!copied) return draft;
      const policy = await updatePlanPolicy(draft.plan.id, draft.version, policyOf(copied));
      return { ...draft, version: policy.planVersion };
    },
    onSuccess: onCreated,
  });

  const error = create.error
    ? create.error instanceof ApiError && create.error.status === 409
      ? t`Mã ${code} vừa được dùng. Chọn mã khác.`
      : create.error.message
    : undefined;

  return (
    <Dialog
      title={t`Tạo gói`}
      description={t`Gói mới là nháp, chưa trại nào thấy cho tới khi phát hành.`}
      size="md"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        if (valid && !create.isPending) create.mutate();
      }}
      onClose={onClose}
      footer={
        <>
          {error && (
            <p role="alert" className="m-0 min-w-0 flex-1 text-[13px] font-semibold">
              {error}
            </p>
          )}
          <span className="flex-1" />
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            {t`Huỷ`}
          </Button>
          <Button
            type="submit"
            variant="brand"
            size="compact"
            disabled={!valid || create.isPending}
          >
            {t`Tạo nháp`}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-5">
        <TextField
          id="plan-name"
          label={t`Tên gói`}
          placeholder={t`Nhập tên gói`}
          value={name}
          maxLength={150}
          onChange={(e) => setName(e.target.value)}
          className="[&_input]:h-11 [&_input]:px-3.5"
        />

        <div className="flex flex-col gap-1.5">
          <span className="flex items-baseline justify-between text-xs font-bold leading-4">
            <span>{t`Mã gói`}</span>
            <span className="font-medium opacity-70">{t`Không đổi được sau khi tạo`}</span>
          </span>
          {typed === null ? (
            <div className="flex h-11 items-center gap-2 rounded-xl bg-surface-sunken dark:bg-white/8 px-3.5 ring-1 ring-inset ring-line dark:ring-white/15">
              <b className="min-w-0 flex-1 truncate tracking-[.04em]">{code || '—'}</b>
              <span className="text-xs opacity-70">{t`Theo tên`}</span>
              <button
                type="button"
                aria-label={t`Sửa mã`}
                title={t`Sửa mã`}
                onClick={() => setTyped(codeFromName(name))}
                className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent hover:bg-line dark:hover:bg-white/12"
              >
                <Pencil className="h-4 w-4" aria-hidden />
              </button>
            </div>
          ) : (
            <div className="flex gap-2">
              <input
                value={typed}
                maxLength={50}
                autoCapitalize="characters"
                spellCheck={false}
                aria-label={t`Mã gói`}
                placeholder={t`Nhập mã gói`}
                aria-invalid={!!problem}
                onChange={(e) => setTyped(cleanCode(e.target.value))}
                className={`${controlClass} h-11 px-3.5 tracking-[.04em]`}
              />
              <Button
                variant="secondary"
                size="compact"
                className="h-11!"
                icon={<Wand2 className="h-4 w-4" aria-hidden />}
                onClick={() => setTyped(null)}
              >
                {t`Theo tên`}
              </Button>
            </div>
          )}
          {problem && code && (
            <span role="alert" className="flex items-center gap-2 text-[13px] font-semibold text-danger">
              {problem.error}
              {suggestion && (
                <button
                  type="button"
                  onClick={() => setTyped(suggestion)}
                  className="cursor-pointer rounded-md border-0 bg-surface-sunken dark:bg-white/14 px-2 py-0.5 text-[12.5px] font-bold text-ink hover:bg-line dark:text-white dark:hover:bg-white/22"
                >
                  {t`Dùng ${suggestion}`}
                </button>
              )}
            </span>
          )}
        </div>

        <div className="grid grid-cols-[minmax(0,1fr)_160px] gap-3">
          <TextField
            id="plan-price"
            label={t`Giá`}
            inputMode="numeric"
            value={price ? formatNumber(Number(price)) : ''}
            placeholder="0"
            onChange={(e) => setPrice(digits(e.target.value))}
            trailing={<span className="text-sm opacity-70">₫</span>}
            className="[&_input]:h-11 [&_input]:px-3.5"
          />
          <div className="flex flex-col gap-1.5">
            <label htmlFor="plan-period" className="text-xs font-bold leading-4">
              {t`Chu kỳ`}
            </label>
            <Select
              id="plan-period"
              value={String(months)}
              onChange={(v) => setMonths(Number(v))}
              options={PERIODS.map((m) => ({ value: String(m), label: periodText(m) }))}
              className="h-11!"
            />
          </div>
        </div>

        <div className="flex flex-col gap-1.5">
          <label htmlFor="plan-base" className="text-xs font-bold leading-4">
            {t`Sao chép hạn mức từ`}
          </label>
          <Select
            id="plan-base"
            value={base}
            onChange={setBase}
            options={[
              { value: NONE, label: t`Không, đặt sau` },
              ...withLimits.map((p) => ({
                value: p.plan.id,
                label: p.plan.name,
                description: p.plan.code,
              })),
            ]}
          />
          {copied && (
            <span className="mt-1 grid grid-cols-4 overflow-hidden rounded-xl bg-surface-sunken dark:bg-white/8 ring-1 ring-inset ring-line dark:ring-white/12 [&>*+*]:border-l [&>*+*]:border-line dark:[&>*+*]:border-white/12">
              {(
                [
                  [limitText(copied.activeCattle, formatNumber), t`bò`],
                  [limitText(copied.workerSeats, formatNumber), t`nhân viên`],
                  [formatNumber(copied.aiAgentMonthly), t`trợ lý AI`],
                  [formatNumber(copied.aiVisionMonthly), t`quét bệnh`],
                ] as const
              ).map(([v, l]) => (
                <span key={l} className="flex flex-col items-center gap-0.5 py-2.5">
                  <b className="text-[15px] tabular-nums">{v}</b>
                  <span className="text-[11.5px] opacity-75">{l}</span>
                </span>
              ))}
            </span>
          )}
        </div>
      </div>
    </Dialog>
  );
};
