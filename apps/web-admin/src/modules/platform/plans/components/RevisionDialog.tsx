import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { ArrowRight, ShieldCheck, TriangleAlert } from 'lucide-react';
import type { AdminPlan } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';

// Design: "SmartCattle Super Admin" · A1 "Lưu hạn mức" — saving limits makes a new revision: farms that paid keep
// theirs, farms buying or renewing from now get the new one. The default plan applies to every farm at once.

export const RevisionDialog: React.FC<{
  plan: AdminPlan;
  pending: boolean;
  onClose: () => void;
  onSave: () => void;
}> = ({ plan, pending, onClose, onSave }) => {
  const { t } = useLingui();
  const rev = plan.policyRevision;
  const nextRev = rev + 1;
  const name = plan.plan.name;
  const isDefault = plan.plan.defaultPlan;
  return (
    <Dialog
      title={t`Lưu hạn mức ${name}`}
      size="sm"
      onClose={onClose}
      footer={
        <>
          <span className="flex-1" />
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            {t`Để sau`}
          </Button>
          <Button variant="brand" size="compact" disabled={pending} onClick={onSave}>
            {t`Lưu Bản ${nextRev}`}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <div className="flex items-center justify-center gap-4">
          <span className="flex w-[120px] flex-col items-center gap-0.5 rounded-xl bg-surface-sunken dark:bg-white/10 py-3">
            <span className="text-xs">{t`Hiện tại`}</span>
            <b className="text-xl">{t`Bản ${rev}`}</b>
          </span>
          <ArrowRight className="h-5 w-5 shrink-0 opacity-70" aria-hidden />
          <span className="flex w-[120px] flex-col items-center gap-0.5 rounded-xl bg-brand/40 py-3 ring-1 ring-inset ring-line dark:ring-white/25">
            <span className="text-xs">{t`Sau khi lưu`}</span>
            <b className="text-xl">{t`Bản ${nextRev}`}</b>
          </span>
        </div>
        <div className="flex items-center gap-3 rounded-xl bg-surface-sunken dark:bg-white/10 px-3.5 py-3">
          {isDefault ? (
            <TriangleAlert className="h-5 w-5 shrink-0" aria-hidden />
          ) : (
            <ShieldCheck className="h-5 w-5 shrink-0" aria-hidden />
          )}
          <span className="text-sm font-semibold leading-5">
            {isDefault
              ? t`Áp dụng ngay cho mọi trại đang dùng gói ${name}.`
              : t`Trại đã mua giữ Bản ${rev}. Trại mua hoặc gia hạn từ nay nhận Bản ${nextRev}.`}
          </span>
        </div>
      </div>
    </Dialog>
  );
};
