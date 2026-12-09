import { formatNumber } from '@/utils/format';
import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { BookOpen, CreditCard, FilePen, Minus, Plus, Settings, Store } from 'lucide-react';
import { useSearchParams } from 'react-router-dom';
import type { AdminPlan } from '@/api/admin/servicePlans';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { BoardLayout } from '@/components/ui/BoardLayout';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GlassToolbar, glassRoundClass } from '@/components/ui/GlassToolbar';
import { glassGroupClass, glassGroupItemClass } from '@/components/ui/classes';
import { useAdminPlans, useRefreshAdminPlans } from '@/hooks/queries/admin/useAdminPlans';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { PriceShelf } from '@/components/domain/PriceShelf';
import { byPrice, itemOf, previewAction, shelfOf, type Limits, type Shelf } from '../planModel';
import { CreatePlanDialog } from '../components/CreatePlanDialog';
import { PlanRulesDialog } from '../components/PlanRulesDialog';
import { FormulaPanel } from '../components/FormulaPanel';
import { isValidCows, quotePlan, type PlanFormula } from '../planFormulaModel';

// Design: "SmartCattle Super Admin · Gói dịch vụ" (A1–A4) — https://claude.ai/artifact/KmjBpSzbZAjvDa2kAozek9
// The price list as farm owners see it, as a 3D coverflow; the picked plan on the right with its price, limits and
// the next step. Plans not on sale (drafts and stopped plans) sit behind the filter.

/** The card of a plan at `cows`: a formula's yearly price and quote, else the plan's own price and limits. */
const cardOf = (p: AdminPlan, live: PlanFormula | null | undefined, cows: number) => {
  // While a typed field is invalid (live = null) the card keeps showing the saved formula.
  const formula = live ?? p.formula;
  if (!formula || !isValidCows(formula, cows)) return itemOf(p);
  const q = quotePlan(formula, cows);
  return {
    ...itemOf(p, p.plan.name, q.priceVnd, 12),
    limits: {
      activeCattle: q.cows,
      workerSeats: q.staffSeats,
      aiAgentMonthly: q.aiAgentMonthly ?? 0,
      aiVisionMonthly: q.aiVisionMonthly ?? 0,
    },
  };
};

type Open = { kind: 'create'; from?: AdminPlan } | { kind: 'rules' } | null;

export const PlansPage: React.FC = () => {
  const { t } = useLingui();
  const plans = useAdminPlans();
  const refresh = useRefreshAdminPlans();
  const [params, setParams] = useSearchParams();
  const [query, setQuery] = useState('');
  const [open, setOpen] = useState<Open>(null);
  const [editing, setEditing] = useState<Limits | null | undefined>(undefined);
  // The herd size the price list is viewed at, and the formula being typed for the picked plan.
  const [cows, setCows] = useState(200);
  const [live, setLive] = useState<PlanFormula | null | undefined>(undefined);
  const shelf: Shelf = params.get('shelf') === 'off' ? 'OFF_SALE' : 'ON_SALE';

  const all = useMemo(() => [...(plans.data ?? [])].sort(byPrice), [plans.data]);
  const freePlan = useMemo(() => {
    const d = all.find((p) => p.plan.defaultPlan);
    return d ? { name: d.plan.name, freeCows: d.formula?.freeCows ?? 0 } : null;
  }, [all]);
  const onSale = useMemo(() => all.filter((p) => shelfOf(p) === 'ON_SALE'), [all]);
  const shown = useMemo(() => {
    const q = query.trim().toLocaleLowerCase('vi');
    return all.filter(
      (p) =>
        shelfOf(p) === shelf &&
        (!q || `${p.plan.name} ${p.plan.code}`.toLocaleLowerCase('vi').includes(q)),
    );
  }, [all, shelf, query]);
  const picked = shown.find((p) => p.plan.id === params.get('plan')) ?? shown[0];
  const at = picked ? shown.indexOf(picked) : -1;

  const pick = (p: AdminPlan | undefined, nextShelf: Shelf = shelf) => {
    setEditing(undefined);
    setLive(undefined);
    const next: Record<string, string> = {};
    if (nextShelf === 'OFF_SALE') next.shelf = 'off';
    if (p) next.plan = p.plan.id;
    setParams(next, { replace: true });
  };

  const stepOf = (picked?.formula ?? undefined)?.stepCows ?? 50;
  const cowsText = formatNumber(cows);
  const offCount = all.length - onSale.length;
  const count = shown.length;

  return (
    <>
      <BoardLayout
        title={t`Gói dịch vụ`}
        toolbar={
          <GlassToolbar
            label={t`Công cụ gói dịch vụ`}
            query={query}
            onQuery={setQuery}
            searchLabel={t`Tìm gói theo tên, mã`}
            hidden={false}
            stuck={false}
            onReveal={() => undefined}
            filter={
              <FilterMenu<Shelf>
                variant="glass"
                align="left"
                label={t`Lọc theo trạng thái`}
                value={shelf}
                allKey="ON_SALE"
                onChange={(s) => pick(undefined, s)}
                options={[
                  { key: 'ON_SALE', label: t`Đang bán`, icon: Store, count: onSale.length },
                  {
                    key: 'OFF_SALE',
                    label: t`Nháp & đã ngừng`,
                    icon: FilePen,
                    count: offCount,
                  },
                ]}
              />
            }
            actions={
              <ActionMenu
                label={t`Thiết lập gói dịch vụ`}
                icon={Settings}
                triggerClassName={glassRoundClass}
                items={[
                  {
                    key: 'create',
                    label: t`Tạo gói`,
                    icon: Plus,
                    onSelect: () => setOpen({ kind: 'create' }),
                    primary: true,
                  },
                  {
                    key: 'rules',
                    label: t`Luật chung của gói`,
                    icon: BookOpen,
                    onSelect: () => setOpen({ kind: 'rules' }),
                  },
                ]}
              />
            }
          />
        }
        isLoading={plans.isLoading}
        error={plans.error}
        onRetry={() => void plans.refetch()}
        listLabel={shelf === 'ON_SALE' ? t`Bảng giá đang bán` : t`Gói chưa bán`}
        list={
          <>
            <CarePanelHeader
              tile={<span className="text-[19px] tabular-nums">{count}</span>}
              title={shelf === 'ON_SALE' ? t`Bảng giá công khai` : t`Nháp & đã ngừng`}
              sub={shelf === 'ON_SALE' ? t`Chủ trại thấy đúng thứ tự này` : t`Chưa trại nào thấy`}
              actions={
                shown.length > 0 ? (
                  <span className="flex items-center gap-2 text-[13px] font-semibold text-white">
                    {t`Xem giá cho`}
                    <span className={glassGroupClass}>
                      <button
                        type="button"
                        aria-label={t`Bớt ${stepOf} con`}
                        disabled={cows <= stepOf}
                        onClick={() => setCows(Math.max(stepOf, cows - stepOf))}
                        className={`${glassGroupItemClass} cursor-pointer border-0 bg-transparent disabled:cursor-default disabled:opacity-40`}
                      >
                        <Minus className="h-[18px] w-[18px]" aria-hidden />
                      </button>
                      <b className="min-w-[68px] text-center text-[14px] tabular-nums">{t`${cowsText} con`}</b>
                      <button
                        type="button"
                        aria-label={t`Thêm ${stepOf} con`}
                        disabled={cows >= 1000}
                        onClick={() => setCows(Math.min(1000, cows + stepOf))}
                        className={`${glassGroupItemClass} cursor-pointer border-0 bg-transparent disabled:cursor-default disabled:opacity-40`}
                      >
                        <Plus className="h-[18px] w-[18px]" aria-hidden />
                      </button>
                    </span>
                  </span>
                ) : undefined
              }
            />
            {shown.length ? (
              <PriceShelf
                items={shown.map((p) => cardOf(p, p === picked ? live : undefined, cows))}
                selectedId={picked?.plan.id}
                onPick={(item) => pick(shown.find((p) => p.plan.id === item.id))}
                actionOf={previewAction}
                editing={editing}
                label={shelf === 'ON_SALE' ? t`Gói đang bán` : t`Gói chưa bán`}
              />
            ) : (
              <div className="flex flex-1 items-center justify-center p-8">
                <EmptyState
                  icon={<CreditCard className="h-6 w-6" />}
                  title={query ? t`Không có gói nào khớp` : t`Chưa có gói nào ở đây`}
                  description={
                    query
                      ? t`Thử tên hoặc mã khác.`
                      : shelf === 'ON_SALE'
                        ? t`Phát hành một gói để chủ trại thấy.`
                        : t`Gói mới tạo và gói đã ngừng bán hiện ở đây.`
                  }
                />
              </div>
            )}
          </>
        }
        asideLabel={t`Gói đang chọn`}
        aside={
          picked ? (
            <FormulaPanel
              key={picked.plan.id}
              plan={picked}
              cows={cows}
              position={`${at + 1}/${shown.length}`}
              onPrev={at > 0 ? () => pick(shown[at - 1]) : undefined}
              onNext={at < shown.length - 1 ? () => pick(shown[at + 1]) : undefined}
              onEditing={setLive}
              onChanged={refresh}
            />
          ) : (
            <div className="flex flex-1 items-center justify-center p-8">
              <EmptyState
                icon={<CreditCard className="h-6 w-6" />}
                title={t`Chọn một gói`}
                description={t`Giá, hạn mức và bước tiếp theo của gói hiện ở đây.`}
              />
            </div>
          )
        }
      />

      {open?.kind === 'rules' && <PlanRulesDialog onClose={() => setOpen(null)} freePlan={freePlan} />}
      {open?.kind === 'create' && (
        <CreatePlanDialog
          plans={all}
          from={open.from}
          onClose={() => setOpen(null)}
          onCreated={(plan) => {
            setOpen(null);
            void refresh();
            pick(plan, 'OFF_SALE');
          }}
        />
      )}
    </>
  );
};

export default PlansPage;
