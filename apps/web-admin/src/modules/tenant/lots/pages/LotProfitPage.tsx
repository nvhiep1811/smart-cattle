import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { ArrowDownUp, ClipboardList, Coins, Minus, Plus } from 'lucide-react';
import type { LotEconomics } from '@/api/tenant/lotEconomics';
import { buttonClasses, glassControlClass } from '@/components/ui/classes';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GroupedListbox, type ListGroup } from '@/components/ui/GroupedListbox';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { useLotBoard, useLotEconomics } from '@/hooks/queries/tenant/useLots';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CarePanelHeader } from '../components/CareDayPanel';
import { LotBoardFrame } from '../components/LotBoardFrame';
import { LotMenu } from '../components/LotMenu';
import { lotCode } from '../lotLabels';
import {
  addDays,
  daysBetween,
  defaultScenario,
  kgOf,
  lotProfit,
  moneyOf,
  signedTr,
  trOf,
  type CowRow,
  type LotProfit,
  type Scenario,
} from '../lotProfit';
import { lotKpis } from '../lotKpis';

// Design: "SmartCattle UI Chủ Trang Trại" · Lô nuôi / Mô phỏng lãi (lãi lô theo từng con) —
// https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN. Built like Lịch chăm sóc: the lot picker in the glass toolbar, the
// cows on the main sheet under the green band (the lot's profit), the scenario and comparisons in the side sheet.
// A live lot is carried to a sale day cow by cow; a sold lot reads as it was sold that year.

type Sort = 'low' | 'high' | 'code';

const GRID =
  'md:grid-cols-[minmax(0,1.15fr)_minmax(0,0.95fr)_minmax(0,1.05fr)_68px_minmax(0,0.95fr)_98px]';
const UP = 'text-[#15803d] dark:text-[#4ade80]';
const DOWN = 'text-danger';
const STATE: Record<CowRow['state'], string> = {
  get live() {
    return t`Đang nuôi`;
  },
  get sold() {
    return t`Đã bán`;
  },
  get dead() {
    return t`Chết, loại`;
  },
  get moved() {
    return t`Đã chuyển lô`;
  },
};
const dmy = (d: string | null | undefined) =>
  d ? `${d.slice(8, 10)}/${d.slice(5, 7)}/${d.slice(0, 4)}` : '—';
const tone = (v: number) => (v < 0 ? DOWN : UP);

/** A lever of the scenario on an iOS row: what it is, then − value +. */
const StepRow: React.FC<{
  label: string;
  sub: string;
  value: string;
  onDown: () => void;
  onUp: () => void;
  downLabel: string;
  upLabel: string;
}> = ({ label, sub, value, onDown, onUp, downLabel, upLabel }) => {
  const step =
    'inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line focus-visible:outline-2 focus-visible:outline-focus';
  return (
    <div className="flex min-h-14 items-center gap-3 px-4 py-2">
      <span className="flex min-w-0 flex-1 flex-col">
        <span className="text-[14.5px] text-ink">{label}</span>
        <span className="text-[12px] text-ink-muted">{sub}</span>
      </span>
      <span className="flex shrink-0 items-center gap-1">
        <button type="button" aria-label={downLabel} onClick={onDown} className={step}>
          <Minus className="h-4 w-4" aria-hidden />
        </button>
        <strong className="min-w-[72px] text-center text-[14.5px] text-ink tabular-nums">
          {value}
        </strong>
        <button type="button" aria-label={upLabel} onClick={onUp} className={step}>
          <Plus className="h-4 w-4" aria-hidden />
        </button>
      </span>
    </div>
  );
};

const LotProfitPage: React.FC = () => {
  const { t } = useLingui();
  const { role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const board = useLotBoard();
  const [params, setParams] = useSearchParams();
  const lots = useMemo(
    () =>
      [...(board.data?.lots ?? [])]
        .filter((l) => l.id)
        .sort((a, b) => ((a.startDate ?? '') < (b.startDate ?? '') ? 1 : -1)),
    [board.data],
  );
  const live = lots.filter((l) => l.status !== 'COMPLETED');
  const sold = lots.filter((l) => l.status === 'COMPLETED');
  const lotId = params.get('lot') ?? live[0]?.id ?? sold[0]?.id ?? null;
  const lot = lots.find((l) => l.id === lotId) ?? null;
  const economics = useLotEconomics(lotId, owner);
  const [edited, setEdited] = useState<Record<string, Scenario>>({});
  const [sort, setSort] = useState<Sort>('low');
  const [cowId, setCowId] = useState<string | null>(null);
  const e = economics.data ?? null;
  const base = useMemo(() => (e ? defaultScenario(e) : null), [e]);
  const s = (e && edited[e.lotId]) || base;
  const p = useMemo(() => (e && s ? lotProfit(e, s) : null), [e, s]);
  const setScenario = (next: Scenario | null) =>
    e &&
    setEdited((now) => {
      const copy = { ...now };
      if (next) copy[e.lotId] = next;
      else delete copy[e.lotId];
      return copy;
    });
  const pickLot = (id: string) => {
    setCowId(null);
    setParams({ lot: id }, { replace: true });
  };

  if (!owner) {
    return (
      <LotBoardFrame
        title={t`Mô phỏng lãi`}
        toolbar={null}
        isLoading={false}
        error={null}
        onRetry={() => undefined}
        mainLabel={t`Lãi từng con`}
        main={
          <div className="p-8">
            <EmptyState
              icon={<Coins className="h-6 w-6" />}
              title={t`Chỉ chủ trại xem được lãi lô`}
            />
          </div>
        }
        asideLabel={t`Kịch bản`}
        aside={null}
      />
    );
  }

  return (
    <LotBoardFrame
      title={t`Mô phỏng lãi`}
      isLoading={board.isLoading || economics.isLoading}
      error={board.error ?? economics.error}
      onRetry={() => void Promise.all([board.refetch(), economics.refetch()])}
      isEmpty={!!board.data && !lot}
      empty={{
        icon: <Coins />,
        title: t`Chưa có lô nào`,
        description: t`Nhập một lô để xem lãi theo từng con.`,
        action: (
          <Link
            to="/app/lots"
            className={`${buttonClasses({ variant: 'brand', size: 'compact' })} no-underline`}
          >
            {t`Mở danh sách lô`}
          </Link>
        ),
      }}
      toolbar={
        lot ? (
          <>
            <LotMenu
              label={t`Lô`}
              badge={lotCode(lot.name ?? t`Lô`)}
              current={lot.name ?? t`Lô`}
              selectedId={lotId}
              onPick={pickLot}
              groups={[
                {
                  title: t`Lô đang nuôi · mô phỏng`,
                  items: live.map((l) => ({
                    id: l.id!,
                    name: l.name ?? t`Lô`,
                    sub: t`nhập ${{ startDate: dmy(l.startDate) }}`,
                  })),
                },
                {
                  title: t`Lô đã bán · số thực`,
                  items: sold.map((l) => ({
                    id: l.id!,
                    name: l.name ?? t`Lô`,
                    sub: t`nhập ${{ startDate: dmy(l.startDate) }}`,
                  })),
                },
              ]}
            />
            <span className="flex min-w-0 flex-col px-2">
              <strong className="truncate text-[14px] text-ink">
                {p
                  ? p.sold
                    ? t`Lô đã bán · số thực của đợt bán`
                    : t`Lô đang nuôi · mô phỏng tới ngày xuất`
                  : ' '}
              </strong>
              <span className="truncate text-[12.5px] text-ink-muted">
                <Trans>Lãi lô = cộng lãi từng con</Trans>
              </span>
            </span>
            {p && !p.sold && (
              <Link
                to={`/app/lots/sale?lot=${lotId}`}
                className={`${glassControlClass} ml-auto font-bold text-ink no-underline hover:bg-white/80 dark:hover:bg-white/10`}
              >
                <ClipboardList className="h-4 w-4" aria-hidden />

                <Trans>Lập phiếu xuất bán</Trans>
              </Link>
            )}
          </>
        ) : null
      }
      mainLabel={t`Lãi từng con`}
      main={
        e && p && s ? (
          <CowsSheet
            e={e}
            p={p}
            s={s}
            sort={sort}
            onSort={setSort}
            cowId={cowId}
            onCow={setCowId}
          />
        ) : (
          <div className="flex flex-1 items-center justify-center p-8">
            <EmptyState
              icon={<Coins className="h-6 w-6" />}
              title={t`Chưa có lô nào`}
              description={t`Nhập một lô để xem lãi theo từng con.`}
            />
          </div>
        )
      }
      asideLabel={t`Kịch bản và so sánh`}
      aside={
        e && p && s ? (
          <SideSheet
            e={e}
            p={p}
            s={s}
            dirty={!!edited[e.lotId]}
            set={setScenario}
            cow={p.rows.find((r) => r.id === cowId) ?? null}
            onLot={pickLot}
          />
        ) : null
      }
    />
  );
};

const CowsSheet: React.FC<{
  e: LotEconomics;
  p: LotProfit;
  s: Scenario;
  sort: Sort;
  onSort: (s: Sort) => void;
  cowId: string | null;
  onCow: (id: string) => void;
}> = ({ e, p, s, sort, onSort, cowId, onCow }) => {
  const { t } = useLingui();
  const order = (list: CowRow[]) =>
    [...list].sort((a, b) =>
      sort === 'code'
        ? a.code.localeCompare(b.code, 'vi')
        : sort === 'low'
          ? a.profit - b.profit
          : b.profit - a.profit,
    );
  const groups: ListGroup<CowRow>[] = [
    {
      key: 'loss',
      name: t`Con lỗ`,
      color: '#dc2626',
      items: order(p.counted.filter((r) => r.profit < 0)),
    },
    {
      key: 'gain',
      name: t`Con lãi`,
      color: '#15803d',
      items: order(p.counted.filter((r) => r.profit >= 0)),
    },
    {
      key: 'moved',
      name: t`Đã chuyển lô · tính ở lô mới`,
      color: '#71717a',
      items: order(p.rows.filter((r) => !r.counted)),
    },
  ];
  const maxAbs = Math.max(1, ...p.counted.map((r) => Math.abs(r.profit)));
  const missing = p.counted.filter((r) => r.purchase == null).length;
  return (
    <>
      <CarePanelHeader
        tile={<Coins className="h-[22px] w-[22px]" aria-hidden />}
        title={`${signedTr(p.profit)} · ${e.lotName}`}
        sub={
          p.sold
            ? t`Lãi thực · ${{ counted: p.counted.length }} con`
            : t`Nếu xuất ${{ saleDate: dmy(s.saleDate) }} · ${{ price: moneyOf(s.price) }}đ/kg · ${{ counted: p.counted.length }} con`
        }
        actions={
          <FilterMenu
            variant="band"
            label={t`Sắp xếp`}
            value={sort}
            allKey="low"
            onChange={onSort}
            options={[
              { key: 'low', label: t`Lãi thấp trước`, icon: ArrowDownUp },
              { key: 'high', label: t`Lãi cao trước`, icon: ArrowDownUp },
              { key: 'code', label: t`Theo mã bò`, icon: ArrowDownUp },
            ]}
          />
        }
      />
      <GroupedListbox
        groups={groups}
        columns={[
          t`Bò`,
          t`Vào lô`,
          p.sold ? t`Xuất bán` : t`Dự kiến xuất`,
          t`Tăng/ngày`,
          t`Chi cho con`,
          t`Lãi con`,
        ]}
        grid={GRID}
        getKey={(r) => r.id}
        selectedKey={cowId ?? undefined}
        onPick={(r) => onCow(r.id)}
        empty={<EmptyState icon={<Coins className="h-6 w-6" />} title={t`Lô chưa có con nào`} />}
        renderRow={(r) => {
          const w = Math.round((Math.abs(r.profit) / maxAbs) * 100);
          return (
            <>
              <span className="flex min-w-0 flex-col">
                <span className="truncate text-[15px] font-bold text-ink tabular-nums">
                  {r.code}
                </span>
                <span
                  className={`truncate text-[12.5px] ${r.state === 'dead' ? 'font-semibold text-danger' : r.sick ? 'font-semibold text-warning' : 'text-ink-muted'}`}
                >
                  {STATE[r.state]}
                  {r.sick ? t` · ${{ sick: r.sick }} lần ốm` : ''}
                </span>
              </span>
              <span className="hidden min-w-0 flex-col md:flex">
                <span className="text-[14px] text-ink tabular-nums">{kgOf(r.inKg)} kg</span>
                <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                  {r.purchase == null ? t`chưa có giá mua` : trOf(r.purchase)}
                </span>
              </span>
              <span className="hidden min-w-0 flex-col md:flex">
                <span className="text-[14px] text-ink tabular-nums">
                  {r.state === 'dead' ? '—' : `${kgOf(r.outKg)} kg`}
                </span>
                <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                  {r.state === 'dead'
                    ? t`ngày ${{ outDate: dmy(r.outDate) }}`
                    : r.state === 'moved'
                      ? t`chuyển ${{ outDate: dmy(r.outDate) }}`
                      : `${trOf(r.revenue)} · ${dmy(r.outDate).slice(0, 5)}`}
                </span>
              </span>
              <span
                className={`hidden text-[14px] tabular-nums md:block ${r.adg != null && r.adg < 0 ? 'font-bold text-warning' : r.ownAdg ? 'text-ink' : 'text-ink-muted'}`}
                title={
                  r.ownAdg
                    ? t`Tăng trọng của chính con này`
                    : t`Chưa cân đủ 2 lần: dùng mức trung bình của lô`
                }
              >
                {r.adg == null ? '—' : r.adg.toLocaleString('vi-VN', { maximumFractionDigits: 2 })}
              </span>
              <span className="hidden min-w-0 flex-col md:flex">
                <span className="text-[14px] text-ink tabular-nums">
                  {trOf(r.costSoFar + r.costAhead)}
                </span>
                <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                  <Trans>đã chi</Trans> {trOf(r.costSoFar)}
                  {r.costAhead ? t` · còn ${{ futureCost: trOf(r.costAhead) }}` : ''}
                </span>
              </span>
              <span className="flex flex-col items-end gap-1">
                <span
                  className={`text-[14.5px] font-bold tabular-nums ${r.counted ? tone(r.profit) : 'text-ink-muted'}`}
                >
                  {r.counted ? signedTr(r.profit) : '—'}
                </span>
                {r.counted && (
                  <span aria-hidden className="flex h-[5px] w-[100px]">
                    <span className="flex flex-1 justify-end">
                      {r.profit < 0 && (
                        <span
                          className="h-full rounded-l-[3px] bg-danger"
                          style={{ width: `${w}%` }}
                        />
                      )}
                    </span>
                    <span className="w-px bg-line" />
                    <span className="flex flex-1">
                      {r.profit >= 0 && (
                        <span
                          className="h-full rounded-r-[3px] bg-[#15803d] dark:bg-[#4ade80]"
                          style={{ width: `${w}%` }}
                        />
                      )}
                    </span>
                  </span>
                )}
              </span>
            </>
          );
        }}
      />
      <div
        className={`grid shrink-0 items-center gap-4 border-t border-line bg-[color-mix(in_srgb,var(--color-surface-sunken)_60%,var(--color-surface))] px-5 py-3 text-[14px] font-bold text-ink tabular-nums ${GRID}`}
      >
        <span>
          <Trans>Cả lô ·</Trans> {p.counted.length} {t`con`}
        </span>
        <span className="hidden md:block">{trOf(p.purchase)}</span>
        <span className="hidden md:block">{trOf(p.revenue)}</span>
        <span className="hidden md:block" />
        <span className="hidden md:block">{trOf(p.keep)}</span>
        <span className={`text-right text-[15px] ${tone(p.profit)}`}>{signedTr(p.profit)}</span>
      </div>
      <p className="m-0 shrink-0 border-t border-line px-4 py-3 text-xs text-ink-muted">
        <Trans>
          Lãi một con = cân xuất × giá − tiền mua − chi riêng của con − phần chi chung của lô (chia
          đều cho các con có trong lô ngày chi)
        </Trans>
        {p.sold ? '' : t` − nuôi tiếp tới ngày xuất`}
        <Trans>. Chi chuồng và chi chung của trại chưa chia vào lô.</Trans>
        {missing ? t` ${missing} con chưa có giá mua.` : ''}
      </p>
    </>
  );
};

const SideSheet: React.FC<{
  e: LotEconomics;
  p: LotProfit;
  s: Scenario;
  dirty: boolean;
  set: (s: Scenario | null) => void;
  cow: CowRow | null;
  onLot: (id: string) => void;
}> = ({ e, p, s, dirty, set, cow, onLot }) => {
  const { t } = useLingui();
  const heads = p.counted.length;
  const k = useMemo(() => lotKpis(e), [e]);
  const soldRows = p.counted.filter((r) => r.state === 'sold');
  const soldKg = soldRows.reduce((t, r) => t + (r.outKg ?? 0), 0);
  const last = soldRows
    .map((r) => r.outDate ?? '')
    .sort()
    .at(-1);
  const step = (n: number) => {
    const next = addDays(s.saleDate, n);
    set({ ...s, saleDate: next < e.today ? e.today : next });
  };
  return (
    <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto p-4">
      {cow && (
        <IosSection
          title={`Con ${cow.code}`}
          aside={
            <Link
              to={`/app/cattle/${cow.id}`}
              className="text-[13px] font-bold text-brand-ink no-underline"
            >
              <Trans>Bản sao số</Trans>
            </Link>
          }
        >
          <IosRow label={t`Vào lô`}>
            {kgOf(cow.inKg)} kg · {cow.purchase == null ? '—' : trOf(cow.purchase)}
          </IosRow>
          <IosRow label={t`Đã chi nuôi`}>{trOf(cow.costSoFar)}</IosRow>
          {cow.costAhead > 0 && <IosRow label={t`Còn tới ngày xuất`}>{trOf(cow.costAhead)}</IosRow>}
          <IosRow label={cow.state === 'live' ? t`Dự kiến bán` : t`Bán được`}>
            {cow.state === 'dead' ? '—' : `${kgOf(cow.outKg)} kg · ${trOf(cow.revenue)}`}
          </IosRow>
          <IosRow label={t`Lãi`}>
            <span className={cow.counted ? tone(cow.profit) : 'text-ink-muted'}>
              {cow.counted ? signedTr(cow.profit) : t`tính ở lô mới`}
            </span>
          </IosRow>
        </IosSection>
      )}
      {p.sold ? (
        <IosSection title={t`Đợt bán ${{ year: last?.slice(0, 4) ?? '' }}`}>
          <IosRow label={t`Ngày bán`}>{dmy(last)}</IosRow>
          <IosRow label={t`Giá bán`}>
            {soldKg ? t`${{ averagePrice: moneyOf(p.revenue / soldKg) }}đ/kg` : '—'}
          </IosRow>
          <IosRow label={t`Bán`}>
            {soldRows.length}/{heads} {t`con`} · {t`TB`}{' '}
            {kgOf(soldRows.length ? soldKg / soldRows.length : null)} kg
          </IosRow>
          <IosRow label={t`Chết, loại`}>
            {p.counted.filter((r) => r.state === 'dead').length} {t`con`}
          </IosRow>
        </IosSection>
      ) : (
        <IosSection
          title={t`Kịch bản bán`}
          aside={
            dirty ? (
              <button
                type="button"
                onClick={() => set(null)}
                className="cursor-pointer border-0 bg-transparent p-0 text-[13px] font-bold text-brand-ink"
              >
                <Trans>Về mặc định</Trans>
              </button>
            ) : undefined
          }
        >
          <StepRow
            label={t`Ngày xuất`}
            sub={t`còn ${{ days: Math.max(0, daysBetween(e.today, s.saleDate)) }} ngày`}
            value={dmy(s.saleDate).slice(0, 5)}
            onDown={() => step(-5)}
            onUp={() => step(5)}
            downLabel={t`Xuất sớm 5 ngày`}
            upLabel={t`Xuất muộn 5 ngày`}
          />
          <StepRow
            label={t`Giá bán`}
            sub={
              e.priceHistory[0]
                ? t`đ/kg · lô trước ${{ averagePrice: moneyOf(e.priceHistory[0].avgPricePerKg ?? 0) }}`
                : t`đ/kg · giả định`
            }
            value={moneyOf(s.price)}
            onDown={() => set({ ...s, price: s.price - 1000 })}
            onUp={() => set({ ...s, price: s.price + 1000 })}
            downLabel={t`Giảm giá 1.000đ`}
            upLabel={t`Tăng giá 1.000đ`}
          />
          <StepRow
            label={t`Tăng trọng`}
            sub={t`mỗi con theo tốc độ riêng`}
            value={`${s.adgPct > 0 ? '+' : ''}${s.adgPct}%`}
            onDown={() => set({ ...s, adgPct: s.adgPct - 5 })}
            onUp={() => set({ ...s, adgPct: s.adgPct + 5 })}
            downLabel={t`Giảm tăng trọng 5%`}
            upLabel={t`Tăng tăng trọng 5%`}
          />
          <StepRow
            label={t`Nuôi/con/ngày`}
            sub={
              e.planFeedPerHeadDay != null
                ? t`theo lịch chăm sóc`
                : s.costPerDay
                  ? t`theo số đã chi`
                  : t`chưa có số: nhập ước tính`
            }
            value={moneyOf(s.costPerDay)}
            onDown={() => set({ ...s, costPerDay: Math.max(0, s.costPerDay - 1000) })}
            onUp={() => set({ ...s, costPerDay: s.costPerDay + 1000 })}
            downLabel={t`Giảm 1.000đ`}
            upLabel={t`Tăng 1.000đ`}
          />
        </IosSection>
      )}
      <IosSection title={t`Tổng quan`}>
        <IosRow label={p.sold ? 'Doanh thu' : t`Doanh thu dự kiến`}>{trOf(p.revenue)}</IosRow>
        <IosRow label={t`Tổng chi`}>{trOf(p.purchase + p.keep)}</IosRow>
        <IosRow label={t`Lãi mỗi con`}>
          <span className={tone(p.profit)}>{heads ? signedTr(p.profit / heads) : '—'}</span>
        </IosRow>
        <IosRow label={t`Con lỗ`}>
          <span className={p.losing.length ? DOWN : ''}>
            {p.losing.length} {t`con`}
          </span>
        </IosRow>
      </IosSection>
      {/* The feedlot measures research reports (lotKpis): a measure without its data shows "—", never a guess. */}
      <IosSection
        title={t`Hiệu quả nuôi`}
        aside={
          <Link
            to={`/app/reports?lot=${e.lotId}`}
            className="text-[13px] font-bold text-brand-ink no-underline"
          >
            <Trans>Tăng trọng & FCR</Trans>
          </Link>
        }
      >
        <IosRow label={t`Ngày nuôi TB`}>
          {k.daysOnFeed == null ? '—' : t`${{ daysOnFeed: Math.round(k.daysOnFeed) }} ngày`}
        </IosRow>
        <IosRow label={t`Tăng trọng TB`}>
          {k.adg == null ? '—' : t`${{ dailyGain: kgOf(k.adg, 2) }} kg/con/ngày`}
        </IosRow>
        <IosRow label={t`Thức ăn / kg tăng`}>
          {k.feedPerKgGain == null ? '—' : t`${{ feedPerGain: kgOf(k.feedPerKgGain, 1) }} kg`}
        </IosRow>
        <IosRow label={t`Hao hụt (chết, loại)`}>{`${kgOf(k.lossPct, 1)}%`}</IosRow>
        <IosRow label={k.ageAtSale ? t`Tuổi lúc bán TB` : t`Tuổi hiện tại TB`}>
          {k.ageMonths == null ? '—' : t`${{ ageMonths: kgOf(k.ageMonths, 1) }} tháng`}
        </IosRow>
      </IosSection>
      <IosSection title={t`Giá bán qua các lô`}>
        {e.priceHistory.length === 0 ? (
          <p className="m-0 px-4 py-3 text-[14px] text-ink-muted">
            <Trans>Trại chưa bán lô nào.</Trans>
          </p>
        ) : (
          e.priceHistory.map((x) => (
            <button
              key={x.lotId}
              type="button"
              onClick={() => onLot(x.lotId)}
              className="flex min-h-12 w-full cursor-pointer items-center justify-between gap-3 border-0 bg-transparent px-4 py-2.5 text-left hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
            >
              <span className="flex min-w-0 flex-col">
                <span
                  className={`truncate text-[14.5px] text-ink ${x.lotId === e.lotId ? 'font-bold' : ''}`}
                >
                  {x.lotName}
                </span>
                <span className="text-[12px] text-ink-muted tabular-nums">
                  {x.heads} {t`con`} · {t`TB`} {kgOf(x.avgWeightKg)} kg · {dmy(x.soldOn)}
                </span>
              </span>
              <strong className="shrink-0 text-[14.5px] text-ink tabular-nums">
                {moneyOf(x.avgPricePerKg ?? 0)}
                <Trans>đ</Trans>
              </strong>
            </button>
          ))
        )}
      </IosSection>
    </div>
  );
};

export default LotProfitPage;
