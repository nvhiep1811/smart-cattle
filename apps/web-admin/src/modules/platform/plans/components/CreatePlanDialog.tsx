import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useMemo } from 'react';
import { Pencil, Wand2 } from 'lucide-react';
import { ApiError } from '@/api/http';
import { createPlanDraft, updatePlanFormula, type AdminPlan } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Select } from '@/components/ui/Select';
import { TextField } from '@/components/ui/TextField';
import { controlClass } from '@/components/ui/classes';
import { closeDialog } from '@/components/ui/dialogActions';
import { formatVnd } from '@/utils/format';
import { cleanCode, codeFromName, codeProblem } from '../planModel';
import { useDialogDraft } from '@/hooks/useDialogDraft';

// Design: "SmartCattle Super Admin" · A4 Tạo gói — a name, a code that follows the name until the admin edits it
// (locked once the plan exists), and optionally the formula of a plan to start from. The price lives in the formula
// and the term is always 12 months, so neither is asked here. The plan is created as a draft: no farm sees it until
// it is published.

const NONE = '';

export const CreatePlanDialog: React.FC<{
  plans: AdminPlan[];
  /** "Đổi giá": start from this plan's name and formula. */
  from?: AdminPlan;
  onClose: () => void;
  onCreated: (plan: AdminPlan) => void;
}> = ({ plans, from, onClose, onCreated }) => {
  const draft = useDialogDraft(`create-plan:${from?.plan.id ?? 'new'}`);
  const { t } = useLingui();
  const taken = useMemo(() => new Set(plans.map((p) => p.plan.code)), [plans]);
  const [name, setName] = draft.useField('name', from?.plan.name ?? '');
  const [typed, setTyped] = draft.useField<string | null>('typed', () => {
    if (!from) return null;
    const baseCode = codeFromName(from.plan.name);
    const conflict = codeProblem(baseCode, new Set(plans.map((p) => p.plan.code)));
    return conflict?.suggestion ?? null;
  });
  const [base, setBase] = draft.useField('base', from?.plan.id ?? NONE);

  const code = typed ?? codeFromName(name);
  const problem = codeProblem(code, taken);
  const suggestion = problem?.suggestion;
  const withFormula = plans.filter((p) => p.formula);
  const copied = withFormula.find((p) => p.plan.id === base)?.formula ?? null;
  const valid = name.trim() !== '' && !problem;

  const create = useMutation({
    mutationFn: async () => {
      // A formula draft needs no price: the server prices it from the formula when it is published.
      const draft = await createPlanDraft({ code, name: name.trim() });
      if (!copied) return draft;
      return updatePlanFormula(draft.plan.id, draft.formulaRevision, copied);
    },
    onSuccess: (...args: Parameters<typeof onCreated>) => {
      draft.clear();
      onCreated(...args);
    },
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

        <div className="flex flex-col gap-1.5">
          <label htmlFor="plan-base" className="text-xs font-bold leading-4">
            {t`Sao chép công thức từ`}
          </label>
          <Select
            id="plan-base"
            value={base}
            onChange={setBase}
            options={[
              { value: NONE, label: t`Bắt đầu trống` },
              ...withFormula.map((p) => ({
                value: p.plan.id,
                label: p.plan.name,
                description: p.plan.code,
              })),
            ]}
          />
          {copied && (
            <span className="mt-1 flex items-center justify-between gap-3 rounded-xl bg-surface-sunken px-3.5 py-2.5 text-[13px] ring-1 ring-inset ring-line dark:bg-white/8 dark:ring-white/12">
              <span className="text-ink-muted">{t`Phí chung + tiền mỗi con`}</span>
              <b className="tabular-nums">{`${formatVnd(copied.baseFeeVnd)} + ${formatVnd(copied.perCowVnd)}`}</b>
            </span>
          )}
        </div>
      </div>
    </Dialog>
  );
};
