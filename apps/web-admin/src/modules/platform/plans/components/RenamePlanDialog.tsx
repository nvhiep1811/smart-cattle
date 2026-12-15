import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React from 'react';
import { ApiError } from '@/api/http';
import { renamePlan, type AdminPlan } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { TextField } from '@/components/ui/TextField';
import { closeDialog } from '@/components/ui/dialogActions';
import { usePlatformDialogDraft } from '@/hooks/useDialogDraft';

// A plan on sale keeps its price, code and limits; only the name farm owners read changes, at once, on every card.
// Orders already placed keep the name they were placed with.

export const RenamePlanDialog: React.FC<{
  plan: AdminPlan;
  onClose: () => void;
  onRenamed: () => void;
}> = ({ plan, onClose, onRenamed }) => {
  const draft = usePlatformDialogDraft(`rename-plan:${plan.plan.id}`);
  const { t } = useLingui();
  const [name, setName] = draft.useField('name', plan.plan.name);
  const trimmed = name.trim();
  const rename = useMutation({
    mutationFn: () => renamePlan(plan.plan.id, plan.version, trimmed),
    onSuccess: (...args: Parameters<typeof onRenamed>) => {
      draft.clear();
      onRenamed(...args);
    },
  });
  const valid = trimmed !== '' && trimmed !== plan.plan.name;
  const error = rename.error
    ? rename.error instanceof ApiError && rename.error.status === 409
      ? t`Gói vừa đổi ở nơi khác. Đóng lại rồi thử lần nữa.`
      : rename.error.message
    : undefined;

  return (
    <Dialog
      title={t`Đổi tên gói`}
      size="sm"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        if (valid && !rename.isPending) rename.mutate();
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
            disabled={!valid || rename.isPending}
          >
            {t`Lưu tên`}
          </Button>
        </>
      }
    >
      <TextField
        id="plan-rename"
        label={t`Tên gói`}
        placeholder={t`Nhập tên gói`}
        value={name}
        maxLength={150}
        hint={t`Giá, mã và hạn mức giữ nguyên. Chủ trại thấy tên mới ngay.`}
        onChange={(e) => setName(e.target.value)}
        className="[&_input]:h-11 [&_input]:px-3.5"
      />
    </Dialog>
  );
};
