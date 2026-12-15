import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useMemo, useState } from 'react';
import { ChevronLeft, ChevronRight, CreditCard, Pencil } from 'lucide-react';
import { ApiError } from '@/api/http';
import { changePlanStatus, updateFixedPricing, type AdminPlan } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { glassGroupClass, glassGroupItemClass, iconButtonClass } from '@/components/ui/classes';
import { Select } from '@/components/ui/Select';
import { useConfirm } from '@/components/ui/useConfirm';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import {
  computePeriodSavings,
  parseFixedDraft,
  quoteYearlyPrice,
  type SavingsTarget,
  type FixedPlanDraft,
  type PeriodStatus,
} from '../fixedPlanModel';
import { YearlySavingsEditor } from './YearlySavingsEditor';
import { RenamePlanDialog } from './RenamePlanDialog';

const initialDraft = (plan: AdminPlan): FixedPlanDraft => {
  const cfg = plan.fixedConfig;
  const pol = cfg?.fixedPolicy;
  const isDefault = plan.plan.defaultPlan;
  return {
    tierRank: cfg?.tierRank != null ? String(cfg.tierRank) : isDefault ? '0' : '1',
    monthlyPriceVnd: String(cfg?.monthly?.priceVnd ?? (isDefault ? 0 : '')),
    monthlyStatus: (cfg?.monthly?.status ?? (isDefault ? 'ACTIVE' : 'DRAFT')) as PeriodStatus,
    yearlyPriceVnd: String(cfg?.yearly?.priceVnd ?? (isDefault ? 0 : '')),
    yearlyStatus: (cfg?.yearly?.status ?? (isDefault ? 'ACTIVE' : 'DRAFT')) as PeriodStatus,
    scanOn: pol?.scanOn ?? true,
    aiVisionWindowLimit: String(pol?.aiVisionWindowLimit ?? (isDefault ? 20 : 200)),
    botOn: pol?.botOn ?? true,
    aiAgentWindowLimit: String(pol?.aiAgentWindowLimit ?? (isDefault ? 10 : 50)),
    aiWindowHours: String(pol?.aiWindowHours ?? 5),
    fcrReport: pol?.fcrReport ?? !isDefault,
    lotProfit: pol?.lotProfit ?? !isDefault,
    prioritySupport: pol?.prioritySupport ?? false,
  };
};

export const FixedPlanPanel: React.FC<{
  plan: AdminPlan;
  position: string;
  onPrev?: () => void;
  onNext?: () => void;
  onChanged: () => Promise<unknown>;
}> = ({ plan, position, onPrev, onNext, onChanged }) => {
  const { t } = useLingui();
  const p = plan.plan;
  const cfg = plan.fixedConfig;
  const [draft, setDraft] = useState<FixedPlanDraft>(() => initialDraft(plan));
  const [target, setTarget] = useState<SavingsTarget | null>(null);
  const [renaming, setRenaming] = useState(false);
  const [confirmElement, ask] = useConfirm();

  // Keep the manual price intact while previewing a target. Only the final VND price is saved.
  const quote = target && quoteYearlyPrice(draft.monthlyPriceVnd, target);
  const pricedDraft = quote ? { ...draft, yearlyPriceVnd: String(quote.priceVnd ?? '') } : draft;
  const parsed = parseFixedDraft(pricedDraft, p.defaultPlan);
  const { monthlyPriceVnd, yearlyPriceVnd } = parsed;
  const validPrices = !parsed.errors.monthlyPriceVnd && !parsed.errors.yearlyPriceVnd;
  const savings = useMemo(
    () =>
      validPrices && monthlyPriceVnd !== null && yearlyPriceVnd !== null
        ? computePeriodSavings(monthlyPriceVnd, yearlyPriceVnd)
        : null,
    [validPrices, monthlyPriceVnd, yearlyPriceVnd],
  );

  const expectedRevision = cfg?.fixedPolicyRevision ?? 0;
  const isFixedAlready = cfg?.pricingModel === 'FIXED_PERIOD';
  const dirty =
    Boolean(quote?.error) || JSON.stringify(pricedDraft) !== JSON.stringify(initialDraft(plan));
  const isDraftPlan = plan.status !== 'ACTIVE' && !p.defaultPlan;

  const save = useMutation({
    mutationFn: () =>
      updateFixedPricing(p.id, {
        expectedRevision,
        tierRank: parsed.tierRank,
        switchToFixedModel: !isFixedAlready,
        monthly: { priceVnd: parsed.monthlyPriceVnd!, status: draft.monthlyStatus },
        yearly: { priceVnd: parsed.yearlyPriceVnd!, status: draft.yearlyStatus },
        policy: parsed.policy!,
      }),
    onSettled: () => onChanged(),
  });

  const publish = useMutation({
    mutationFn: () => changePlanStatus(p.id, plan.version, 'ACTIVE'),
    onSettled: () => onChanged(),
  });

  const askPublish = async () => {
    const name = p.name;
    const ok = await ask({
      title: t`Phát hành ${name}?`,
      body: t`Gói sẽ xuất hiện trên bảng giá công khai với các kỳ đang bật.`,
      confirm: t`Phát hành`,
    });
    if (ok) publish.mutate();
  };

  const errorCount = Object.keys(parsed.errors).length;
  const failed = save.error ?? publish.error;
  const failure =
    failed instanceof ApiError && failed.status === 409
      ? t`Gói vừa đổi ở nơi khác. Đã tải lại, kiểm tra rồi thử lại.`
      : failed
        ? t`Không lưu được cấu hình gói, kiểm tra giá và quyền lợi rồi thử lại.`
        : '';

  const inputClass =
    'h-9 min-w-0 rounded-[9px] border-0 bg-surface-sunken px-3 text-right text-[14px] font-bold tabular-nums text-ink shadow-[inset_0_0_0_1px_var(--color-line)] outline-none focus:bg-surface focus:shadow-[inset_0_0_0_1.5px_var(--color-brand)] disabled:opacity-45 aria-invalid:shadow-[inset_0_0_0_1.5px_var(--color-danger)]';
  const statusOptions = [
    { value: 'DRAFT', label: t`Nháp` },
    { value: 'ACTIVE', label: t`Đang bán` },
    { value: 'DISABLED', label: t`Tạm tắt` },
  ] satisfies { value: PeriodStatus; label: string }[];
  const periods = [
    {
      label: t`Gói 1 tháng`,
      priceLabel: t`Giá 1 tháng (VND)`,
      statusLabel: t`Trạng thái kỳ 1 tháng`,
      priceKey: 'monthlyPriceVnd',
      statusKey: 'monthlyStatus',
    },
    {
      label: t`Gói 12 tháng`,
      priceLabel: t`Giá 12 tháng (VND)`,
      statusLabel: t`Trạng thái kỳ 12 tháng`,
      priceKey: 'yearlyPriceVnd',
      statusKey: 'yearlyStatus',
    },
  ] as const;
  const checkClass =
    'h-[18px] w-[18px] shrink-0 cursor-pointer accent-brand disabled:cursor-default';

  const nextRevision = expectedRevision + 1;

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
        <IosSection title={t`Thông tin gói`}>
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
          <IosRow label={t`Thứ bậc gói (tier)`}>
            <input
              type="text"
              inputMode="numeric"
              aria-label={t`Thứ bậc gói`}
              aria-invalid={Boolean(parsed.errors.tierRank)}
              value={draft.tierRank}
              onChange={(e) => setDraft({ ...draft, tierRank: e.target.value })}
              className="w-20 rounded-lg border border-border-subtle bg-surface-subtle px-2.5 py-1.5 text-right text-[14px] font-semibold tabular-nums text-ink outline-none focus:border-brand"
            />
          </IosRow>
        </IosSection>

        <IosSection title={t`Giá cố định theo kỳ (VND)`}>
          {periods.map(({ label, priceKey, priceLabel, statusKey, statusLabel }) => (
            <div key={priceKey} className="@container px-4 py-2.5">
              <div className="grid grid-cols-[minmax(0,1fr)_7.5rem] items-center gap-2 @min-[22rem]:grid-cols-[1fr_8rem_7.5rem]">
                <span className="col-span-full text-[14.5px] text-ink-muted @min-[22rem]:col-span-1">
                  {label}
                </span>
                <input
                  type="text"
                  inputMode="numeric"
                  aria-label={priceLabel}
                  aria-invalid={Boolean(parsed.errors[priceKey])}
                  disabled={p.defaultPlan}
                  value={pricedDraft[priceKey]}
                  onChange={(e) => {
                    if (priceKey === 'yearlyPriceVnd') setTarget(null);
                    setDraft({ ...draft, [priceKey]: e.target.value });
                  }}
                  className={`${inputClass} w-full`}
                />
                <Select<PeriodStatus>
                  aria-label={statusLabel}
                  value={draft[statusKey]}
                  onChange={(status) => setDraft({ ...draft, [statusKey]: status })}
                  options={statusOptions}
                  align="end"
                  size="sm"
                  className="h-9! w-full"
                />
              </div>
            </div>
          ))}
          {!p.defaultPlan && (
            <YearlySavingsEditor
              target={target}
              onChange={setTarget}
              savings={savings}
              error={quote?.error}
            />
          )}
        </IosSection>

        <IosSection title={t`Lượt AI dùng chung theo khung giờ`}>
          <IosRow label={t`Độ dài khung (giờ)`}>
            <input
              type="text"
              inputMode="numeric"
              aria-label={t`Độ dài khung AI`}
              aria-invalid={Boolean(parsed.errors.aiWindowHours)}
              value={draft.aiWindowHours}
              onChange={(e) => setDraft({ ...draft, aiWindowHours: e.target.value })}
              className="w-20 rounded-lg border border-border-subtle bg-surface-subtle px-2.5 py-1.5 text-right text-[14px] font-semibold tabular-nums text-ink outline-none focus:border-brand"
            />
          </IosRow>
          <IosRow label={t`Bật AI Chẩn đoán da`}>
            <input
              type="checkbox"
              checked={draft.scanOn}
              onChange={(e) => setDraft({ ...draft, scanOn: e.target.checked })}
              aria-label={t`Bật AI Chẩn đoán da`}
              className={checkClass}
            />
          </IosRow>
          {draft.scanOn && (
            <IosRow label={t`Lượt Vision / khung`}>
              <input
                type="text"
                inputMode="numeric"
                aria-label={t`Lượt Vision mỗi khung`}
                aria-invalid={Boolean(parsed.errors.aiVisionWindowLimit)}
                value={draft.aiVisionWindowLimit}
                onChange={(e) => setDraft({ ...draft, aiVisionWindowLimit: e.target.value })}
                className={`${inputClass} w-32`}
              />
            </IosRow>
          )}
          <IosRow label={t`Bật AI Trợ lý`}>
            <input
              type="checkbox"
              checked={draft.botOn}
              onChange={(e) => setDraft({ ...draft, botOn: e.target.checked })}
              aria-label={t`Bật AI Trợ lý`}
              className={checkClass}
            />
          </IosRow>
          {draft.botOn && (
            <IosRow label={t`Lượt Agent / khung`}>
              <input
                type="text"
                inputMode="numeric"
                aria-label={t`Lượt Agent mỗi khung`}
                aria-invalid={Boolean(parsed.errors.aiAgentWindowLimit)}
                value={draft.aiAgentWindowLimit}
                onChange={(e) => setDraft({ ...draft, aiAgentWindowLimit: e.target.value })}
                className={`${inputClass} w-32`}
              />
            </IosRow>
          )}
        </IosSection>

        <IosSection title={t`Quyền lợi theo gói`}>
          <IosRow label={t`Báo cáo FCR`}>
            <input
              type="checkbox"
              checked={draft.fcrReport}
              onChange={(e) => setDraft({ ...draft, fcrReport: e.target.checked })}
              aria-label={t`Báo cáo FCR`}
              className={checkClass}
            />
          </IosRow>
          <IosRow label={t`Lãi lỗ theo lô`}>
            <input
              type="checkbox"
              checked={draft.lotProfit}
              onChange={(e) => setDraft({ ...draft, lotProfit: e.target.checked })}
              aria-label={t`Lãi lỗ theo lô`}
              className={checkClass}
            />
          </IosRow>
          <IosRow label={t`Hỗ trợ ưu tiên`}>
            <input
              type="checkbox"
              checked={draft.prioritySupport}
              onChange={(e) => setDraft({ ...draft, prioritySupport: e.target.checked })}
              aria-label={t`Hỗ trợ ưu tiên`}
              className={checkClass}
            />
          </IosRow>
        </IosSection>
      </div>

      {(failure || errorCount > 0) && (
        <p role="alert" className="m-0 shrink-0 px-4 pt-2 text-[13px] font-semibold text-danger">
          {failure || t`Còn ${errorCount} chỗ cần sửa`}
        </p>
      )}

      <footer className="grid shrink-0 grid-cols-[120px_minmax(0,1fr)] gap-3 p-4 pt-3">
        <Button
          variant="secondary"
          size="compact"
          disabled={save.isPending}
          onClick={() => {
            setTarget(null);
            setDraft(initialDraft(plan));
          }}
        >
          {t`Đặt lại`}
        </Button>
        {isDraftPlan && isFixedAlready && !dirty ? (
          <Button
            variant="brand"
            size="compact"
            disabled={publish.isPending}
            onClick={() => void askPublish()}
          >
            {publish.isPending ? t`Đang phát hành…` : t`Phát hành`}
          </Button>
        ) : (
          <Button
            variant="brand"
            size="compact"
            disabled={!parsed.policy || save.isPending || (isFixedAlready && !dirty)}
            onClick={() => save.mutate()}
          >
            {save.isPending ? t`Đang lưu…` : t`Lưu thành Bản ${nextRevision}`}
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
