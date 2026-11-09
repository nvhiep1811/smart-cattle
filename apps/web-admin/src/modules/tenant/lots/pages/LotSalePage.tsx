import { msg } from '@lingui/core/macro';
import { i18n } from '@lingui/core';
import { t } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Check, ClipboardList, PenLine, Scale, Truck } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { LotEconomics } from '@/api/tenant/lotEconomics';
import type { SalePlan, TaskTarget, WeighTask } from '@/api/tenant/sales';
import { Button } from '@/components/ui/Button';
import { EmptyState } from '@/components/ui/EmptyState';
import { GroupedListbox, type ListGroup } from '@/components/ui/GroupedListbox';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { useLotBoard, useLotEconomics } from '@/hooks/queries/tenant/useLots';
import { useSaleActions, useSalePlans, useSaleTicket } from '@/hooks/queries/tenant/useSales';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CarePanelHeader } from '../components/CareDayPanel';
import { LotBoardFrame, LotBoardPanels } from '../components/LotBoardFrame';
import { LotMenu } from '../components/LotMenu';
import { lotCode } from '../lotLabels';
import { daysBetween, kgOf, moneyOf, trOf } from '../lotProfit';

// Design: "SmartCattle UI Chủ Trang Trại" · Lô nuôi / Phiếu xuất bán — https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN.
// Built like Lịch chăm sóc: the ticket or lot picker in the glass toolbar, the cows on the main sheet under the green
// band, the ticket's fields in the side sheet with its one action pinned at the foot. The owner picks a lot's cows and
// a price, hands "kiểm & cân" to a worker who weighs each cow on the field app, then sells at those weights.

const pad = (n: number) => String(n).padStart(2, '0');
const localNow = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
};
const dmy = (d: string | null | undefined) =>
  d ? `${d.slice(8, 10)}/${d.slice(5, 7)}/${d.slice(0, 4)}` : '—';
const hm = (d: string | null | undefined) => (d ? d.slice(11, 16) : '');
const OPEN = ['PLANNED', 'PARTIALLY_SOLD'];
const GRID = 'md:grid-cols-[minmax(150px,1.3fr)_minmax(0,1fr)_minmax(0,1fr)_minmax(0,1fr)]';
/** An iOS row holding its own control on the right (as Lịch chăm sóc's "Ngày khác"). */
const ROW =
  'flex min-h-[50px] w-full cursor-pointer items-center gap-3 border-0 bg-transparent px-4 py-2 text-left hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus';
const INPUT =
  'w-[150px] border-0 bg-transparent text-right text-[15px] font-semibold text-ink outline-none tabular-nums placeholder:font-medium placeholder:text-ink-placeholder';
const steps = () => [t`Chọn bò & giá`, t`Kiểm & cân`, t`Chốt bán`];

/** The ticket's three steps, compact, at the right of the toolbar. */
const Steps: React.FC<{ step: 1 | 2 | 3 }> = ({ step }) => {
  const { t } = useLingui();
  return (
    <ol aria-label={t`Các bước`} className="m-0 ml-auto flex list-none items-center gap-1.5 px-2">
      {steps().map((label, i) => {
        const n = i + 1;
        return (
          <li
            key={label}
            aria-current={n === step ? 'step' : undefined}
            className="flex items-center gap-1.5"
          >
            <span
              className={`inline-flex h-6 w-6 items-center justify-center rounded-full text-[12px] font-extrabold ${n <= step ? 'bg-brand text-on-brand' : 'bg-surface-sunken text-ink-muted'}`}
            >
              {n < step ? <Check className="h-3.5 w-3.5" aria-hidden /> : n}
            </span>
            <span
              className={`hidden text-[13px] lg:inline ${n === step ? 'font-bold text-ink' : 'font-semibold text-ink-muted'}`}
            >
              {label}
            </span>
            {i < 2 && <span aria-hidden className="mx-1 h-px w-5 bg-line" />}
          </li>
        );
      })}
    </ol>
  );
};

/** The side sheet: its green band, the grouped fields, and the action pinned at the foot. */
const Side: React.FC<{
  icon: React.ReactNode;
  title: string;
  sub: string;
  children: React.ReactNode;
  total: [string, string];
  cta: string | null;
  onCta: () => void;
  busy: boolean;
  disabled: boolean;
  error: string | null;
}> = ({ icon, title, sub, children, total, cta, onCta, busy, disabled, error }) => {
  const { t } = useLingui();
  return (
    <>
      <CarePanelHeader tile={icon} title={title} sub={sub} />
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 pb-5 pt-4">
        {children}
      </div>
      <div className="flex shrink-0 flex-col gap-2 border-t border-line bg-surface px-4 py-3">
        <span className="flex items-baseline justify-between">
          <span className="text-[13px] text-ink-muted">{total[0]}</span>
          <strong className="text-[20px] text-ink tabular-nums">{total[1]}</strong>
        </span>
        {error && <span className="text-[12.5px] font-semibold text-danger">{error}</span>}
        {cta && (
          <Button variant="brand" size="compact" block disabled={disabled || busy} onClick={onCta}>
            {busy ? t`Đang gửi…` : cta}
          </Button>
        )}
      </div>
    </>
  );
};

/** One row of the cows' sheet: code and a line, then three cells (the last one right-aligned). */
interface SaleRow {
  key: string;
  code: string;
  note: string;
  noteTone?: string;
  cells: [string, string, string];
  subs?: [string, string, string];
  off?: boolean;
}

const Sheet: React.FC<{
  icon: React.ReactNode;
  title: string;
  sub: string;
  columns: string[];
  rows: SaleRow[];
  foot: string[];
  pickable?: boolean;
  onPick?: (key: string) => void;
}> = ({ icon, title, sub, columns, rows, foot, pickable, onPick }) => {
  const { t } = useLingui();
  const groups: ListGroup<SaleRow>[] = [
    { key: 'all', name: t`${rows.length} con`, color: '#00875a', items: rows },
  ];
  return (
    <>
      <CarePanelHeader tile={icon} title={title} sub={sub} />
      <GroupedListbox
        groups={groups}
        columns={columns}
        grid={GRID}
        getKey={(r) => r.key}
        onPick={(r) => onPick?.(r.key)}
        empty={
          <EmptyState icon={<ClipboardList className="h-6 w-6" />} title={t`Không có con nào`} />
        }
        renderRow={(r) => (
          <>
            <span className={`flex min-w-0 items-center gap-3 ${r.off ? 'opacity-55' : ''}`}>
              {pickable && (
                <span
                  aria-hidden
                  className={`inline-flex h-[22px] w-[22px] shrink-0 items-center justify-center rounded-md border-[1.5px] ${r.off ? 'border-line-strong bg-transparent' : 'border-brand bg-brand text-on-brand'}`}
                >
                  {!r.off && <Check className="h-3.5 w-3.5" strokeWidth={3} />}
                </span>
              )}
              <span className="flex min-w-0 flex-col">
                <span className="truncate text-[15px] font-bold text-ink tabular-nums">
                  {r.code}
                </span>
                <span className={`truncate text-[12.5px] ${r.noteTone ?? 'text-ink-muted'}`}>
                  {r.note}
                </span>
              </span>
            </span>
            {r.cells.map((c, i) => (
              <span
                key={i}
                className={`min-w-0 flex-col ${i === 2 ? 'flex items-end' : 'hidden md:flex'} ${r.off ? 'opacity-55' : ''}`}
              >
                <span className="text-[14px] text-ink tabular-nums">{c}</span>
                {r.subs?.[i] && (
                  <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                    {r.subs[i]}
                  </span>
                )}
              </span>
            ))}
          </>
        )}
      />
      <div
        className={`grid shrink-0 items-center gap-4 border-t border-line bg-[color-mix(in_srgb,var(--color-surface-sunken)_60%,var(--color-surface))] px-5 py-3 text-[14px] font-bold text-ink tabular-nums ${GRID}`}
      >
        {foot.map((f, i) => (
          <span
            key={i}
            className={i === foot.length - 1 ? 'text-right' : i ? 'hidden md:block' : ''}
          >
            {f}
          </span>
        ))}
      </div>
      {pickable && (
        <p className="m-0 shrink-0 border-t border-line px-4 py-3 text-xs text-ink-muted">
          <Trans>Bấm một con để bỏ khỏi phiếu hoặc chọn lại · con không chọn ở lại lô.</Trans>
        </p>
      )}
    </>
  );
};

const LotSalePage: React.FC = () => {
  const { t } = useLingui();
  const { role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const board = useLotBoard();
  const plans = useSalePlans(owner);
  const [params, setParams] = useSearchParams();
  const live = (board.data?.lots ?? []).filter((l) => l.id && l.status !== 'COMPLETED');
  const open = (plans.data?.items ?? []).filter((p) => OPEN.includes(p.status));
  const planId = params.get('plan');
  const lotId = planId ? null : (params.get('lot') ?? live[0]?.id ?? null);
  const lot = live.find((l) => l.id === lotId) ?? null;
  const plan = open.find((p) => p.id === planId) ?? null;

  if (!owner) {
    return (
      <LotBoardFrame
        title={t`Xuất bán`}
        toolbar={null}
        isLoading={false}
        error={null}
        onRetry={() => undefined}
        mainLabel={t`Bò trong phiếu`}
        main={
          <div className="p-8">
            <EmptyState
              icon={<ClipboardList className="h-6 w-6" />}
              title={t`Chỉ chủ trại lập phiếu xuất bán`}
            />
          </div>
        }
        asideLabel={t`Phiếu`}
        aside={null}
      />
    );
  }

  const menu = (
    <LotMenu
      label={t`Phiếu xuất bán`}
      badge={plan ? 'XB' : lotCode(lot?.name ?? t`Lô`)}
      current={plan ? plan.name : lot ? t`Phiếu mới · ${lot.name}` : t`Chọn lô`}
      selectedId={planId ? `plan:${planId}` : lotId ? `lot:${lotId}` : null}
      onPick={(id) =>
        setParams(id.startsWith('plan:') ? { plan: id.slice(5) } : { lot: id.slice(4) }, {
          replace: true,
        })
      }
      groups={[
        {
          title: t`Phiếu đang mở`,
          items: open.map((p) => ({
            id: `plan:${p.id}`,
            name: p.name,
            sub: t`bán dự kiến ${dmy(p.expectedSaleDate)}`,
          })),
        },
        {
          title: t`Lập phiếu mới cho lô`,
          items: live.map((l) => ({
            id: `lot:${l.id}`,
            name: l.name ?? t`Lô`,
            sub: t`nhập ${dmy(l.startDate)}`,
          })),
        },
      ]}
    />
  );

  if (planId) return <Ticket planId={planId} menu={menu} key={planId} />;
  if (lotId)
    return (
      <NewTicket lotId={lotId} menu={menu} onMade={(id) => setParams({ plan: id })} key={lotId} />
    );
  return (
    <LotBoardFrame
      title={t`Xuất bán`}
      toolbar={menu}
      isLoading={board.isLoading || plans.isLoading}
      error={board.error ?? plans.error}
      onRetry={() => void Promise.all([board.refetch(), plans.refetch()])}
      mainLabel={t`Bò trong phiếu`}
      main={
        <div className="flex flex-1 items-center justify-center p-8">
          <EmptyState
            icon={<ClipboardList className="h-6 w-6" />}
            title={t`Chưa có lô đang nuôi`}
          />
        </div>
      }
      asideLabel={t`Phiếu`}
      aside={null}
    />
  );
};

/** Bước 1: the lot's cows still in it, each with its last weight and the weight expected on the sale day. */
const NewTicket: React.FC<{
  lotId: string;
  menu: React.ReactNode;
  onMade: (id: string) => void;
}> = ({ lotId, menu, onMade }) => {
  const { t } = useLingui();
  const economics = useLotEconomics(lotId, true);
  return (
    <LotBoardFrame
      title={t`Xuất bán`}
      toolbar={
        <>
          {menu}
          <Steps step={1} />
        </>
      }
      isLoading={economics.isLoading}
      error={economics.error}
      onRetry={() => void economics.refetch()}
      mainLabel={t`Bò trong phiếu`}
      main={null}
      asideLabel={t`Thông tin phiếu`}
      aside={null}
    >
      {economics.data && <PickCows e={economics.data} onMade={onMade} />}
    </LotBoardFrame>
  );
};

const PickCows: React.FC<{ e: LotEconomics; onMade: (id: string) => void }> = ({ e, onMade }) => {
  const { t } = useLingui();
  const { create } = useSaleActions();
  const cows = useMemo(() => e.cows.filter((c) => c.status === 'ACTIVE' && c.leftOn == null), [e]);
  const [off, setOff] = useState<Set<string>>(new Set());
  const [date, setDate] = useState(
    e.expectedEndDate && e.expectedEndDate > e.today ? e.expectedEndDate : e.today,
  );
  const [price, setPrice] = useState(String(e.priceHistory[0]?.avgPricePerKg ?? 80_000));
  const [buyer, setBuyer] = useState('');
  const expected = (c: (typeof cows)[number]) => {
    const kg = c.lastWeightKg ?? c.intakeWeightKg ?? 0;
    const from = c.lastWeighedOn ?? c.intakeDate ?? e.today;
    return Math.round(kg + Math.max(0, c.adgKgPerDay ?? 0) * Math.max(0, daysBetween(from, date)));
  };
  const picked = cows.filter((c) => !off.has(c.cattleId));
  const kg = picked.reduce((t, c) => t + expected(c), 0);
  const p = Number(price) || 0;
  return (
    <LotBoardPanels
      mainLabel={t`Bò trong phiếu`}
      asideLabel={t`Phiếu`}
      main={
        <Sheet
          icon={<Truck className="h-[22px] w-[22px]" aria-hidden />}
          title={`${picked.length}/${cows.length} ${t`con`} · ${e.lotName}`}
          sub={
            picked.length === cows.length
              ? t`Bán cả lô · chốt xong lô tự kết thúc`
              : t`Con không chọn ở lại lô`
          }
          columns={[t`Bò`, t`Cân gần nhất`, t`Dự kiến ${dmy(date).slice(0, 5)}`, t`Thành tiền`]}
          pickable
          onPick={(id) =>
            setOff((now) => {
              const n = new Set(now);
              if (n.has(id)) n.delete(id);
              else n.add(id);
              return n;
            })
          }
          rows={cows.map((c) => ({
            key: c.cattleId,
            code: c.code,
            note: c.healthCases ? t`${c.healthCases} lần ốm` : t`Đang nuôi`,
            noteTone: c.healthCases ? 'font-semibold text-warning' : undefined,
            off: off.has(c.cattleId),
            cells: [
              `${kgOf(c.lastWeightKg ?? c.intakeWeightKg)} kg`,
              `${kgOf(expected(c))} kg`,
              off.has(c.cattleId) ? '—' : trOf(expected(c) * p),
            ],
            subs: [
              dmy(c.lastWeighedOn ?? c.intakeDate),
              c.adgKgPerDay != null ? t`${c.adgKgPerDay.toLocaleString('vi-VN')} kg/ngày` : '',
              '',
            ],
          }))}
          foot={[t`${picked.length} con`, '', `${kgOf(kg)} kg`, trOf(kg * p)]}
        />
      }
      aside={
        <Side
          icon={<PenLine className="h-[22px] w-[22px]" aria-hidden />}
          title={t`Phiếu mới`}
          sub={t`${e.lotName} · bước 1/3`}
          total={[t`Doanh thu dự kiến`, trOf(kg * p)]}
          cta={t`Lập phiếu · ${picked.length} con`}
          busy={create.isPending}
          disabled={picked.length === 0 || p <= 0}
          error={create.isError ? t`Chưa lập được phiếu. Thử lại.` : null}
          onCta={() =>
            create.mutate(
              {
                name: t`Xuất bán ${e.lotName}`,
                expectedSaleDate: date,
                note: buyer.trim() ? t`Người mua: ${buyer.trim()}` : null,
                items: picked.map((c) => ({
                  cattleId: c.cattleId,
                  expectedWeightKg: Math.max(1, expected(c)),
                  expectedPricePerKg: p,
                  preparationStatus: 'PLANNED' as const,
                })),
              },
              { onSuccess: (plan) => onMade(plan.id) },
            )
          }
        >
          <IosSection title={t`Bán`}>
            <label className={ROW}>
              <span className="flex-1 text-[15px] text-ink">
                <Trans>Ngày bán dự kiến</Trans>
              </span>
              <input
                type="date"
                min={e.today}
                value={date}
                onChange={(x) => x.target.value && setDate(x.target.value)}
                className={INPUT}
              />
            </label>
            <label className={ROW}>
              <span className="flex min-w-0 flex-1 flex-col">
                <span className="text-[15px] text-ink">
                  <Trans>Giá dự kiến</Trans>
                </span>
                <span className="text-[12px] text-ink-muted">
                  {e.priceHistory[0]
                    ? t`đ/kg hơi · lô trước ${moneyOf(e.priceHistory[0].avgPricePerKg ?? 0)}`
                    : t`đ/kg hơi · trại chưa bán lô nào`}
                </span>
              </span>
              <input
                inputMode="numeric"
                value={price}
                onChange={(x) => setPrice(x.target.value.replace(/\D/g, ''))}
                className={INPUT}
              />
            </label>
            <label className={ROW}>
              <span className="flex-1 text-[15px] text-ink">
                <Trans>Người mua</Trans>
              </span>
              <input
                value={buyer}
                maxLength={200}
                placeholder={t`không bắt buộc`}
                onChange={(x) => setBuyer(x.target.value)}
                className={INPUT}
              />
            </label>
          </IosSection>
          <IosSection title={t`Phiếu`}>
            <IosRow label={t`Số con`}>
              {picked.length}/{cows.length} {t`con`}
            </IosRow>
            <IosRow label={t`Cân dự kiến`}>{kgOf(kg)} kg</IosRow>
          </IosSection>
        </Side>
      }
    />
  );
};

/** Bước 2 and 3: hand the weighing out, follow it, then sell at the weights. */
const Ticket: React.FC<{ planId: string; menu: React.ReactNode }> = ({ planId, menu }) => {
  const { t } = useLingui();
  const { plan, weigh, targets } = useSaleTicket(planId);
  const handed = weigh.data && weigh.data.status !== 'CANCELLED' ? weigh.data : null;
  const weighed = (targets.data ?? []).some((t) =>
    t.results.some((r) => r.index === 0 && typeof r.value === 'number'),
  );
  return (
    <LotBoardFrame
      title={t`Xuất bán`}
      toolbar={
        <>
          {menu}
          <Steps step={handed && weighed ? 3 : 2} />
        </>
      }
      isLoading={plan.isLoading || weigh.isLoading}
      error={plan.error ?? weigh.error}
      onRetry={() => void Promise.all([plan.refetch(), weigh.refetch()])}
      mainLabel={t`Bò trong phiếu`}
      main={null}
      asideLabel={t`Phiếu`}
      aside={null}
    >
      {plan.data &&
        (handed ? (
          <Weighing plan={plan.data} task={handed} targets={targets.data ?? []} />
        ) : (
          <HandOut plan={plan.data} />
        ))}
    </LotBoardFrame>
  );
};

const toSell = (plan: SalePlan) =>
  plan.items.filter((i) => i.preparationStatus !== 'SOLD' && i.cattleStatus === 'ACTIVE');

const HandOut: React.FC<{ plan: SalePlan }> = ({ plan }) => {
  const { t } = useLingui();
  const workers = useWorkers();
  const { give } = useSaleActions();
  const people = (workers.data?.items ?? []).filter(
    (w) => w.status === 'ACTIVE' && !w.invitationPending,
  );
  const [who, setWho] = useState('');
  const [at, setAt] = useState(`${plan.expectedSaleDate}T06:00`);
  const items = toSell(plan);
  const kg = items.reduce((t, i) => t + (i.expectedWeightKg ?? 0), 0);
  const amount = items.reduce((t, i) => t + (i.expectedAmount ?? 0), 0);
  const conflict = give.error instanceof ApiError && give.error.status === 409;
  return (
    <LotBoardPanels
      mainLabel={t`Bò trong phiếu`}
      asideLabel={t`Phiếu`}
      main={
        <Sheet
          icon={<ClipboardList className="h-[22px] w-[22px]" aria-hidden />}
          title={plan.name}
          sub={t`${items.length} con · bán dự kiến ${dmy(plan.expectedSaleDate)} · chưa giao cân`}
          columns={[t`Bò`, t`Dự kiến`, t`Giá dự kiến`, t`Thành tiền`]}
          rows={items.map((i) => ({
            key: i.id,
            code: i.cattleCode,
            note: t`Chờ cân`,
            cells: [
              `${kgOf(i.expectedWeightKg)} kg`,
              t`${moneyOf(i.expectedPricePerKg ?? 0)}đ`,
              trOf(i.expectedAmount ?? 0),
            ],
          }))}
          foot={[t`${items.length} con`, `${kgOf(kg)} kg`, '', trOf(amount)]}
        />
      }
      aside={
        <Side
          icon={<Scale className="h-[22px] w-[22px]" aria-hidden />}
          title={t`Giao kiểm & cân`}
          sub={t`${items.length} con · bước 2/3`}
          total={[t`Doanh thu dự kiến`, trOf(amount)]}
          cta={t`Giao kiểm & cân`}
          busy={give.isPending}
          disabled={!who || items.length === 0}
          error={
            give.isError
              ? conflict
                ? t`Người này đã có việc trùng giờ, hoặc phiếu vừa được giao.`
                : t`Chưa giao được. Thử lại.`
              : null
          }
          onCta={() =>
            give.mutate({
              planId: plan.id,
              membershipId: who,
              at: at.length === 16 ? `${at}:00` : at,
            })
          }
        >
          <IosSection title={t`Người kiểm & cân`}>
            {people.length === 0 ? (
              <p className="m-0 px-4 py-3.5 text-[14px] text-ink-muted">
                <Trans>Trại chưa có nhân viên nào.</Trans>
              </p>
            ) : (
              people.map((w) => (
                <button
                  key={w.id}
                  type="button"
                  role="radio"
                  aria-checked={w.id === who}
                  onClick={() => setWho(w.id)}
                  className={ROW}
                >
                  <span className="flex-1 truncate text-[15px] text-ink">
                    {w.farmDisplayName || w.displayName || w.username}
                  </span>
                  <span className="w-[18px] shrink-0">
                    {w.id === who && (
                      <Check className="h-[18px] w-[18px] text-brand-ink" aria-hidden />
                    )}
                  </span>
                </button>
              ))
            )}
          </IosSection>
          <IosSection title={t`Bắt đầu`}>
            <label className={ROW}>
              <span className="flex-1 text-[15px] text-ink">
                <Trans>Lúc</Trans>
              </span>
              <input
                type="datetime-local"
                value={at}
                onChange={(x) => x.target.value && setAt(x.target.value)}
                className={`${INPUT} w-[190px]`}
              />
            </label>
          </IosSection>
          <p className="m-0 px-4 text-[13px] leading-5 text-ink-muted">
            <Trans>
              Nhân viên quét thẻ tai và cân từng con trên app hiện trường; kg, giờ cân và ảnh phiếu
              cân về đây.
            </Trans>
          </p>
        </Side>
      }
    />
  );
};

const Weighing: React.FC<{ plan: SalePlan; task: WeighTask; targets: TaskTarget[] }> = ({
  plan,
  task,
  targets,
}) => {
  const { t } = useLingui();
  const { sell } = useSaleActions();
  const workers = useWorkers();
  const [price, setPrice] = useState(String(plan.items[0]?.expectedPricePerKg ?? 80_000));
  const [buyer, setBuyer] = useState((plan.note ?? '').replace(/^Người mua: /, ''));
  const [slip, setSlip] = useState('');
  const itemOf = new Map(plan.items.map((i) => [i.cattleId, i]));
  const weightOf = (t: TaskTarget) => {
    const v = t.results.find((r) => r.index === 0)?.value;
    return typeof v === 'number' ? v : null;
  };
  const sold = plan.items.filter((i) => i.preparationStatus === 'SOLD').length;
  const weighed = targets.filter(
    (t) => weightOf(t) != null && itemOf.get(t.cattleId)?.preparationStatus !== 'SOLD',
  );
  const kg = weighed.reduce((t, x) => t + (weightOf(x) ?? 0), 0);
  const p = Number(price) || 0;
  const who = (workers.data?.items ?? []).find((w) => w.id === task.assignedMembershipId);
  const handedAt = `${hm(task.scheduledAt)} ${dmy(task.scheduledAt).slice(0, 5)}`;
  const name = who ? who.farmDisplayName || who.displayName || who.username : t`Nhân viên`;
  const done = sell.isSuccess || (sold > 0 && weighed.length === 0);
  const status =
    task.status === 'COMPLETED'
      ? t`đã nộp`
      : task.status === 'IN_PROGRESS'
        ? t`đang cân`
        : t`giao ${handedAt}`;
  return (
    <LotBoardPanels
      mainLabel={t`Bò trong phiếu`}
      asideLabel={t`Phiếu`}
      main={
        <Sheet
          icon={<Scale className="h-[22px] w-[22px]" aria-hidden />}
          title={t`${targets.filter((t) => t.doneAt).length}/${targets.length} con đã cân · ${plan.name}`}
          sub={`${name} · ${status}`}
          columns={[t`Bò`, t`Cân xuất`, t`Lúc cân`, t`Thành tiền`]}
          rows={targets.map((t) => {
            const w = weightOf(t);
            const soldNow = itemOf.get(t.cattleId)?.preparationStatus === 'SOLD';
            return {
              key: t.cattleId,
              code: t.code,
              note: soldNow
                ? i18n._(msg`Đã bán`)
                : t.skipped
                  ? t.skipped === 'NOT_FOUND'
                    ? i18n._(msg`Không thấy · giữ lại lô`)
                    : t.skipped === 'SICK'
                      ? i18n._(msg`Đang ốm · giữ lại lô`)
                      : i18n._(msg`Bỏ qua · giữ lại lô`)
                  : w == null
                    ? i18n._(msg`Chưa cân`)
                    : i18n._(msg`Đã cân`),
              noteTone: t.skipped
                ? 'font-semibold text-warning'
                : soldNow
                  ? 'font-semibold text-brand-ink'
                  : undefined,
              cells: [
                w == null ? '—' : `${kgOf(w, 1)} kg`,
                t.doneAt ? `${hm(t.doneAt)} ${dmy(t.doneAt).slice(0, 5)}` : '—',
                w == null ? '—' : trOf(w * p),
              ],
            };
          })}
          foot={[t`${weighed.length} con cân xong`, `${kgOf(kg, 1)} kg`, '', trOf(kg * p)]}
        />
      }
      aside={
        <Side
          icon={<Truck className="h-[22px] w-[22px]" aria-hidden />}
          title={done ? t`Đã chốt bán` : t`Chốt bán`}
          sub={done ? plan.name : t`${weighed.length} con đã cân · bước 3/3`}
          total={['Doanh thu', trOf(kg * p)]}
          cta={done ? null : t`Chốt bán ${weighed.length} con`}
          busy={sell.isPending}
          disabled={weighed.length === 0 || p <= 0}
          error={
            sell.isError
              ? sell.error instanceof ApiError
                ? sell.error.message
                : t`Chưa chốt được. Thử lại.`
              : null
          }
          onCta={() =>
            sell.mutate({
              soldAt: localNow(),
              buyerInfo: buyer.trim() || null,
              documentCode: slip.trim() || null,
              items: weighed.map((t) => ({
                cattleId: t.cattleId,
                actualWeightKg: weightOf(t)!,
                pricePerKg: p,
                salePlanItemId: itemOf.get(t.cattleId)?.id,
              })),
            })
          }
        >
          {done ? (
            <IosSection title={t`Kết quả`}>
              <IosRow label={t`Đã bán`}>{t`${sold} con`}</IosRow>
              <div className="px-4 py-3 text-[14px] leading-5 text-ink-muted">
                <Trans>
                  Từng con đã chuyển sang Đã bán với kg và giá của nó. Lô hết bò thì tự kết thúc.{' '}
                  <Link to="/app/lots/profit" className="font-bold text-brand-ink">
                    Xem lãi lô
                  </Link>
                </Trans>
              </div>
            </IosSection>
          ) : (
            <>
              <IosSection title={t`Giá và người mua`}>
                <label className={ROW}>
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="text-[15px] text-ink">
                      <Trans>Giá chốt</Trans>
                    </span>
                    <span className="text-[12px] text-ink-muted">
                      <Trans>đ/kg hơi · dự kiến</Trans>{' '}
                      {moneyOf(plan.items[0]?.expectedPricePerKg ?? 0)}
                    </span>
                  </span>
                  <input
                    inputMode="numeric"
                    value={price}
                    onChange={(x) => setPrice(x.target.value.replace(/\D/g, ''))}
                    className={INPUT}
                  />
                </label>
                <label className={ROW}>
                  <span className="flex-1 text-[15px] text-ink">
                    <Trans>Người mua</Trans>
                  </span>
                  <input
                    value={buyer}
                    maxLength={200}
                    onChange={(x) => setBuyer(x.target.value)}
                    className={INPUT}
                  />
                </label>
                <label className={ROW}>
                  <span className="flex-1 text-[15px] text-ink">
                    <Trans>Số phiếu cân</Trans>
                  </span>
                  <input
                    value={slip}
                    maxLength={150}
                    placeholder={t`không bắt buộc`}
                    onChange={(x) => setSlip(x.target.value)}
                    className={INPUT}
                  />
                </label>
              </IosSection>
              <p className="m-0 px-4 text-[13px] leading-5 text-ink-muted">
                <Trans>
                  Chỉ con đã cân được bán; con chưa cân hoặc bị bỏ qua ở lại lô. Giá này vào lịch sử
                  giá bán.
                </Trans>
              </p>
            </>
          )}
        </Side>
      }
    />
  );
};

export default LotSalePage;
