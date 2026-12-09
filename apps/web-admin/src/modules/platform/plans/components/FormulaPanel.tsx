import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useMemo, useState } from 'react';
import { ChevronLeft, ChevronRight, CreditCard, Pencil } from 'lucide-react';
import { ApiError } from '@/api/http';
import { changePlanStatus, updatePlanFormula, type AdminPlan } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { glassGroupClass, glassGroupItemClass, iconButtonClass } from '@/components/ui/classes';
import { useConfirm } from '@/components/ui/useConfirm';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import {
  draftOfFormula,
  EMPTY_FORMULA,
  formulaFromDraft,
  NUMBER_KEYS,
  sameFormula,
  type FlagKey,
  type FormulaDraft,
  type NumberKey,
} from '../planFormulaDraft';
import type { PlanFormula } from '../planFormulaModel';
import { FormulaFields, FormulaTotal } from './FormulaFields';
import { RenamePlanDialog } from './RenamePlanDialog';

// Design: canvas "Super Admin · cấu hình gói" — the picked plan on the right, the only place a formula is edited.
// Name, price groups, features, the two AI groups, the pinned total for N cows, then Huỷ / Lưu thành Bản N.

export const FormulaPanel: React.FC<{
  plan: AdminPlan;
  /** The herd size the price list is viewed at, shared with the cards on the left. */
  cows: number;
  position: string;
  onPrev?: () => void;
  onNext?: () => void;
  /** The formula being typed (null while a field is invalid, undefined when not editing), so the card follows. */
  onEditing: (formula: PlanFormula | null | undefined) => void;
  onChanged: () => Promise<unknown>;
}> = ({ plan, cows, position, onPrev, onNext, onEditing, onChanged }) => {
  const { t } = useLingui();
  const p = plan.plan;
  const saved = plan.formula ?? EMPTY_FORMULA;
  const [draft, setDraft] = useState<FormulaDraft>(() => draftOfFormula(saved));
  const [serverErrors, setServerErrors] = useState<Partial<Record<NumberKey, string>>>({});
  const [renaming, setRenaming] = useState(false);
  const [confirmElement, ask] = useConfirm();
  // A draft (never on sale) whose formula is saved can be put on the price list.
  const isDraft = plan.status !== 'ACTIVE' && !p.defaultPlan;

  const parsed = useMemo(() => formulaFromDraft(draft), [draft]);
  const dirty = !parsed.formula || !sameFormula(parsed.formula, saved) || !plan.formula;
  const touchedErrors = Object.keys(parsed.errors).length + Object.keys(serverErrors).length;

  const change = (next: FormulaDraft) => {
    setDraft(next);
    setServerErrors({});
    onEditing(formulaFromDraft(next).formula);
  };

  const save = useMutation({
    mutationFn: () => updatePlanFormula(p.id, plan.formulaRevision, parsed.formula!),
    onSuccess: () => {
      onEditing(undefined);
    },
    onError: (e) => {
      if (e instanceof ApiError && e.status === 400 && e.data && typeof e.data === 'object') {
        const found: Partial<Record<NumberKey, string>> = {};
        for (const [key, message] of Object.entries(e.data as Record<string, string>)) {
          const field = key.replace(/^formula\./, '') as NumberKey;
          if (NUMBER_KEYS.includes(field)) found[field] = message;
        }
        setServerErrors(found);
      }
    },
    onSettled: () => onChanged(),
  });

  const publish = useMutation({
    mutationFn: () => changePlanStatus(p.id, plan.version, 'ACTIVE'),
    onError: (e) => {
      if (e instanceof ApiError && e.status === 400 && e.data && typeof e.data === 'object') {
        const found: Partial<Record<NumberKey, string>> = {};
        for (const [key, message] of Object.entries(e.data as Record<string, string>)) {
          const field = key.replace(/^formula\./, '') as NumberKey;
          if (NUMBER_KEYS.includes(field)) found[field] = message;
        }
        setServerErrors(found);
      }
    },
    onSettled: () => onChanged(),
  });

  const askPublish = async () => {
    const name = p.name;
    const ok = await ask({
      title: t`Phát hành ${name}?`,
      body: t`Gói lên bảng giá, chủ trại thấy và mua được ngay.`,
      confirm: t`Phát hành`,
    });
    if (ok) publish.mutate();
  };

  const cancel = () => {
    setDraft(draftOfFormula(saved));
    setServerErrors({});
    onEditing(undefined);
    save.reset();
  };

  const failed = save.error ?? publish.error;
  const failure =
    failed instanceof ApiError && failed.status === 409
      ? t`Gói vừa đổi ở nơi khác. Đã tải lại, xem rồi thử lại.`
      : failed && !Object.keys(serverErrors).length
        ? failed instanceof ApiError && failed.status === 400
          ? t`Công thức chưa hợp lệ, sửa rồi phát hành lại.`
          : t`Không lưu được, thử lại.`
        : '';
  const nextRevision = plan.formulaRevision + 1;

  return (
    <>
      <CarePanelHeader
        tile={<CreditCard className="h-[22px] w-[22px]" aria-hidden />}
        title={p.name}
        sub={p.code}
        actions={
          <span className={glassGroupClass}>
            <button
              type="button"
              aria-label={t`Gói trước`}
              disabled={!onPrev}
              onClick={onPrev}
              className={`${glassGroupItemClass} cursor-pointer border-0 bg-transparent disabled:cursor-default disabled:opacity-40`}
            >
              <ChevronLeft className="h-[18px] w-[18px]" aria-hidden />
            </button>
            <span className="px-1 text-[12.5px] font-bold tabular-nums">{position}</span>
            <button
              type="button"
              aria-label={t`Gói sau`}
              disabled={!onNext}
              onClick={onNext}
              className={`${glassGroupItemClass} cursor-pointer border-0 bg-transparent disabled:cursor-default disabled:opacity-40`}
            >
              <ChevronRight className="h-[18px] w-[18px]" aria-hidden />
            </button>
          </span>
        }
      />

      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto p-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <IosSection title={t`Gói`}>
          <div className="flex min-h-12 items-center justify-between gap-3 py-1.5 pl-4 pr-2 text-[14.5px]">
            <span className="shrink-0 text-ink-muted">{t`Tên gói`}</span>
            <span className="flex min-w-0 items-center gap-1">
              <b className="truncate font-semibold text-ink">{p.name}</b>
              <button
                type="button"
                aria-label={t`Đổi tên gói`}
                onClick={() => setRenaming(true)}
                className={iconButtonClass}
              >
                <Pencil className="h-4 w-4" aria-hidden />
              </button>
            </span>
          </div>
          <IosRow label={t`Mã`}>
            <span className="tracking-[.04em]">{p.code}</span>
          </IosRow>
        </IosSection>

        <FormulaFields
          cows={cows}
          draft={draft}
          errors={parsed.errors}
          serverErrors={serverErrors}
          disabled={save.isPending}
          setNumber={(key, value) => change({ ...draft, [key]: value })}
          setFlag={(key: FlagKey, value) => change({ ...draft, [key]: value })}
        />
      </div>

      <FormulaTotal formula={parsed.formula} cows={cows} />

      {(failure || touchedErrors > 0) && (
        <p role="alert" className="m-0 shrink-0 px-4 pt-2 text-[13px] font-semibold text-danger">
          {failure || t`Còn ${touchedErrors} chỗ cần sửa`}
        </p>
      )}

      <footer className="grid shrink-0 grid-cols-[120px_minmax(0,1fr)] gap-3 p-4 pt-3">
        <Button variant="secondary" size="compact" disabled={!dirty || save.isPending} onClick={cancel}>
          {t`Huỷ`}
        </Button>
        {isDraft && !dirty ? (
          <Button variant="brand" size="compact" disabled={publish.isPending} onClick={() => void askPublish()}>
            {publish.isPending ? t`Đang phát hành…` : t`Phát hành`}
          </Button>
        ) : (
          <Button
            variant="brand"
            size="compact"
            disabled={!dirty || !parsed.formula || save.isPending}
            onClick={() => save.mutate()}
          >
            {t`Lưu thành Bản ${nextRevision}`}
          </Button>
        )}
      </footer>
      {confirmElement}

      {renaming && (
        <RenamePlanDialog
          plan={plan}
          onClose={() => setRenaming(false)}
          onRenamed={() => {
            setRenaming(false);
            void onChanged();
          }}
        />
      )}
    </>
  );
};
