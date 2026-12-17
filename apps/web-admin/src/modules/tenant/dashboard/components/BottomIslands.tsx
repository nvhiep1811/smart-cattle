import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { useLanguage } from '@/hooks/useLanguage';
import { dm, type Health, type Herd, type Week } from '../utils/overview';

const BAR_MAX = 96;

/** Work of the 7 days to today: each day's bar is the work given, its green part the work done. */
export const WeekIsland: React.FC<{
  week: Week | null;
  low: { name: string; total: number }[];
}> = ({ week, low }) => {
  const { t } = useLingui();
  const [on, setOn] = useState<number | null>(null);
  const day = week && on != null ? week.days[on] : null;
  const max = Math.max(1, ...(week?.days.map((d) => d.total) ?? []));
  const scale = BAR_MAX / max;

  return (
    <section className="ov-island ov-week flex flex-col" aria-label={t`Việc 7 ngày`}>
      <div className="ov-title flex items-baseline gap-2.5">
        <h2 className="ov-h">{t`Việc 7 ngày`}</h2>
        {week && (
          <span className="ov-k ov-n" style={{ color: day ? 'var(--ov-ink)' : undefined }}>
            {day
              ? t`${{ dayLabel: day.label }}/${{ month: day.date.slice(5, 7) }} · ${{ done: day.done }} xong / ${{ total: day.total }} · ${{ cancelled: day.cancelled }} huỷ`
              : t`${{ weekDone: week.done }} / ${{ weekTotal: week.total }} xong · ${{ weekCancelled: week.cancelled }} huỷ`}
          </span>
        )}
      </div>
      {!week ? (
        <span className="ov-k flex-1 pt-2">{t`Đang tải…`}</span>
      ) : (
        <Link
          to="/app/tasks"
          className="ov-bars grid flex-1 items-end pt-2"
          style={{ gridTemplateColumns: 'repeat(7, minmax(0, 1fr))' }}
          aria-label={t`Mở việc hôm nay`}
        >
          {week.days.map((d, i) => {
            const last = i === week.days.length - 1;
            return (
              <span
                key={d.date}
                tabIndex={0}
                role="img"
                aria-label={t`${{ label: d.label }}: ${{ done: d.done }} xong trên ${{ total: d.total }} việc, ${{ cancelled: d.cancelled }} huỷ`}
                onMouseEnter={() => setOn(i)}
                onMouseLeave={() => setOn(null)}
                onFocus={() => setOn(i)}
                onBlur={() => setOn(null)}
                className="flex min-w-0 flex-col items-center gap-1.5 text-center"
              >
                <span
                  className="flex w-full max-w-[26px] flex-col-reverse overflow-hidden rounded-lg"
                  style={{
                    height: Math.max(6, Math.round(d.total * scale)),
                    background: 'var(--ov-track)',
                    boxShadow: on === i ? '0 0 0 2px rgba(163,230,53,.6)' : undefined,
                  }}
                >
                  <span
                    style={{
                      height: Math.round(d.done * scale),
                      background: 'linear-gradient(180deg, #c6f36f, #a3e635)',
                    }}
                  />
                </span>
                <span
                  className="text-[11px]"
                  style={{
                    color: last || on === i ? 'var(--ov-ink)' : 'var(--ov-faint)',
                    fontWeight: last || on === i ? 700 : 500,
                  }}
                >
                  {d.label}
                </span>
              </span>
            );
          })}
        </Link>
      )}
      {week && (
        <span
          className="mt-2.5 flex flex-wrap items-center gap-x-3 gap-y-1 text-[12px]"
          style={{ color: 'var(--ov-muted)' }}
        >
          <span
            className="font-semibold"
            style={{ color: week.late ? 'var(--ov-amber)' : 'var(--ov-lime)' }}
          >
            {week.late ? t`${{ late: week.late }} việc trễ` : t`Không có việc trễ`}
          </span>
          {low.length > 0 && (
            <span>
              {low.map((p, i) => (
                <React.Fragment key={p.name}>
                  {i > 0 && ' · '}
                  {p.name}{' '}
                  <b className="ov-n font-semibold" style={{ color: 'var(--ov-rose)' }}>
                    {`−${Math.abs(p.total)}`}
                  </b>
                </React.Fragment>
              ))}{' '}
              {t`điểm`}
            </span>
          )}
        </span>
      )}
    </section>
  );
};

const C = 2 * Math.PI * 48;

/** Skin scans of the 30 days as a ring (HEALTHY / LSD) beside the open and recently closed cases. */
export const HealthIsland: React.FC<{ health: Health | null }> = ({ health }) => {
  const { t } = useLingui();
  const total = health?.scans ?? 0;
  const gap = health && health.healthy && health.lsd ? 6 : 0;
  const okLen = total ? (health!.healthy / total) * C - gap : 0;
  const lsdLen = total ? Math.max(health!.lsd ? 4 : 0, (health!.lsd / total) * C - gap) : 0;
  const rows = health
    ? [
        {
          label: 'HEALTHY',
          value: health.healthy,
          dot: '#a3e635',
          tone: 'var(--ov-ink)',
          muted: false,
        },
        {
          label: 'LSD',
          value: health.lsd,
          dot: '#fb7185',
          tone: health.lsd ? '#fb7185' : 'var(--ov-ink)',
          muted: false,
        },
        {
          label: t`Ca đang mở`,
          value: health.open,
          dot: 'transparent',
          tone: health.open ? '#fbbf24' : 'var(--ov-ink)',
          muted: true,
        },
        {
          label: t`Ca đã đóng`,
          value: health.closed,
          dot: 'transparent',
          tone: 'var(--ov-ink)',
          muted: true,
        },
      ]
    : [];

  return (
    <section className="ov-island ov-health flex flex-col" aria-label={t`Sức khoẻ đàn`}>
      <div className="ov-title flex items-baseline gap-2.5">
        <h2 className="ov-h">{t`Sức khoẻ đàn`}</h2>
        <span className="ov-k">{t`30 ngày`}</span>
      </div>
      {!health ? (
        <span className="ov-k flex-1 pt-2">{t`Đang tải…`}</span>
      ) : (
        <Link to="/app/health" className="ov-scan flex flex-1 items-center">
          <span className="relative h-[104px] w-[104px] shrink-0">
            <svg
              role="img"
              aria-label={t`${total} lượt quét da: ${{ healthy: health.healthy }} HEALTHY, ${{ lsd: health.lsd }} LSD`}
              width="104"
              height="104"
              viewBox="0 0 112 112"
            >
              <circle
                cx="56"
                cy="56"
                r="48"
                fill="none"
                stroke="rgba(255,255,255,.08)"
                strokeWidth="5"
              />
              {okLen > 0 && (
                <circle
                  cx="56"
                  cy="56"
                  r="48"
                  fill="none"
                  stroke="#a3e635"
                  strokeWidth="5"
                  strokeLinecap="round"
                  strokeDasharray={`${okLen} ${C}`}
                  transform={`rotate(${-90 + ((lsdLen + gap) / C) * 360} 56 56)`}
                  style={{
                    filter: 'drop-shadow(0 0 6px rgba(163,230,53,.45))',
                  }}
                />
              )}
              {lsdLen > 0 && (
                <circle
                  cx="56"
                  cy="56"
                  r="48"
                  fill="none"
                  stroke="#fb7185"
                  strokeWidth="5"
                  strokeLinecap="round"
                  strokeDasharray={`${lsdLen} ${C}`}
                  transform="rotate(-90 56 56)"
                />
              )}
            </svg>
            <span className="absolute inset-0 flex flex-col items-center justify-center leading-[14px]">
              <b className="ov-n text-[28px] font-semibold leading-8 tracking-[-0.03em]">{total}</b>
              <span className="text-[11px]" style={{ color: 'var(--ov-muted)' }}>
                {t`lượt quét da`}
              </span>
            </span>
          </span>
          <span className="flex flex-1 flex-col">
            {rows.map((r) => (
              <span
                key={r.label}
                className="flex h-7 items-center gap-2.5"
                style={{ borderBottom: '1px solid var(--ov-line)' }}
              >
                <span className="h-[7px] w-[7px] rounded-full" style={{ background: r.dot }} />
                <span
                  className="flex-1 text-[13px]"
                  style={{
                    color: r.muted ? 'var(--ov-muted)' : 'var(--ov-ink)',
                  }}
                >
                  {r.label}
                </span>
                <b className="ov-n font-semibold" style={{ color: r.tone }}>
                  {r.value}
                </b>
              </span>
            ))}
          </span>
        </Link>
      )}
      <span className="mt-2 text-[11px] leading-[15px]" style={{ color: 'var(--ov-faint)' }}>
        {t`Kết quả AI hỗ trợ sàng lọc, không thay thế chẩn đoán thú y.`}
      </span>
    </section>
  );
};

const HH = 88;

/** The herd over 30 days as steps: each intake up, each sale down; hovering a step names it. */
export const HerdIsland: React.FC<{ herd: Herd | null }> = ({ herd }) => {
  const { t } = useLingui();
  const { format } = useLanguage();
  const [on, setOn] = useState<number | null>(null);
  const ev = herd && on != null ? herd.events[on] : null;

  const span = 30;
  const max = herd ? Math.max(1, herd.start, ...herd.events.map((e) => e.count)) : 1;
  const x = (date: string) =>
    herd
      ? (Math.round(
          (Date.parse(`${date}T00:00:00Z`) - Date.parse(`${herd.from}T00:00:00Z`)) / 86_400_000,
        ) /
          span) *
        100
      : 0;
  const y = (count: number) => HH - (count / max) * HH;
  let path = '';
  if (herd) {
    path = `M0 ${y(herd.start).toFixed(1)}`;
    for (const e of herd.events) path += ` H${x(e.date).toFixed(2)} V${y(e.count).toFixed(1)}`;
    path += ' H100';
  }
  const mid = herd
    ? new Date(Date.parse(`${herd.from}T00:00:00Z`) + 15 * 86_400_000).toISOString().slice(0, 10)
    : '';

  return (
    <section className="ov-island ov-herd flex flex-col" aria-label={t`Đàn trong 30 ngày`}>
      <div className="ov-title flex items-baseline gap-2.5">
        <h2 className="ov-h shrink-0">{t`Đàn trong 30 ngày`}</h2>
        <span
          className="ov-herd-summary ov-k ov-n ov-ellipsis flex-1"
          style={{ color: ev ? 'var(--ov-ink)' : undefined }}
        >
          {!herd
            ? ''
            : ev
              ? `${dm(ev.date)} · ${ev.change > 0 ? '+' : '−'}${Math.abs(ev.change)} → ${t`${{ eventCount: ev.count }} con`} · ${ev.what}`
              : t`+${{ intake: herd.intake }} nhập · −${{ sold: herd.sold }} bán`}
        </span>
        {herd && (
          <b className="ov-n shrink-0 text-[20px] font-semibold leading-[22px]">
            {format.number(herd.now)}{' '}
            <span className="text-[12px] font-medium" style={{ color: 'var(--ov-muted)' }}>
              {t`con`}
            </span>
          </b>
        )}
      </div>
      {!herd ? (
        <span className="ov-k flex-1 pt-2">{t`Đang tải…`}</span>
      ) : (
        <div className="ov-herd-chart relative flex-1">
          <span
            aria-hidden
            className="absolute inset-x-0 top-0"
            style={{ borderTop: '1px dashed var(--ov-line)' }}
          />
          <span
            aria-hidden
            className="ov-n absolute pr-1.5 text-[10.5px]"
            style={{ right: '100%', top: -8, color: 'var(--ov-faint)' }}
          >
            {max}
          </span>
          <span
            aria-hidden
            className="ov-n absolute pr-1.5 text-[10.5px]"
            style={{ right: '100%', top: HH - 8, color: 'var(--ov-faint)' }}
          >
            0
          </span>
          <svg
            aria-hidden
            width="100%"
            height={HH}
            viewBox={`0 0 100 ${HH}`}
            preserveAspectRatio="none"
            className="absolute left-0 top-0 block overflow-visible"
          >
            <defs>
              <linearGradient
                id="ov-herd"
                x1="0"
                y1="0"
                x2="0"
                y2={HH}
                gradientUnits="userSpaceOnUse"
              >
                <stop offset="0" stopColor="#a3e635" stopOpacity=".28" />
                <stop offset="1" stopColor="#a3e635" stopOpacity="0" />
              </linearGradient>
            </defs>
            <path d={`${path} V${HH} H0 Z`} fill="url(#ov-herd)" />
            <path
              d={path}
              fill="none"
              stroke="#a3e635"
              strokeWidth="2"
              strokeLinejoin="round"
              vectorEffect="non-scaling-stroke"
            />
            <path
              d={`M0 ${HH} H100`}
              fill="none"
              stroke="rgba(255,255,255,.14)"
              strokeWidth="1"
              vectorEffect="non-scaling-stroke"
            />
          </svg>
          {herd.events.map((e, i) => {
            const tone = e.change > 0 ? '#a3e635' : '#fb7185';
            return (
              <button
                key={`${e.date}${e.change}`}
                type="button"
                aria-label={t`${{ eventDate: dm(e.date) }}: ${{ change: e.change }} con, còn ${{ count: e.count }}. ${{ event: e.what }}`}
                onMouseEnter={() => setOn(i)}
                onMouseLeave={() => setOn(null)}
                onFocus={() => setOn(i)}
                onBlur={() => setOn(null)}
                className="absolute h-3 w-3 cursor-pointer rounded-full p-0"
                style={{
                  left: `${x(e.date)}%`,
                  top: y(e.count),
                  margin: '-6px 0 0 -6px',
                  border: `2px solid ${tone}`,
                  background: on === i ? tone : '#0b120e',
                }}
              />
            );
          })}
          {[
            { label: dm(herd.from), left: '0%', shift: '0%' },
            { label: dm(mid), left: '50%', shift: '-50%' },
            { label: dm(herd.to), left: '100%', shift: '-100%' },
          ].map((tk) => (
            <span
              key={tk.left}
              className="ov-n absolute text-[10.5px]"
              style={{
                top: HH + 6,
                left: tk.left,
                transform: `translateX(${tk.shift})`,
                color: 'var(--ov-faint)',
              }}
            >
              {tk.label}
            </span>
          ))}
        </div>
      )}
    </section>
  );
};
