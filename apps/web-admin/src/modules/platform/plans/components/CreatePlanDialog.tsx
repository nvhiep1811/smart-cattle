import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useMemo } from 'react';
import { Pencil, Wand2 } from 'lucide-react';
import { ApiError } from '@/api/http';
import { createPlanDraft, type AdminPlan } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { TextField } from '@/components/ui/TextField';
import { controlClass } from '@/components/ui/classes';
import { closeDialog } from '@/components/ui/dialogActions';
import { cleanCode, codeFromName, codeProblem } from '../planModel';
import { usePlatformDialogDraft } from '@/hooks/useDialogDraft';

export const CreatePlanDialog: React.FC<{
  plans: AdminPlan[];
  onClose: () => void;
  onCreated: (plan: AdminPlan) => void;
}> = ({ plans, onClose, onCreated }) => {
  const draft = usePlatformDialogDraft('create-plan:new');
  const { t } = useLingui();
  const taken = useMemo(() => new Set(plans.map((p) => p.plan.code)), [plans]);
  const [name, setName] = draft.useField('name', '');
  const [typed, setTyped] = draft.useField<string | null>('typed', null);
  const code = typed ?? codeFromName(name);
  const problem = codeProblem(code, taken);
  const suggestion = problem?.suggestion;
  const valid = name.trim() !== '' && !problem;

  const create = useMutation({
    mutationFn: () => createPlanDraft({ code, name: name.trim() }),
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
            <span
              role="alert"
              className="flex items-center gap-2 text-[13px] font-semibold text-danger"
            >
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
      </div>
    </Dialog>
  );
};
