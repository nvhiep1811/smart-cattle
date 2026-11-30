import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useState } from 'react';
import {
  ChevronLeft,
  ChevronRight,
  CreditCard,
  FilePen,
  PauseCircle,
  Pencil,
  ShieldCheck,
  Store,
} from 'lucide-react';
import { ApiError } from '@/api/http';
import {
  changePlanStatus,
  updatePlanDraft,
  updatePlanPolicy,
  type AdminPlan,
} from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { Select } from '@/components/ui/Select';
import { glassGroupClass, glassGroupItemClass, iconButtonClass } from '@/components/ui/classes';
import { useConfirm } from '@/components/ui/useConfirm';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatNumber, formatVnd } from '@/utils/format';
import {
  digits,
  draftOf,
  LIMIT_KEYS,
  limitLabel,
  limitsFromDraft,
  limitsOf,
  limitText,
  periodText,
  PERIODS,
  policyOf,
  sameLimits,
  type LimitDraft,
  type Limits,
} from '../planModel';
import { LimitFields } from './LimitFields';
import { PublishPlanDialog } from './PublishPlanDialog';
import { RenamePlanDialog } from './RenamePlanDialog';
import { RepricePlanDialog } from './RepricePlanDialog';
import { RevisionDialog } from './RevisionDialog';

// Design: "SmartCattle Super Admin" · A1/A2 aside — the picked plan. Active or stopped sold plans: name, price and
// limits are editable directly (with optimistic locking and audit logs). Default plan: name and limits only.
// Fresh unpublished drafts without subscription history: all fields are editable until published.

const fieldClass =
  'h-9 w-full min-w-0 rounded-[9px] border-0 bg-surface-sunken px-3 text-right text-[14.5px] font-bold tabular-nums text-ink shadow-[inset_0_0_0_1px_var(--color-line)] outline-none focus:bg-surface focus:shadow-[inset_0_0_0_1.5px_var(--color-brand),0_0_0_3px_color-mix(in_srgb,var(--color-brand)_14%,transparent)]';

interface DraftForm {
  name: string;
  price: string;
  months: number;
}

export const PlanPanel: React.FC<{
  plan: AdminPlan;
  /** Plans on sale, cheapest first, to say where a published plan lands. */
  onSale: AdminPlan[];
  position: string;
  onPrev?: () => void;
  onNext?: () => void;
  /** Limits being edited, so the card in the coverflow follows. */
  onEditing: (limits: Limits | null | undefined) => void;
  onChanged: () => Promise<unknown>;
  /** The plan went on or off sale: the list follows it to that shelf. */
  onMoved: (shelf: 'ON_SALE' | 'OFF_SALE') => void;
}> = ({ plan, onSale, position, onPrev, onNext, onEditing, onChanged, onMoved }) => {
  const { t } = useLingui();
  const p = plan.plan;
  const saved = limitsOf(plan);
  const offSale = plan.status !== 'ACTIVE';
  const draftEditable = offSale && !plan.hasSubscriptionHistory && !p.defaultPlan;
  const stoppedSold = offSale && plan.hasSubscriptionHistory && !p.defaultPlan;
  const [editing, setEditing] = useState(draftEditable);
  const [limits, setLimitDraft] = useState<LimitDraft>(() => draftOf(saved));
  const [form, setForm] = useState<DraftForm>(() => ({
    name: p.name,
    price: p.price > 0 ? String(p.price) : '',
    months: p.billingPeriodMonths ?? 1,
  }));
  const [dialog, setDialog] = useState<'revision' | 'publish' | 'rename' | 'reprice' | null>(null);
  const [confirmElement, ask] = useConfirm();

  const next = limitsFromDraft(limits);
  const limitsChanged = !!next && !sameLimits(next, saved);
  const formChanged =
    draftEditable &&
    (form.name.trim() !== p.name ||
      Number(form.price || 0) !== p.price ||
      form.months !== (p.billingPeriodMonths ?? 1));
  const setLimits = (d: LimitDraft) => {
    setLimitDraft(d);
    onEditing(limitsFromDraft(d));
  };

  const failure = (e: unknown) =>
    e instanceof ApiError && e.status === 409
      ? t`Gói vừa đổi ở nơi khác hoặc đã có trại mua. Đã tải lại, xem rồi thử lại.`
      : e instanceof Error
        ? e.message
        : t`Không lưu được, thử lại.`;

  // Draft fields first (bumps the version), then the limits, then the status, each on the version before it.
  const save = useMutation({
    mutationFn: async ({ publish }: { publish: boolean }) => {
      let version = plan.version;
      if (formChanged) {
        const after = await updatePlanDraft(p.id, version, {
          code: p.code,
          name: form.name.trim(),
          price: Number(form.price),
          billingPeriodMonths: form.months,
        });
        version = after.version;
      }
      if (limitsChanged && next) {
        const after = await updatePlanPolicy(p.id, version, policyOf(next));
        version = after.planVersion;
      }
      if (publish) await changePlanStatus(p.id, version, 'ACTIVE');
    },
    onSettled: () => onChanged(),
    onSuccess: (_, { publish }) => {
      setDialog(null);
      onEditing(undefined);
      if (!draftEditable || publish) setEditing(false);
      if (publish) onMoved('ON_SALE');
    },
  });

  const stop = useMutation({
    mutationFn: () => changePlanStatus(p.id, plan.version, 'DISABLED'),
    onSettled: () => onChanged(),
    onSuccess: () => onMoved('OFF_SALE'),
  });

  const askStop = async () => {
    const name = p.name;
    const ok = await ask({
      title: t`Ngừng bán ${name}?`,
      body: t`Gói biến khỏi bảng giá. Trại đang dùng vẫn giữ gói đến hết kỳ đã trả.`,
      confirm: t`Ngừng bán`,
      danger: true,
    });
    if (ok) stop.mutate();
  };

  const cancelEdit = () => {
    setLimitDraft(draftOf(saved));
    onEditing(undefined);
    setEditing(false);
    save.reset();
  };

  const rev = plan.policyRevision;
  const nextRev = rev + 1;
  const vnd = formatVnd(p.price);
  const price = p.price > 0 ? vnd : t`Miễn phí`;
  const ready =
    (draftEditable && form.name.trim() !== '' && Number(form.price) >= 1 && !!next) ||
    (stoppedSold && p.price >= 1 && !!saved);
  const error = save.error ?? stop.error;
  const status = p.defaultPlan
    ? t`Mặc định`
    : stoppedSold
      ? t`Đã ngừng bán`
      : offSale
        ? t`Nháp`
        : t`Đang bán`;

  const state = p.defaultPlan
    ? {
        icon: ShieldCheck,
        tone: 'bg-brand-soft text-brand',
        title: t`Gói mặc định`,
        sub: t`Trại mới bắt đầu ở đây · không ngừng bán được`,
      }
    : draftEditable
      ? {
          icon: FilePen,
          tone: 'bg-[#b45309]/12 text-[#b45309] dark:text-[#fbbf24]',
          title: t`Chưa trại nào thấy`,
          sub: saved ? t`Sửa xong thì phát hành` : t`Đặt hạn mức để phát hành`,
        }
      : stoppedSold
        ? {
            icon: PauseCircle,
            tone: 'bg-surface-sunken text-ink-muted',
            title: t`Đã ngừng bán`,
            sub: t`Đổi tên, giá, hạn mức hoặc mở bán lại`,
          }
        : {
            icon: Store,
            tone: 'bg-brand-soft text-brand',
            title: t`Đang bán`,
            sub: t`Đổi tên, giá và hạn mức được`,
          };

  return (
    <>
      <CarePanelHeader
        tile={<CreditCard className="h-[22px] w-[22px]" aria-hidden />}
        title={draftEditable ? form.name || p.name : p.name}
        sub={`${p.code} · ${status}`}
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

      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto p-4">
        <div className="flex items-center gap-3 rounded-xl bg-surface px-4 py-3.5 shadow-[0_0_0_1px_var(--color-line)]">
          <span
            className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-[11px] ${state.tone}`}
          >
            <state.icon className="h-5 w-5" aria-hidden />
          </span>
          <span className="flex min-w-0 flex-col gap-0.5">
            <b className="truncate text-[15px] font-bold text-ink">{state.title}</b>
            <span className="truncate text-[13px] text-ink-muted">{state.sub}</span>
          </span>
        </div>

        {draftEditable ? (
          <IosSection title={t`Gói`}>
            <label className="grid min-h-12 grid-cols-[96px_minmax(0,1fr)] items-center gap-3 px-4 py-1.5 text-[14.5px]">
              <span className="text-ink-muted">{t`Tên gói`}</span>
              <input
                value={form.name}
                maxLength={150}
                aria-label={t`Tên gói`}
                placeholder={t`Nhập tên gói`}
                onChange={(e) => setForm({ ...form, name: e.target.value })}
                className={`${fieldClass} text-left!`}
              />
            </label>
            <IosRow label={t`Mã`}>
              <span className="tracking-[.04em]">{p.code}</span>
            </IosRow>
            <label className="grid min-h-12 grid-cols-[96px_minmax(0,1fr)_16px] items-center gap-3 px-4 py-1.5 text-[14.5px]">
              <span className="text-ink-muted">{t`Giá`}</span>
              <input
                inputMode="numeric"
                value={form.price ? formatNumber(Number(form.price)) : ''}
                placeholder="0"
                aria-label={t`Giá`}
                onChange={(e) => setForm({ ...form, price: digits(e.target.value) })}
                className={fieldClass}
              />
              <span className="text-[12.5px] text-ink-muted">₫</span>
            </label>
            <div className="grid min-h-12 grid-cols-[96px_minmax(0,1fr)] items-center gap-3 px-4 py-1.5 text-[14.5px]">
              <span className="text-ink-muted">{t`Chu kỳ`}</span>
              <Select
                aria-label={t`Chu kỳ`}
                size="sm"
                align="end"
                value={String(form.months)}
                onChange={(v) => setForm({ ...form, months: Number(v) })}
                options={PERIODS.map((m) => ({ value: String(m), label: periodText(m) }))}
              />
            </div>
          </IosSection>
        ) : (
          <IosSection title={t`Gói`}>
            <div className="flex min-h-12 items-center justify-between gap-3 py-1.5 pl-4 pr-2 text-[14.5px]">
              <span className="shrink-0 text-ink-muted">{t`Tên gói`}</span>
              <span className="flex min-w-0 items-center gap-1">
                <b className="truncate font-semibold text-ink">{p.name}</b>
                <button
                  type="button"
                  aria-label={t`Đổi tên gói`}
                  title={t`Đổi tên gói`}
                  onClick={() => setDialog('rename')}
                  className={iconButtonClass}
                >
                  <Pencil className="h-4 w-4" aria-hidden />
                </button>
              </span>
            </div>
            {p.defaultPlan ? (
              <IosRow label={t`Giá`}>{price}</IosRow>
            ) : (
              <div className="flex min-h-12 items-center justify-between gap-3 py-1.5 pl-4 pr-2 text-[14.5px]">
                <span className="shrink-0 text-ink-muted">{t`Giá`}</span>
                <span className="flex min-w-0 items-center gap-1">
                  <b className="truncate font-semibold tabular-nums text-ink">{price}</b>
                  <button
                    type="button"
                    aria-label={t`Đổi giá gói`}
                    title={t`Đổi giá gói`}
                    onClick={() => setDialog('reprice')}
                    className={iconButtonClass}
                  >
                    <Pencil className="h-4 w-4" aria-hidden />
                  </button>
                </span>
              </div>
            )}
            <IosRow label={t`Chu kỳ`}>{periodText(p.billingPeriodMonths)}</IosRow>
            <IosRow label={t`Mã`}>
              <span className="tracking-[.04em]">{p.code}</span>
            </IosRow>
          </IosSection>
        )}

        <IosSection
          title={t`Hạn mức`}
          aside={
            <span className="text-[12.5px] font-medium">{saved ? t`Bản ${rev}` : t`Chưa đặt`}</span>
          }
        >
          {editing ? (
            <LimitFields value={limits} onChange={setLimits} disabled={save.isPending} />
          ) : (
            LIMIT_KEYS.map((key) => (
              <IosRow key={key} label={limitLabel(key)}>
                <span className="tabular-nums">
                  {saved ? limitText(saved[key], formatNumber) : '—'}
                </span>
              </IosRow>
            ))
          )}
        </IosSection>
        {editing && !draftEditable && (
          <p className="-mt-3 m-0 px-4 text-[12.5px] text-ink-muted">
            {p.defaultPlan
              ? t`Gói mặc định: lưu là áp dụng ngay cho mọi trại.`
              : t`Trại đã mua giữ Bản ${rev}.`}
          </p>
        )}
      </div>

      {error && (
        <p role="alert" className="m-0 shrink-0 px-4 pb-2 text-[13px] font-semibold text-danger">
          {failure(error)}
        </p>
      )}

      <footer className="flex shrink-0 gap-3 border-t border-line p-4">
        {draftEditable ? (
          <>
            <Button
              variant="secondary"
              size="compact"
              className="flex-1"
              disabled={(!formChanged && !limitsChanged) || !form.name.trim() || save.isPending}
              onClick={() => save.mutate({ publish: false })}
            >
              {t`Lưu nháp`}
            </Button>
            <Button
              variant="brand"
              size="compact"
              className="flex-[1.3]"
              disabled={!ready || save.isPending}
              title={ready ? undefined : t`Cần tên, giá và đủ hạn mức`}
              onClick={() => setDialog('publish')}
            >
              {t`Phát hành`}
            </Button>
          </>
        ) : editing ? (
          <>
            <Button variant="secondary" size="compact" className="flex-1" onClick={cancelEdit}>
              {t`Huỷ`}
            </Button>
            <Button
              variant="brand"
              size="compact"
              className="flex-[1.6]"
              disabled={!limitsChanged || save.isPending}
              onClick={() => setDialog('revision')}
            >
              {t`Lưu thành Bản ${nextRev}`}
            </Button>
          </>
        ) : stoppedSold ? (
          <>
            <Button
              variant="secondary"
              size="compact"
              className="flex-1"
              onClick={() => setDialog('reprice')}
            >
              {t`Đổi giá`}
            </Button>
            <Button
              variant="secondary"
              size="compact"
              className="flex-1"
              onClick={() => setEditing(true)}
            >
              {t`Sửa hạn mức`}
            </Button>
            <Button
              variant="brand"
              size="compact"
              className="flex-[1.2]"
              disabled={!ready || save.isPending}
              onClick={() => setDialog('publish')}
            >
              {t`Mở bán lại`}
            </Button>
          </>
        ) : (
          <>
            {!p.defaultPlan && (
              <>
                <Button
                  variant="secondary"
                  size="compact"
                  className="flex-1 text-danger!"
                  disabled={stop.isPending}
                  onClick={() => void askStop()}
                >
                  {t`Ngừng bán`}
                </Button>
                <Button
                  variant="secondary"
                  size="compact"
                  className="flex-1"
                  onClick={() => setDialog('reprice')}
                >
                  {t`Đổi giá`}
                </Button>
              </>
            )}
            <Button
              variant="brand"
              size="compact"
              className="flex-[1.3]"
              onClick={() => setEditing(true)}
            >
              {t`Sửa hạn mức`}
            </Button>
          </>
        )}
      </footer>

      {dialog === 'revision' && next && (
        <RevisionDialog
          plan={plan}
          pending={save.isPending}
          onClose={() => setDialog(null)}
          onSave={() => save.mutate({ publish: false })}
        />
      )}
      {dialog === 'publish' && (draftEditable ? next : saved) && (
        <PublishPlanDialog
          plan={plan}
          name={draftEditable ? form.name.trim() : p.name}
          price={draftEditable ? Number(form.price) : p.price}
          months={draftEditable ? form.months : (p.billingPeriodMonths ?? 1)}
          limits={(draftEditable ? next : saved)!}
          revision={draftEditable && limitsChanged ? rev + 1 : rev}
          onSale={onSale}
          pending={save.isPending}
          error={save.error ? failure(save.error) : undefined}
          onClose={() => setDialog(null)}
          onPublish={() => save.mutate({ publish: true })}
        />
      )}
      {dialog === 'rename' && (
        <RenamePlanDialog
          plan={plan}
          onClose={() => setDialog(null)}
          onRenamed={() => {
            setDialog(null);
            void onChanged();
          }}
        />
      )}
      {dialog === 'reprice' && (
        <RepricePlanDialog
          plan={plan}
          onClose={() => setDialog(null)}
          onRepriced={() => {
            setDialog(null);
            void onChanged();
          }}
        />
      )}
      {confirmElement}
    </>
  );
};
