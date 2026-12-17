import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useMemo, useState } from 'react';
// Day photo: Orbitalscreams, Wikimedia Commons, CC BY-SA 4.0 (see assets/PHOTO-CREDITS.md).
import dayPhoto from '@/assets/day-farm-pasture.jpg';
import farmPhoto from '@/assets/hero-farmer-cattle.webp';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import {
  useExpenses,
  useFinancialSummary,
  useSalesWithLines,
  useWorkBetween,
  useWorkSchedule,
} from '@/hooks/queries/tenant/useDashboard';
import { useFieldRequests } from '@/hooks/queries/tenant/useFieldRequests';
import { useHealthCases } from '@/hooks/queries/tenant/useHealthCases';
import { useInventory } from '@/hooks/queries/tenant/useInventory';
import { useLotBoard } from '@/hooks/queries/tenant/useLots';
import { useReviews, useWorkerPoints } from '@/hooks/queries/tenant/useTaskReviews';
import { useEntitlements, useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useLanguage } from '@/hooks/useLanguage';
import { useTheme } from '@/hooks/useTheme';
import { BottomRow } from '../components/BottomRow';
import { CashIsland } from '../components/CashIsland';
import { LotsIsland } from '../components/LotsIsland';
import { TodayIsland } from '../components/TodayIsland';
import '../dashboard.css';
import {
  buildAgenda,
  buildCash,
  buildLots,
  buildNeeds,
  callName,
  millions,
  stockDays,
  ymd,
} from '../utils/overview';

/** The clock, moved on every minute so the greeting and "today" follow the day. */
const useNow = () => {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const id = window.setInterval(() => setNow(new Date()), 60_000);
    return () => window.clearInterval(id);
  }, []);
  return now;
};

const nextMonth = (month: string, step: number) => {
  const d = new Date(Date.UTC(Number(month.slice(0, 4)), Number(month.slice(5, 7)) - 1 + step, 1));
  return d.toISOString().slice(0, 7);
};

/**
 * Tổng quan: the selected farm today, as glass islands over the farm photo. Money of the month, the running lots,
 * what waits on the owner, today's work, the week, health and the herd, all from the farm's own records; a new farm
 * shows empty islands, never sample numbers.
 */
export const TenantDashboardPage: React.FC = () => {
  const { t } = useLingui();
  const { format } = useLanguage();
  const { theme } = useTheme();
  // Light theme: the farm by day under a lighter veil; dark theme: the same farm at dusk.
  const day = theme === 'light';
  const { user } = useAuth();
  const { currentFarm, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const now = useNow();
  const today = ymd(now);
  const [month, setMonth] = useState(today.slice(0, 7));

  const overview = useBarnOverview();
  const board = useLotBoard();
  const summary = useFinancialSummary(`${month}-01`, `${nextMonth(month, 1)}-01`, owner);
  const expenses = useExpenses(owner);
  const sales = useSalesWithLines(owner);
  const todayWork = useWorkBetween(
    `${today}T00:00:00`,
    `${ymd(new Date(now.getTime() + 86_400_000))}T00:00:00`,
  );
  const schedule = useWorkSchedule();
  const reviews = useReviews('SUBMITTED', owner);
  const cases = useHealthCases('OPEN', owner);
  const requests = useFieldRequests(owner);
  const stock = useInventory(owner);
  const entitlements = useEntitlements();
  const workers = useWorkers();
  const points = useWorkerPoints(today.slice(0, 7));

  const lotName = useMemo(
    () => new Map((board.data?.lots ?? []).map((l) => [l.id, l.name] as const)),
    [board.data],
  );
  const lotOfCow = useMemo(
    () =>
      new Map(
        (board.data?.cattle ?? []).map(
          (c) => [c.id, lotName.get(c.productionBatchId ?? '') ?? ''] as const,
        ),
      ),
    [board.data, lotName],
  );

  const cash = useMemo(
    () =>
      expenses.data && sales.data
        ? buildCash(month, today, expenses.data, sales.data, lotOfCow, format)
        : null,
    [month, today, expenses.data, sales.data, lotOfCow, format],
  );

  const lots = useMemo(
    () =>
      board.data && sales.data && cases.data
        ? buildLots(
            today,
            board.data.lots,
            board.data.cattle,
            board.data.weighed,
            overview.data,
            cases.data,
            sales.data,
            format,
          )
        : null,
    [today, board.data, overview.data, cases.data, sales.data, format],
  );

  const needs = useMemo(
    () =>
      reviews.data && cases.data && requests.data && stock.data
        ? buildNeeds(today, reviews.data, cases.data, requests.data, entitlements.data, stock.data)
        : null,
    [today, reviews.data, cases.data, requests.data, entitlements.data, stock.data],
  );

  const names = useMemo(
    () =>
      new Map(
        (workers.data?.items ?? []).map(
          (w) => [w.id, w.farmDisplayName || w.displayName || w.username] as const,
        ),
      ),
    [workers.data],
  );
  const agenda = useMemo(
    () => (todayWork.data ? buildAgenda(todayWork.data, names) : null),
    [todayWork.data, names],
  );

  const hours = schedule.data
    ? `${schedule.data.startsAt.slice(0, 5)}–${schedule.data.endsAt.slice(0, 5)}`
    : null;

  // Greeting island.
  const hour = now.getHours();
  const name = callName(user?.fullName ?? '');
  const hello =
    hour < 11
      ? t`Chào buổi sáng, ${name}.`
      : hour < 13
        ? t`Chào buổi trưa, ${name}.`
        : hour < 18
          ? t`Chào buổi chiều, ${name}.`
          : t`Chào buổi tối, ${name}.`;
  const dayWork = todayWork.data?.filter((w) => w.status !== 'CANCELLED');
  const late = dayWork?.filter((w) => w.deadlineOverdue && w.status !== 'COMPLETED').length ?? null;
  const waiting =
    reviews.data && requests.data
      ? reviews.data.length + requests.data.filter((r) => r.status === 'PENDING').length
      : null;
  const stockLeft = stock.data ? stockDays(today, stock.data) : undefined;
  const diff = summary.data?.periodDifference;
  const farm = overview.data?.farm;
  const weekday = format.date(now, 'weekday');
  const dateLine = `${weekday.charAt(0).toUpperCase()}${weekday.slice(1)} · ${format.date(now, 'date')} · ${format.date(now, 'time')}`;

  return (
    <div
      className={`ov-scene ${day ? 'ov-day' : ''}`}
      style={{
        backgroundImage: day
          ? `linear-gradient(180deg, rgba(4,9,6,.34) 0px, rgba(4,9,6,0) 120px), linear-gradient(180deg, rgba(4,9,6,.06) 0%, rgba(4,9,6,.30) 40%, rgba(4,9,6,.62) 100%), url(${dayPhoto})`
          : `linear-gradient(180deg, rgba(4,9,6,.50) 0%, rgba(4,9,6,.78) 42%, rgba(4,9,6,.90) 100%), url(${farmPhoto})`,
      }}
    >
      <div className="ov">
        <div className="ov-r1">
          <section className="ov-island ov-side flex flex-col" aria-label={t`Hôm nay ở trại`}>
            <span
              className="ov-n text-[11px] font-semibold uppercase tracking-[.14em]"
              style={{ color: 'var(--ov-faint)' }}
            >
              {dateLine}
            </span>
            <h1 className="mb-2 mt-2.5 text-[30px] font-medium leading-9 tracking-[-0.03em]">
              {hello}
            </h1>
            <p className="m-0 text-[15px] leading-[23px]" style={{ color: 'var(--ov-muted)' }}>
              {late == null || !cases.data || diff == null ? (
                t`Đang tải tình hình trại…`
              ) : (
                <>
                  {late > 0 ? (
                    <b className="font-semibold" style={{ color: 'var(--ov-rose)' }}>
                      {t`${late} việc trễ`}
                    </b>
                  ) : (
                    <b className="font-semibold" style={{ color: 'var(--ov-lime)' }}>
                      {t`Không việc nào trễ`}
                    </b>
                  )}
                  {', '}
                  {cases.data.length > 0 ? (
                    <>
                      <b className="font-semibold" style={{ color: 'var(--ov-amber)' }}>
                        {t`${{ caseCount: cases.data.length }} con`}
                      </b>{' '}
                      {t`cần xem`}
                    </>
                  ) : (
                    t`không con nào cần xem`
                  )}
                  {summary.data && summary.data.revenue === 0 && summary.data.expenses === 0 ? (
                    t`, và chưa có thu chi tháng này.`
                  ) : (
                    <>
                      {t`, và tháng này đang`}{' '}
                      <b
                        className="font-semibold"
                        style={{
                          color: diff < 0 ? 'var(--ov-rose)' : 'var(--ov-lime)',
                        }}
                      >
                        {diff < 0
                          ? t`âm ${{ decrease: millions(format, -diff) }} triệu`
                          : t`dương ${{ increase: millions(format, diff) }} triệu`}
                      </b>
                      .
                    </>
                  )}
                </>
              )}
            </p>
            <span className="flex-1" />
            <div
              className="ov-stats grid gap-2.5 pt-3.5 mt-4"
              style={{ borderTop: '1px solid var(--ov-line)' }}
            >
              <Stat
                value={farm ? String(farm.occupancy) : '…'}
                of={farm ? `/${farm.capacity}` : ''}
                label={t`chỗ dùng`}
              />
              <Stat
                value={
                  dayWork ? String(dayWork.filter((w) => w.status === 'COMPLETED').length) : '…'
                }
                of={dayWork ? `/${dayWork.length}` : ''}
                label={t`việc xong`}
              />
              <Stat value={waiting == null ? '…' : String(waiting)} label={t`chờ bạn`} />
              <Stat
                value={
                  stockLeft === undefined
                    ? '…'
                    : stockLeft === null
                      ? t`0 ngày`
                      : t`${stockLeft} ngày`
                }
                label={t`kho còn`}
                warn={stockLeft != null && stockLeft <= 7}
              />
            </div>
          </section>
          <CashIsland
            month={month}
            cash={cash}
            summary={summary.data}
            canNext={month < today.slice(0, 7)}
            onMonth={(step) => setMonth((m) => nextMonth(m, step))}
          />
        </div>

        <div className="ov-r2">
          <LotsIsland lots={lots} today={today} />
          <TodayIsland needs={needs} agenda={agenda} hours={hours} />
        </div>

        <BottomRow
          today={today}
          now={now}
          points={points.data}
          board={board.data}
          sales={sales.data}
        />
        <span className="sr-only">{currentFarm?.name}</span>
      </div>
    </div>
  );
};

const Stat: React.FC<{
  value: string;
  of?: string;
  label: string;
  warn?: boolean;
}> = ({ value, of, label, warn }) => (
  <span className="flex flex-col">
    <b
      className="ov-n text-[20px] font-semibold leading-6"
      style={{ color: warn ? 'var(--ov-amber)' : undefined }}
    >
      {value}
      {of && (
        <span className="text-[12px] font-medium" style={{ color: 'var(--ov-faint)' }}>
          {of}
        </span>
      )}
    </b>
    <span className="ov-k">{label}</span>
  </span>
);
