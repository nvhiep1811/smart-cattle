import { useLingui } from '@lingui/react/macro';
import { CalendarRange, Check, ChevronRight } from 'lucide-react';
import React, { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import type { ActivityStats } from '@/api/admin/activity';
import { QueryState } from '@/components/ui/QueryState';
import { menuItemClass, menuPanelClass, panelClass } from '@/components/ui/classes';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { usePlatformActivity } from '@/hooks/queries/admin/useActivity';
import { formatNumber } from '@/utils/format';

type Span = 7 | 30 | 90;
const VN = 'Asia/Ho_Chi_Minh';
const isoDay = (d: Date) => new Intl.DateTimeFormat('en-CA', { timeZone: VN }).format(d);
const addDays = (iso: string, n: number) => {
  const d = new Date(`${iso}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
};
const dm = (iso: string) => `${iso.slice(8, 10)}/${iso.slice(5, 7)}`;
const bytes = (n: number) =>
  n < 1024 ** 3
    ? `${new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 1 }).format(n / 1024 ** 2)} MB`
    : `${new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 2 }).format(n / 1024 ** 3)} GB`;

/** Series colours: brand green, amber, blue (checked apart for colour-blind readers; every series is also named). */
const SERIES = {
  owners: 'bg-brand',
  workers: 'bg-[#d97706] dark:bg-[#f59e0b]',
  others: 'bg-[#2563eb] dark:bg-[#60a5fa]',
};

const Card: React.FC<{
  title: string;
  aside?: React.ReactNode;
  className?: string;
  children: React.ReactNode;
}> = ({ title, aside, className = '', children }) => (
  <section
    aria-label={title}
    className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface px-5 py-4 ${className}`}
  >
    <header className="flex shrink-0 items-baseline justify-between gap-3">
      <h2 className="m-0 text-[15px] font-bold text-ink">{title}</h2>
      {aside}
    </header>
    {children}
  </section>
);

const Legend: React.FC<{ items: [string, string][] }> = ({ items }) => (
  <span className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[12.5px] font-semibold text-ink">
    {items.map(([cls, label]) => (
      <span key={label} className="inline-flex items-center gap-1.5">
        <span aria-hidden className={`h-2.5 w-2.5 rounded-[3px] ${cls}`} />
        {label}
      </span>
    ))}
  </span>
);

/** The period button: the chosen span, with 7 / 30 / 90 days in its menu. */
const SpanMenu: React.FC<{ value: Span; onChange: (s: Span) => void }> = ({ value, onChange }) => {
  const { t } = useLingui();
  const { ref, close, onToggle } = useDetailsDismiss();
  const label = (s: Span) => t`${s} ngày qua`;
  return (
    <details ref={ref} onToggle={onToggle} className="relative shrink-0">
      <summary className="inline-flex h-10 cursor-pointer list-none items-center gap-2 rounded-full bg-surface px-4 text-[14px] font-bold text-ink shadow-[0_0_0_1px_var(--color-line)] hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus [&::-webkit-details-marker]:hidden">
        <CalendarRange className="h-4 w-4" aria-hidden />
        {label(value)}
      </summary>
      <div
        role="radiogroup"
        aria-label={t`Khoảng thời gian`}
        className={`${menuPanelClass} right-0`}
      >
        {([7, 30, 90] as Span[]).map((s) => (
          <button
            key={s}
            type="button"
            role="radio"
            aria-checked={s === value}
            onClick={() => {
              onChange(s);
              close();
            }}
            className={`${menuItemClass} ${s === value ? 'text-brand-ink' : 'bg-transparent text-ink'}`}
          >
            <span className="flex-1">{label(s)}</span>
            {s === value && <Check className="h-4 w-4" aria-hidden />}
          </button>
        ))}
      </div>
    </details>
  );
};

/** Lưu lượng: how many people use SmartCattle, when, through what, how sign-ups turn into paying farms. */
export const TrafficBoard: React.FC = () => {
  const { t } = useLingui();
  const [span, setSpan] = useState<Span>(30);
  const to = addDays(isoDay(new Date()), 1);
  const from = addDays(to, -span);
  const stats = usePlatformActivity(from, to);
  return (
    <div className="flex min-h-0 flex-1 flex-col gap-3">
      <div
        role="toolbar"
        aria-label={t`Công cụ lưu lượng`}
        className="flex shrink-0 items-center gap-2"
      >
        <span className="text-[13px] text-ink-muted">
          {dm(from)} – {dm(addDays(to, -1))}
        </span>
        <span className="ml-auto" />
        <SpanMenu value={span} onChange={setSpan} />
      </div>
      <QueryState
        isLoading={stats.isLoading}
        error={stats.error}
        onRetry={() => void stats.refetch()}
      >
        {stats.data && <Traffic stats={stats.data} span={span} />}
      </QueryState>
    </div>
  );
};

const Traffic: React.FC<{ stats: ActivityStats; span: Span }> = ({ stats, span }) => {
  const { t } = useLingui();
  const { channels: c, funnel: f, storage, email } = stats;
  const { webOnly, appOnly, both } = c;
  const signedUp = f.signedUp;
  const provisioned = f.provisioned;
  const added = bytes(storage.addedBytes);
  const failed = email.failed;
  const tiles = [
    {
      label: t`Người hoạt động`,
      value: formatNumber(stats.activeAccounts),
      sub: t`Web ${webOnly} · App ${appOnly} · Cả hai ${both}`,
    },
    {
      label: t`Tài khoản mới`,
      value: formatNumber(f.signedUp + f.provisioned + f.unknownOrigin),
      sub: t`${signedUp} tự đăng ký · ${provisioned} do chủ trại tạo`,
    },
    {
      label: t`Tệp đã lưu`,
      value: bytes(storage.storedBytes),
      sub: t`+${added} tải lên trong kỳ, còn lưu`,
    },
    {
      label: t`Email trong kỳ`,
      value: formatNumber(email.sent),
      sub: email.failed ? t`${failed} email lỗi` : t`Không có email lỗi`,
      bad: email.failed > 0,
    },
  ];
  return (
    <div className="grid min-h-0 flex-1 grid-rows-[auto_minmax(260px,1.2fr)_minmax(240px,1fr)] gap-4 overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
      <div className="grid grid-cols-2 gap-4 xl:grid-cols-4">
        {tiles.map((k) => (
          <section
            key={k.label}
            className={`${panelClass} flex flex-col gap-0.5 bg-surface px-5 py-4`}
          >
            <span className="text-[13px] text-ink-muted">{k.label}</span>
            <span className="text-[28px] font-bold leading-9 tabular-nums text-ink">{k.value}</span>
            <span
              className={`text-[12.5px] font-semibold ${k.bad ? 'text-danger' : 'text-ink-muted'}`}
            >
              {k.sub}
            </span>
          </section>
        ))}
      </div>
      <DailyChart days={stats.days} />
      <div className="grid min-h-0 gap-4 xl:grid-cols-3">
        <HourGrid cells={stats.hours} />
        <Funnel
          span={span}
          windowFunnel={f}
          allTimeFunnel={stats.allTimeFunnel}
          stalledInWindow={stats.stalledInWindow}
          stalledAll={stats.stalledAll}
        />
        <TopFarms farms={stats.topFarms} />
      </div>
    </div>
  );
};

const DailyChart: React.FC<{ days: ActivityStats['days'] }> = ({ days }) => {
  const { t } = useLingui();
  const [at, setAt] = useState<number | null>(null);
  const max = Math.max(4, ...days.map((d) => d.owners + d.workers + d.others));
  const top = Math.ceil(max / 4) * 4;
  const ticks = [top, top / 2, 0];
  const step = Math.max(1, Math.ceil(days.length / 8));
  const cur = at != null ? days[at] : null;
  const curOwners = cur?.owners ?? 0;
  const curWorkers = cur?.workers ?? 0;
  const curOthers = cur?.others ?? 0;
  const curWeb = cur?.web ?? 0;
  const curApp = cur?.app ?? 0;
  return (
    <Card
      title={t`Người hoạt động mỗi ngày`}
      aside={
        <Legend
          items={[
            [SERIES.owners, t`Chủ trại`],
            [SERIES.workers, t`Nhân viên`],
            [SERIES.others, t`Chưa có trại`],
          ]}
        />
      }
    >
      <div className="relative mt-4 min-h-0 flex-1 pl-9" onMouseLeave={() => setAt(null)}>
        {ticks.map((v, i) => (
          <span
            key={v}
            className="pointer-events-none absolute left-0 right-0 flex items-center gap-2"
            style={{ top: `${(i / (ticks.length - 1)) * 100}%` }}
          >
            <span className="w-7 -translate-y-1/2 text-right text-[11.5px] tabular-nums text-ink-muted">
              {v}
            </span>
            <span
              className={`h-px flex-1 -translate-y-1/2 ${v === 0 ? 'bg-line-strong' : 'bg-line'}`}
            />
          </span>
        ))}
        <div className="absolute inset-y-0 left-9 right-0 flex items-end">
          {days.map((d, i) => {
            const total = d.owners + d.workers + d.others;
            const { owners, workers, others } = d;
            const day = dm(d.day);
            return (
              <button
                key={d.day}
                type="button"
                aria-label={t`${day}: ${total} người · chủ trại ${owners} · nhân viên ${workers} · chưa có trại ${others}`}
                onMouseEnter={() => setAt(i)}
                onFocus={() => setAt(i)}
                className={`flex h-full min-w-0 flex-1 cursor-default flex-col-reverse items-center border-0 p-0 ${at === i ? 'bg-[color-mix(in_srgb,var(--color-ink)_5%,transparent)]' : 'bg-transparent'}`}
              >
                {(['owners', 'workers', 'others'] as const).map((k, j) =>
                  d[k] ? (
                    <span
                      key={k}
                      className={`w-[62%] max-w-[22px] ${SERIES[k]} ${j > 0 ? 'mb-[2px]' : ''} ${
                        k === 'others' ||
                        (k === 'workers' && !d.others) ||
                        (k === 'owners' && !d.workers && !d.others)
                          ? 'rounded-t-[4px]'
                          : ''
                      }`}
                      style={{ height: `${(d[k] / top) * 100}%` }}
                    />
                  ) : null,
                )}
              </button>
            );
          })}
          {cur && at != null && (
            <div
              className="pointer-events-none absolute top-0 z-10 whitespace-nowrap rounded-xl bg-ink px-3 py-2 text-[12.5px] text-surface shadow-lg"
              style={
                at / days.length > 0.6
                  ? { right: `calc(${(1 - (at + 0.5) / days.length) * 100}% + 14px)` }
                  : { left: `calc(${((at + 0.5) / days.length) * 100}% + 14px)` }
              }
            >
              <div className="font-bold">{dm(cur.day)}</div>
              <div className="tabular-nums">
                {t`Chủ trại ${curOwners} · Nhân viên ${curWorkers} · Chưa có trại ${curOthers}`}
              </div>
              <div className="tabular-nums text-surface/75">{t`Web ${curWeb} · App ${curApp}`}</div>
            </div>
          )}
        </div>
      </div>
      <div className="mt-2 flex pl-9 text-[11.5px] tabular-nums text-ink-muted">
        {days.map((d, i) => (
          <span key={d.day} className="min-w-0 flex-1 text-center">
            {i % step === 0 ? dm(d.day) : ''}
          </span>
        ))}
      </div>
    </Card>
  );
};

const LEVEL = [
  'bg-surface-sunken',
  'bg-[color-mix(in_srgb,var(--color-brand)_25%,var(--color-surface))]',
  'bg-[color-mix(in_srgb,var(--color-brand)_50%,var(--color-surface))]',
  'bg-[color-mix(in_srgb,var(--color-brand)_75%,var(--color-surface))]',
  'bg-brand',
];

const HourGrid: React.FC<{ cells: ActivityStats['hours'] }> = ({ cells }) => {
  const { t } = useLingui();
  const [tip, setTip] = useState('');
  const days = [t`T2`, t`T3`, t`T4`, t`T5`, t`T6`, t`T7`, t`CN`];
  const grid = useMemo(() => {
    const m = new Map(cells.map((c) => [`${c.weekday}-${c.hour}`, c.accounts]));
    return m;
  }, [cells]);
  const max = Math.max(1, ...cells.map((c) => c.accounts));
  return (
    <Card
      title={t`Giờ dùng trong tuần`}
      aside={<span className="truncate text-[12.5px] font-semibold text-brand-ink">{tip}</span>}
    >
      <div className="mt-3 flex min-h-0 flex-1 gap-2" onMouseLeave={() => setTip('')}>
        <div className="grid grid-rows-7 gap-[3px] text-[11.5px] text-ink-muted">
          {days.map((d) => (
            <span key={d} className="flex items-center">
              {d}
            </span>
          ))}
        </div>
        <div className="grid min-w-0 flex-1 grid-cols-24 grid-rows-7 gap-[3px]">
          {days.map((d, r) =>
            Array.from({ length: 24 }, (_, h) => {
              const n = grid.get(`${r + 1}-${h}`) ?? 0;
              const lv = n === 0 ? 0 : Math.min(4, 1 + Math.floor((n / max) * 3.999));
              const text = t`${d} ${h}h: ${n} lượt người`;
              return (
                <button
                  key={`${r}-${h}`}
                  type="button"
                  aria-label={text}
                  onMouseEnter={() => setTip(text)}
                  onFocus={() => setTip(text)}
                  className={`min-h-0 cursor-default rounded-[3px] border-0 p-0 ${LEVEL[lv]}`}
                />
              );
            }),
          )}
        </div>
      </div>
      <div className="mt-1.5 flex justify-between pl-7 text-[11.5px] tabular-nums text-ink-muted">
        <span>0h</span>
        <span>6h</span>
        <span>12h</span>
        <span>18h</span>
        <span>23h</span>
      </div>
    </Card>
  );
};

const Funnel: React.FC<{
  span: Span;
  windowFunnel: ActivityStats['funnel'];
  allTimeFunnel: ActivityStats['allTimeFunnel'];
  stalledInWindow: ActivityStats['stalledInWindow'];
  stalledAll: ActivityStats['stalledAll'];
}> = ({ span, windowFunnel, allTimeFunnel, stalledInWindow, stalledAll }) => {
  const { t } = useLingui();
  const [scope, setScope] = useState<'all' | 'window'>('all');
  const [nowMs] = useState(() => Date.now());
  const f = scope === 'all' ? allTimeFunnel : windowFunnel;
  const stalled = scope === 'all' ? stalledAll : stalledInWindow;
  const dropUnverified = Math.max(0, f.signedUp - f.verified);
  const dropNoFarm = Math.max(0, f.verified - f.ownFarm);
  const dropUnpaid = Math.max(0, f.ownFarm - f.paid);
  const steps = [
    { label: t`1. Tự đăng ký`, count: f.signedUp, dropText: '' },
    {
      label: t`2. Xác minh email`,
      count: f.verified,
      dropText: dropUnverified > 0 ? t`−${dropUnverified} chưa xác minh` : '',
    },
    {
      label: t`3. Lập trại`,
      count: f.ownFarm,
      dropText: dropNoFarm > 0 ? t`−${dropNoFarm} chưa lập trại` : '',
    },
    {
      label: t`4. Trả phí gói`,
      count: f.paid,
      dropText: dropUnpaid > 0 ? t`−${dropUnpaid} chưa nâng cấp` : '',
    },
  ];
  const base = Math.max(1, f.signedUp);
  const stageText = (stage: 'UNVERIFIED' | 'NO_FARM' | 'FREE_FARM') => {
    if (stage === 'FREE_FARM') return t`Chưa nâng cấp`;
    if (stage === 'NO_FARM') return t`Chưa lập trại`;
    return t`Chưa xác minh`;
  };
  const waitAge = (iso: string) => {
    const days = Math.max(0, Math.floor((nowMs - new Date(iso).getTime()) / 86_400_000));
    return days === 0 ? t`Hôm nay` : t`${days} ngày`;
  };

  return (
    <Card
      title={t`Chuyển đổi trả phí`}
      aside={
        <div
          role="tablist"
          aria-label={t`Phạm vi phễu chuyển đổi`}
          className="inline-flex rounded-full bg-surface-sunken p-0.5 text-[11.5px] font-semibold"
        >
          {(
            [
              ['all', t`Toàn bộ`],
              ['window', t`${span} ngày`],
            ] as const
          ).map(([key, label]) => {
            const on = scope === key;
            return (
              <button
                key={key}
                type="button"
                role="tab"
                aria-selected={on}
                onClick={() => setScope(key)}
                className={`cursor-pointer rounded-full border-0 px-2.5 py-1 transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                  on
                    ? 'bg-surface font-bold text-ink shadow-xs'
                    : 'bg-transparent text-ink-muted hover:text-ink'
                }`}
              >
                {label}
              </button>
            );
          })}
        </div>
      }
    >
      <div className="mt-3 flex flex-1 flex-col justify-around gap-2.5">
        {steps.map((step) => (
          <div key={step.label} className="flex flex-col gap-1">
            <span className="flex items-baseline justify-between gap-2 text-[12.5px]">
              <span className="font-semibold text-ink">{step.label}</span>
              <span className="flex items-baseline gap-2 tabular-nums text-ink-muted">
                {step.dropText && (
                  <span className="text-[11.5px] font-semibold text-[#b45309] dark:text-[#fbbf24]">
                    {step.dropText}
                  </span>
                )}
                <span>
                  <b className="text-ink">{formatNumber(step.count)}</b> ·{' '}
                  {f.signedUp ? Math.round((step.count / base) * 100) : 0}%
                </span>
              </span>
            </span>
            <span className="h-2.5 rounded-[4px] bg-surface-sunken">
              <span
                className="block h-2.5 rounded-[4px] bg-brand transition-all duration-200"
                style={{ width: `${(step.count / base) * 100}%` }}
              />
            </span>
          </div>
        ))}
      </div>
      {stalled.length > 0 && (
        <div className="mt-3 flex flex-col gap-1 border-t border-line pt-2.5">
          {stalled.map((item) => (
            <Link
              key={item.userId}
              to={`/users/${item.userId}`}
              className="flex items-center gap-2 rounded-lg px-1.5 py-1 text-[12px] no-underline transition-colors hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus"
            >
              <span
                aria-hidden
                className="h-1.5 w-1.5 shrink-0 rounded-full bg-[#d97706] dark:bg-[#fbbf24]"
              />
              <span className="min-w-0 flex-1 truncate font-semibold text-ink">{item.label}</span>
              <span className="shrink-0 text-[11.5px] font-medium text-[#b45309] dark:text-[#fbbf24]">
                {stageText(item.stage)}
              </span>
              <span className="shrink-0 tabular-nums text-ink-muted">{waitAge(item.sinceAt)}</span>
              <ChevronRight className="h-3.5 w-3.5 shrink-0 text-ink-muted" aria-hidden />
            </Link>
          ))}
        </div>
      )}
    </Card>
  );
};

const TopFarms: React.FC<{ farms: ActivityStats['topFarms'] }> = ({ farms }) => {
  const { t } = useLingui();
  const max = Math.max(1, ...farms.map((f) => f.agentUsed + f.visionUsed));
  return (
    <Card
      title={t`Trại dùng AI nhiều nhất`}
      aside={
        <Legend
          items={[
            [SERIES.owners, t`Trợ lý`],
            [SERIES.workers, t`Quét da`],
          ]}
        />
      }
    >
      {farms.length ? (
        <ul className="m-0 mt-3 flex flex-1 list-none flex-col justify-around gap-2 p-0">
          {farms.map((f) => {
            const { name, agentUsed, visionUsed } = f;
            return (
              <li key={f.farmId}>
                <Link
                  to={`/users/farms/${f.farmId}`}
                  aria-label={t`${name}: trợ lý ${agentUsed}, quét da ${visionUsed}`}
                  className="grid grid-cols-[minmax(0,140px)_minmax(0,1fr)_44px] items-center gap-3 rounded-lg py-1 no-underline hover:bg-surface-sunken"
                >
                  <span className="truncate text-[13px] font-semibold text-ink">{f.name}</span>
                  <span className="flex h-3 gap-[2px]">
                    {f.agentUsed > 0 && (
                      <span
                        className={`h-3 ${SERIES.owners}`}
                        style={{ width: `${(f.agentUsed / max) * 100}%` }}
                      />
                    )}
                    {f.visionUsed > 0 && (
                      <span
                        className={`h-3 rounded-r-[4px] ${SERIES.workers}`}
                        style={{ width: `${(f.visionUsed / max) * 100}%` }}
                      />
                    )}
                  </span>
                  <span className="text-right text-[13px] font-bold tabular-nums text-ink">
                    {formatNumber(f.agentUsed + f.visionUsed)}
                  </span>
                </Link>
              </li>
            );
          })}
        </ul>
      ) : (
        <p className="m-0 mt-3 text-[13px] text-ink-muted">{t`Chưa trại nào dùng AI trong kỳ`}</p>
      )}
    </Card>
  );
};
