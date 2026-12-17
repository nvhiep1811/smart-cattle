import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { ChevronRight, CircleCheck, Hourglass, Minus, Plus, RotateCcw, Sprout } from 'lucide-react';
import { useOverview, useRegions } from '@/hooks/queries/admin/useDashboard';
import { formatNumber, formatVnd } from '@/utils/format';
import { PlatformGlobe, type GlobeCountry, type GlobeHandle } from '../components/PlatformGlobe';
import { periodRange } from '../period';

// Design: "SmartCattle Super Admin · Tổng quan" (D1) — https://claude.ai/artifact/KmjBpSzbZAjvDa2kAozek9
// The board is space: the globe of the countries with farms fills it and every block floats over it as glass.
// Revenue now on top; farms, paying split and accounts on the left; revenue by month and farms by plan on the
// right; the picked country's numbers beside the globe; orders waiting at the bottom. Dark in both themes.
// Every number is live (GET /admin/stats/overview and /admin/stats/regions); nothing is sample data.

const GLASS =
  'pointer-events-auto rounded-[20px] bg-[linear-gradient(180deg,rgba(255,255,255,.08),rgba(255,255,255,.035))] shadow-[inset_0_0_0_1px_rgba(255,255,255,.1),inset_0_1px_0_rgba(255,255,255,.14),0_24px_48px_-28px_rgba(0,0,0,.85)] backdrop-blur-[22px] backdrop-saturate-150';
const GREEN = 'text-[#4ade80]';
const AMBER = 'text-[#fbbf24]';
/** Plan colours, validated for this surface with the dataviz palette script. */
const PLAN_COLORS = ['#16a34a', '#0284c7', '#d97706', '#8b5cf6', '#ec4899'];

const compactVnd = (n: number, billionSuffix: string): string => {
  if (n >= 1_000_000_000) {
    return `${new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 1 }).format(n / 1_000_000_000)}${billionSuffix}`;
  }
  if (n >= 1_000_000) {
    return `${new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 1 }).format(n / 1_000_000)}tr`;
  }
  if (n >= 1_000) {
    return `${new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 0 }).format(n / 1_000)}k`;
  }
  return `${n}`;
};

export const DashboardPage: React.FC = () => {
  const { t } = useLingui();
  const { from, to } = useMemo(() => periodRange('last6Months'), []);
  const overview = useOverview(from, to);
  const world = useRegions('world', from, to);
  const slot = useRef<HTMLDivElement>(null);
  const globe = useRef<GlobeHandle>(null);
  const [picked, setPicked] = useState<string>();
  const [hoveredMonth, setHoveredMonth] = useState<number | null>(null);

  const o = overview.data;
  const regions = world.data;
  // Countries that have farms or money, as the globe and the list show them (unknown country left out).
  const countries: GlobeCountry[] = useMemo(
    () =>
      (regions?.items ?? [])
        .filter((c) => c.code !== 'UNKNOWN' && (c.totalFarms > 0 || c.subscriptionRevenueVnd > 0))
        .map((c) => {
          const farms = formatNumber(c.totalFarms);
          return { iso: c.code, name: c.name, live: true, tag: t`${farms} trại` };
        }),
    [regions, t],
  );
  const current = countries.find((c) => c.iso === picked) ?? countries[0];
  const liveRow = regions?.items.find((c) => c.code === current?.iso);

  const months = o?.revenueByMonth ?? [];
  const thisMonth = months[months.length - 1];
  const lastMonth = months[months.length - 2];
  const month = thisMonth ? Number(thisMonth.month.slice(5, 7)) : null;
  const prevMonthNum = lastMonth ? Number(lastMonth.month.slice(5, 7)) : null;
  const mtdDelta =
    thisMonth && o && o.prevMonthMtdRevenueVnd > 0
      ? Math.round(
          ((thisMonth.amountVnd - o.prevMonthMtdRevenueVnd) / o.prevMonthMtdRevenueVnd) * 100,
        )
      : null;
  const yearText = thisMonth?.month.slice(0, 4) ?? String(new Date().getFullYear());
  const ytdPaidCountText = formatNumber(o?.ytdPaidCount ?? 0);
  const payingFarmsText = formatNumber(o?.payingFarms ?? 0);
  const lastMonthAmountText = lastMonth ? formatVnd(lastMonth.amountVnd) : '';

  const payRate = o && o.totalFarms ? Math.round((o.payingFarms / o.totalFarms) * 100) : 0;
  const worldFarms = (regions?.items ?? []).reduce((n, c) => n + c.totalFarms, 0);
  const domesticFarms = regions?.items.find((c) => c.code === 'VN')?.totalFarms ?? 0;
  const domesticRate = worldFarms ? Math.round((domesticFarms / worldFarms) * 100) : 0;
  const plans = o?.farmsByPlan ?? [];
  const planTotal = plans.reduce((sum, p) => sum + p.farms, 0) || 1;
  const planTop = Math.max(1, ...plans.map((p) => p.farms));

  // Monthly revenue bar chart state & totals.
  const barTop = Math.max(1, ...months.map((m) => m.amountVnd));
  const totalWindowPaidCount = months.reduce((sum, m) => sum + m.paidCount, 0);
  const focusedMonth = hoveredMonth !== null ? months[hoveredMonth] : null;
  const focusedMonthNum = focusedMonth ? Number(focusedMonth.month.slice(5, 7)) : null;
  const focusedMonthYear = focusedMonth ? focusedMonth.month.slice(0, 4) : '';
  const activeChartAmount = focusedMonth ? focusedMonth.amountVnd : (o?.revenueVnd ?? 0);
  const activeChartTxText = formatNumber(
    focusedMonth ? focusedMonth.paidCount : totalWindowPaidCount,
  );

  // Customer account breakdown (excludes SUPER_ADMIN; always sums to 100%).
  const customerTotal = o?.customerAccounts ?? 0;
  const customerBase = Math.max(1, customerTotal);
  const ownerCount = o?.customerOwnerAccounts ?? 0;
  const workerCount = o?.customerWorkerAccounts ?? 0;
  const unassignedCount = o?.unassignedAccounts ?? 0;
  const newCustomerCount = o?.newCustomerAccounts ?? 0;
  const newCustomerText = formatNumber(newCustomerCount);
  const disabledCustomerCount = o?.disabledCustomerAccounts ?? 0;
  const disabledCustomerText = formatNumber(disabledCustomerCount);

  const monthName = month ?? '';
  const mtdDeltaAbs = mtdDelta !== null ? Math.abs(mtdDelta) : 0;
  const mtdArrow = mtdDelta !== null && mtdDelta >= 0 ? '▲' : '▼';
  const prevMonthLabel = prevMonthNum ?? '';

  return (
    // The globe needs 600 px; on a shorter window this page scrolls inside itself, never the console frame.
    <div className="h-full overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
      <section
        aria-label={t`Tổng quan nền tảng`}
        className="dark relative h-full min-h-[600px] overflow-hidden bg-[#02060a] font-sans text-ink tabular-nums"
      >
        <h1 className="sr-only">{t`Tổng quan`}</h1>
        <PlatformGlobe
          ref={globe}
          countries={countries}
          selected={current?.iso}
          onPick={setPicked}
          slot={slot}
          label={t`Quả cầu các quốc gia SmartCattle đang phát hành và sắp mở rộng`}
        />
        <span
          aria-hidden
          className="pointer-events-none absolute inset-0 bg-[radial-gradient(120%_90%_at_60%_50%,transparent_55%,rgba(2,6,10,.55))]"
        />

        <div className="pointer-events-none absolute inset-0 grid grid-cols-1 grid-rows-[auto_minmax(0,1fr)] gap-4 p-4 md:pl-[calc(1rem+var(--platform-pill-inset,0px))] lg:grid-cols-[232px_minmax(0,1fr)_248px] xl:grid-cols-[280px_minmax(0,1fr)_300px]">
          {/* top: cash collected this month, calendar-year total, and monthly recurring rate */}
          <div className="hidden lg:block" />
          <div className="flex justify-center">
            <div className={`${GLASS} flex max-w-full items-center gap-5 px-5 py-3 xl:px-6`}>
              <div className="flex flex-col">
                <span className="text-[12px] text-ink-muted">{t`Đã thu tháng ${monthName}`}</span>
                <span className="mt-0.5 flex items-baseline gap-2.5">
                  <b className="whitespace-nowrap text-[26px] font-extrabold leading-[32px] tracking-[-0.03em] text-white xl:text-[30px] xl:leading-[36px]">
                    {thisMonth ? formatVnd(thisMonth.amountVnd) : '—'}
                  </b>
                  {mtdDelta !== null ? (
                    <span
                      className={`whitespace-nowrap rounded-md px-2 text-[11.5px] font-bold leading-[22px] ${mtdDelta >= 0 ? `bg-[#4ade80]/14 ${GREEN}` : 'bg-danger/20 text-danger'}`}
                    >
                      {t`${mtdArrow} ${mtdDeltaAbs}% cùng kỳ T${prevMonthLabel}`}
                    </span>
                  ) : (
                    lastMonth && (
                      <span className="whitespace-nowrap rounded-md bg-white/8 px-2 text-[11.5px] font-semibold leading-[22px] text-[#cfe3da]">
                        {t`T${prevMonthLabel}: ${lastMonthAmountText}`}
                      </span>
                    )
                  )}
                </span>
              </div>
              <span aria-hidden className="hidden h-11 w-px bg-white/10 sm:block" />
              <Link
                to="/payments"
                className="group hidden flex-col gap-0.5 rounded-lg px-1.5 py-0.5 no-underline transition-colors hover:bg-white/6 focus-visible:outline-2 focus-visible:outline-[#4ade80] sm:flex"
              >
                <span className="text-[12px] text-ink-muted">{t`Đã thu ${yearText}`}</span>
                <b className="whitespace-nowrap text-[16px] leading-5 text-white">
                  {o ? formatVnd(o.ytdRevenueVnd) : '—'}
                </b>
                <span className="text-[11px] text-ink-muted group-hover:text-[#cfe3da]">
                  {t`${ytdPaidCountText} giao dịch`}
                </span>
              </Link>
              <span aria-hidden className="hidden h-11 w-px bg-white/10 sm:block" />
              <div className="hidden flex-col gap-0.5 sm:flex">
                <span className="whitespace-nowrap text-[12px] text-ink-muted">
                  {t`Định kỳ / tháng (MRR)`}
                </span>
                <b className="whitespace-nowrap text-[16px] leading-5 text-white">
                  {o ? formatVnd(o.mrrVnd) : '—'}
                </b>
                <span className="whitespace-nowrap text-[11px] text-ink-muted">
                  {t`${payingFarmsText} trại trả phí`}
                </span>
              </div>
            </div>
          </div>
          <div className="hidden lg:block" />

          {/* left: farms & customer accounts */}
          <div className="hidden min-h-0 flex-col gap-4 lg:flex">
            <section className={`${GLASS} px-5 py-4`}>
              <span className="text-[13px] text-ink-muted">{t`Trang trại`}</span>
              <b className="block text-[34px] font-extrabold leading-10 text-white">
                {o ? formatNumber(o.totalFarms) : '—'}
              </b>
              <span className={`text-[12.5px] font-semibold ${GREEN}`}>
                {o ? t`+${{ newFarms: o.newFarms }} trại mới trong kỳ` : ''}
              </span>
            </section>
            <section
              className={`${GLASS} flex flex-col px-4 py-1.5 [&>*+*]:border-t [&>*+*]:border-white/8`}
            >
              {[
                {
                  icon: CircleCheck,
                  tone: GREEN,
                  label: t`Đang trả phí`,
                  value: o?.payingFarms ?? 0,
                },
                {
                  icon: Sprout,
                  tone: 'text-[#cbd5e1]',
                  label: t`Miễn phí`,
                  value: o?.freeFarms ?? 0,
                },
                {
                  icon: Hourglass,
                  tone: AMBER,
                  label: t`Bị tạm ngưng`,
                  value: o?.suspendedFarms ?? 0,
                },
              ].map((row) => (
                <div key={row.label} className="flex h-16 items-center gap-3.5">
                  <span
                    className={`flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-white/8 ${row.tone}`}
                  >
                    <row.icon className="h-[19px] w-[19px]" aria-hidden />
                  </span>
                  <span className="flex flex-1 flex-col">
                    <span className="text-[12.5px] text-ink-muted">{row.label}</span>
                    <b className="text-[19px] text-white">{formatNumber(row.value)}</b>
                  </span>
                  <span className="text-[12.5px] font-semibold text-ink-muted">
                    {o && o.totalFarms ? `${Math.round((row.value / o.totalFarms) * 100)}%` : ''}
                  </span>
                </div>
              ))}
            </section>
            <section
              className={`${GLASS} flex min-h-0 flex-1 flex-col justify-center gap-3 px-5 py-4`}
            >
              <div className="flex items-center justify-between gap-2">
                <Link
                  to="/users"
                  className="inline-flex items-center gap-1 text-[11.5px] font-bold tracking-[.12em] text-[#cfe3da] no-underline hover:text-white focus-visible:outline-2 focus-visible:outline-[#4ade80]"
                >
                  {t`TÀI KHOẢN KHÁCH`}
                  <ChevronRight className="h-3.5 w-3.5 text-ink-muted" aria-hidden />
                </Link>
                {newCustomerCount > 0 && (
                  <span className={`text-[11.5px] font-semibold ${GREEN}`}>
                    {t`+${newCustomerText} mới`}
                  </span>
                )}
              </div>
              <div className="flex items-baseline justify-between gap-2">
                <b className="text-[32px] font-extrabold leading-9 text-white">
                  {o ? formatNumber(customerTotal) : '—'}
                </b>
                {disabledCustomerCount > 0 && (
                  <Link
                    to="/users?f=locked"
                    className="rounded-md bg-danger/20 px-2 py-0.5 text-[11.5px] font-bold text-danger no-underline hover:bg-danger/30"
                  >
                    {t`${disabledCustomerText} khoá`}
                  </Link>
                )}
              </div>
              <div
                aria-hidden
                className="flex h-1.5 w-full overflow-hidden rounded-full bg-white/8"
              >
                {ownerCount > 0 && (
                  <span
                    className="h-full bg-[#4ade80]"
                    style={{ width: `${(ownerCount / customerBase) * 100}%` }}
                  />
                )}
                {workerCount > 0 && (
                  <span
                    className="h-full bg-[#f59e0b]"
                    style={{ width: `${(workerCount / customerBase) * 100}%` }}
                  />
                )}
                {unassignedCount > 0 && (
                  <span
                    className="h-full bg-[#60a5fa]"
                    style={{ width: `${(unassignedCount / customerBase) * 100}%` }}
                  />
                )}
              </div>
              <div className="flex flex-col gap-1.5 border-t border-white/8 pt-2.5 text-[12.5px]">
                {[
                  { dot: 'bg-[#4ade80]', label: t`Chủ trại`, value: ownerCount },
                  { dot: 'bg-[#f59e0b]', label: t`Nhân viên`, value: workerCount },
                  { dot: 'bg-[#60a5fa]', label: t`Chưa thuộc trại`, value: unassignedCount },
                ].map((item) => (
                  <div key={item.label} className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-2 text-[#cfe3da]">
                      <span aria-hidden className={`h-2 w-2 rounded-full ${item.dot}`} />
                      {item.label}
                    </span>
                    <b className="text-[14px] text-white">{o ? formatNumber(item.value) : '—'}</b>
                  </div>
                ))}
              </div>
            </section>
          </div>

          {/* centre: the open space for the globe; the country island and the controls float at its edges */}
          <div className="flex min-h-0 flex-col gap-4">
            <div className="relative flex min-h-0 flex-1 gap-4">
              {current && (
                <div className={`${GLASS} w-[248px] shrink-0 self-start p-3.5`}>
                  <div className="flex items-center gap-2">
                    <span
                      aria-hidden
                      className="h-2 w-2 rounded-full bg-[#4ade80] shadow-[0_0_8px_#4ade80]"
                    />
                    <b className="truncate text-[15px] text-white">{current.name}</b>
                    <span className={`ml-auto text-[11px] font-bold leading-5 ${GREEN}`}>
                      {t`Đang phát hành`}
                    </span>
                  </div>
                  <div className="my-3 grid grid-cols-2 gap-2.5">
                    {liveRow && (
                      <>
                        <Stat value={formatNumber(liveRow.totalFarms)} label={t`trại`} />
                        <Stat
                          value={formatVnd(liveRow.subscriptionRevenueVnd)}
                          label={t`doanh thu kỳ`}
                          small
                          wide
                        />
                      </>
                    )}
                  </div>
                  <div className="border-t border-white/8 pt-2 pb-1">
                    <span className="flex items-center gap-1.5 px-2 pb-1 text-[11px] font-bold tracking-[.1em] text-ink-muted">
                      <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-[#4ade80]" />
                      {t`ĐANG PHÁT HÀNH`}
                    </span>
                    {countries.map((c) => {
                      const on = c.iso === current.iso;
                      return (
                        <button
                          key={c.iso}
                          type="button"
                          aria-pressed={on}
                          onClick={() => setPicked(c.iso)}
                          className={`flex h-[30px] w-full cursor-pointer items-center gap-2.5 rounded-lg border-0 px-2 text-left text-[13px] text-ink focus-visible:outline-2 focus-visible:outline-[#4ade80] ${on ? 'bg-[#4ade80]/12 font-bold' : 'bg-transparent hover:bg-white/6'}`}
                        >
                          <span className="flex-1 truncate">{c.name}</span>
                          <span className="text-[12px] text-ink-muted">{c.tag}</span>
                        </button>
                      );
                    })}
                  </div>
                </div>
              )}

              {/* where the globe sits: measured to centre it here */}
              <div ref={slot} className="relative min-w-0 flex-1">
                <div
                  className={`${GLASS} absolute right-0 top-1/2 flex -translate-y-1/2 flex-col rounded-2xl p-1`}
                >
                  <ControlButton
                    icon={Plus}
                    label={t`Phóng to`}
                    onClick={() => globe.current?.zoom(0.65)}
                  />
                  <span aria-hidden className="mx-2 my-0.5 h-px bg-white/12" />
                  <ControlButton
                    icon={Minus}
                    label={t`Thu nhỏ`}
                    onClick={() => globe.current?.zoom(1.5)}
                  />
                  <span aria-hidden className="mx-2 my-0.5 h-px bg-white/12" />
                  <ControlButton
                    icon={RotateCcw}
                    label={t`Về trang trại chính`}
                    onClick={() => globe.current?.home()}
                  />
                </div>
              </div>
            </div>

            {/* bottom: orders waiting and two rates, one island */}
            <div className="flex justify-center">
              <section className={`${GLASS} flex items-center gap-6 px-5 py-3`}>
                <span className="flex min-w-[180px] flex-col">
                  <span className="flex items-center gap-2 text-[12.5px] font-semibold text-[#cfe3da]">
                    <span aria-hidden className="h-2 w-2 rounded-full bg-[#fbbf24]" />
                    {t`Đơn chờ thanh toán`}
                  </span>
                  <b className="text-[28px] text-white">
                    {o ? formatNumber(o.pendingOrders) : '—'}
                  </b>
                  <span className={`text-[12px] font-semibold ${AMBER}`}>
                    {t`${{ reconciliationOrders: o?.reconciliationOrders ?? 0 }} cần đối soát`}
                  </span>
                </span>
                <span aria-hidden className="w-px self-stretch bg-white/10" />
                <Ring value={payRate} label={t`Trả phí`} color="#4ade80" />
                <Ring value={domesticRate} label={t`Trong nước`} color="#38bdf8" />
              </section>
            </div>
          </div>

          {/* right: monthly cash revenue bars, farms by plan */}
          <div className="hidden min-h-0 flex-col gap-4 lg:flex">
            <section
              className={`${GLASS} px-5 pt-4 pb-3.5`}
              onMouseLeave={() => setHoveredMonth(null)}
            >
              <div className="flex items-baseline justify-between gap-2">
                <span className="text-[12.5px] text-ink-muted">
                  {focusedMonthNum !== null
                    ? t`Tháng ${focusedMonthNum}/${focusedMonthYear}`
                    : t`Thực thu 6 tháng`}
                </span>
                <span className="text-[11.5px] text-ink-muted">
                  {t`${activeChartTxText} giao dịch`}
                </span>
              </div>
              <b className="mt-0.5 block text-[24px] font-extrabold leading-8 text-white">
                {o ? formatVnd(activeChartAmount) : '—'}
              </b>
              <div className="mt-3 flex h-[104px] items-end gap-2">
                {months.map((m, i) => {
                  const isCurrent = i === months.length - 1;
                  const isFocused = hoveredMonth === i;
                  const mNum = Number(m.month.slice(5, 7));
                  const mFull = formatVnd(m.amountVnd);
                  const mCount = m.paidCount;
                  const barPct = m.amountVnd > 0 ? Math.max(16, (m.amountVnd / barTop) * 100) : 0;
                  return (
                    <button
                      key={m.month}
                      type="button"
                      aria-label={t`Tháng ${mNum}: ${mFull}, ${mCount} giao dịch`}
                      onMouseEnter={() => setHoveredMonth(i)}
                      onFocus={() => setHoveredMonth(i)}
                      onBlur={() => setHoveredMonth((prev) => (prev === i ? null : prev))}
                      className="group flex h-full min-w-0 flex-1 cursor-pointer flex-col items-center justify-end gap-1.5 border-0 bg-transparent p-0 focus-visible:outline-2 focus-visible:outline-[#4ade80]"
                    >
                      <span
                        className={`h-3.5 text-[10.5px] font-semibold leading-none tabular-nums ${
                          m.amountVnd > 0
                            ? isFocused
                              ? 'text-white'
                              : 'text-[#86efac]'
                            : 'text-transparent'
                        }`}
                      >
                        {m.amountVnd > 0 ? compactVnd(m.amountVnd, t`tỷ`) : '0'}
                      </span>
                      <div className="flex w-full flex-1 items-end justify-center">
                        {m.amountVnd > 0 ? (
                          <span
                            className={`block w-full max-w-[26px] rounded-t-[6px] rounded-b-[2px] bg-[linear-gradient(180deg,#4ade80,#16a34a)] transition-all duration-150 ${
                              isFocused
                                ? 'brightness-115 shadow-[0_0_12px_rgba(74,222,128,.45)]'
                                : 'opacity-85 group-hover:opacity-100'
                            }`}
                            style={{ height: `${barPct}%` }}
                          />
                        ) : isCurrent ? (
                          <span
                            className={`block h-4 w-full max-w-[26px] rounded-t-[6px] rounded-b-[2px] border border-dashed transition-colors ${
                              isFocused
                                ? 'border-[#4ade80] bg-[#4ade80]/18'
                                : 'border-[#4ade80]/45 bg-[#4ade80]/8'
                            }`}
                          />
                        ) : (
                          <span
                            className={`block h-[3px] w-full max-w-[26px] rounded-full transition-colors ${
                              isFocused ? 'bg-white/45' : 'bg-white/15'
                            }`}
                          />
                        )}
                      </div>
                      <span
                        className={`inline-flex items-center gap-1 text-[11px] leading-none tabular-nums ${
                          isFocused || isCurrent ? 'font-bold text-white' : 'text-ink-muted'
                        }`}
                      >
                        {`T${mNum}`}
                        {isCurrent && (
                          <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-[#4ade80]" />
                        )}
                      </span>
                    </button>
                  );
                })}
              </div>
            </section>
            <section className={`${GLASS} flex min-h-0 flex-1 flex-col px-5 py-4`}>
              <div className="flex items-baseline justify-between">
                <b className="text-[18px] text-white">{t`Phân bố gói`}</b>
                <span className="text-[12px] text-ink-muted">{t`% số trại`}</span>
              </div>
              <div className="flex min-h-[100px] flex-1 items-end gap-2.5 px-0.5 pt-4">
                {plans.map((p, i) => (
                  <div
                    key={p.planName}
                    title={t`${{ planName: p.planName }}: ${{ farmCount: p.farms }} trại`}
                    className="flex h-full flex-1 flex-col items-center justify-end gap-1.5"
                  >
                    <span className="text-[12px] font-bold text-ink">
                      {Math.round((p.farms / planTotal) * 100)}%
                    </span>
                    <span
                      className="block min-h-1.5 w-full rounded-t-md rounded-b-sm"
                      style={{
                        height: `${(p.farms / planTop) * 100}%`,
                        background: PLAN_COLORS[i % PLAN_COLORS.length],
                      }}
                    />
                  </div>
                ))}
              </div>
              <div className="mt-3.5 flex flex-col border-t border-white/8 pt-2.5">
                {plans.map((p, i) => (
                  <div
                    key={p.planName}
                    className="flex h-[26px] items-center gap-2.5 text-[12.5px]"
                  >
                    <span
                      aria-hidden
                      className="h-2.5 w-2.5 rounded-[3px]"
                      style={{ background: PLAN_COLORS[i % PLAN_COLORS.length] }}
                    />
                    <span className="flex-1 truncate text-[#cfe3da]">{p.planName}</span>
                    <b className="text-white">{formatNumber(p.farms)}</b>
                  </div>
                ))}
              </div>
            </section>
          </div>
        </div>
      </section>
    </div>
  );
};

const ControlButton: React.FC<{ icon: React.ElementType; label: string; onClick: () => void }> = ({
  icon: Icon,
  label,
  onClick,
}) => (
  <button
    type="button"
    aria-label={label}
    title={label}
    onClick={onClick}
    className="flex h-9 w-9 cursor-pointer items-center justify-center rounded-xl border-0 bg-transparent text-ink hover:bg-white/8 focus-visible:outline-2 focus-visible:outline-[#4ade80]"
  >
    <Icon className="h-4 w-4" aria-hidden />
  </button>
);

const Stat: React.FC<{
  value: string;
  label: string;
  small?: boolean;
  tone?: string;
  /** Takes the whole row (money). */
  wide?: boolean;
}> = ({ value, label, small, tone, wide }) => (
  <span className={`flex min-w-0 flex-col ${wide ? 'col-span-2' : ''}`}>
    <b className={`truncate ${small ? 'text-[16px]' : 'text-[22px]'} ${tone ?? 'text-white'}`}>
      {value}
    </b>
    <span className="text-[11.5px] text-ink-muted">{label}</span>
  </span>
);

const Ring: React.FC<{ value: number; label: string; color: string }> = ({
  value,
  label,
  color,
}) => {
  const c = 2 * Math.PI * 44;
  return (
    <div className="relative h-[88px] w-[88px]" title={`${label}: ${value}%`}>
      <svg width="88" height="88" viewBox="0 0 104 104" aria-hidden className="-rotate-90">
        <circle cx="52" cy="52" r="44" fill="none" stroke="rgba(255,255,255,.1)" strokeWidth="6" />
        <circle
          cx="52"
          cy="52"
          r="44"
          fill="none"
          stroke={color}
          strokeWidth="6"
          strokeLinecap="round"
          strokeDasharray={`${((c * value) / 100).toFixed(1)} ${c.toFixed(1)}`}
        />
      </svg>
      <span className="absolute inset-0 flex flex-col items-center justify-center">
        <b className="text-[19px] text-white">
          {value}
          <span className="text-[11px]">%</span>
        </b>
        <span className="text-[10px] leading-3 text-ink-muted">{label}</span>
      </span>
    </div>
  );
};

export default DashboardPage;
