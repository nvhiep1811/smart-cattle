import { useLingui } from '@lingui/react/macro';
import { Info } from 'lucide-react';
import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { dm, type Lots, type Tone } from '../utils/overview';

const TONE: Record<Tone, string> = {
  ok: 'var(--ov-lime)',
  watch: 'var(--ov-amber)',
  sick: 'var(--ov-rose)',
};

/** The running lots on one time axis: raised so far, sales done and the planned end; hovering a lot tells its story. */
export const LotsIsland: React.FC<{ lots: Lots | null; today: string }> = ({ lots, today }) => {
  const { t } = useLingui();
  const [on, setOn] = useState<number | null>(null);
  const hovered = lots && on != null ? lots.rows[on] : null;

  return (
    <section
      className="ov-island ov-lots flex min-h-0 flex-col overflow-hidden"
      aria-label={t`Các lô đang nuôi`}
    >
      <div className="mb-1 flex flex-wrap items-baseline gap-x-2.5 gap-y-1">
        <h2 className="ov-h shrink-0">{t`Các lô đang nuôi`}</h2>
        {lots && (
          <span className="ov-k ov-n">{t`${{ lotCount: lots.rows.length }} lô · ${{ cattleCount: lots.cows }} con`}</span>
        )}
        <span className="flex-1" />
        <span
          className="ov-legend flex flex-wrap gap-x-4 text-[11.5px]"
          style={{ color: 'var(--ov-muted)' }}
        >
          <span className="flex items-center gap-1.5">
            <span className="h-1 w-3.5 rounded-sm" style={{ background: 'var(--ov-lime)' }} />
            {t`Đã nuôi`}
          </span>
          <span className="flex items-center gap-1.5">
            <span className="h-2 w-2 rounded-full" style={{ background: 'var(--ov-ink)' }} />
            {t`Đã bán`}
          </span>
          <span className="flex items-center gap-1.5">
            <span
              className="h-2 w-2 rounded-full"
              style={{ boxShadow: 'inset 0 0 0 1.5px var(--ov-ink)' }}
            />
            {t`Xuất dự kiến`}
          </span>
        </span>
      </div>

      {!lots ? (
        <span className="ov-k pb-5">{t`Đang tải…`}</span>
      ) : !lots.rows.length ? (
        <span className="ov-k pb-5">{t`Chưa có lô nào đang nuôi.`}</span>
      ) : (
        <div className="ov-scroll relative flex min-h-0 flex-1 flex-col">
          <div className="ov-lot-list relative flex flex-1 flex-col">
            <div aria-hidden className="ov-lot-axis pointer-events-none absolute top-0">
              {lots.months.map((m) => (
                <span
                  key={m.label + m.at}
                  className="absolute bottom-0"
                  style={{
                    top: 30,
                    left: `${m.at}%`,
                    borderLeft: '1px solid var(--ov-line)',
                  }}
                />
              ))}
              <span
                className="absolute bottom-0"
                style={{
                  top: 14,
                  left: `${lots.todayAt}%`,
                  borderLeft: '1px dashed var(--ov-rose)',
                  opacity: 0.75,
                }}
              />
            </div>
            <div
              className="ov-lot-head grid h-[34px] items-end pb-[5px] text-[11px] leading-4 tracking-[.02em]"
              style={{ color: 'var(--ov-faint)' }}
            >
              <span>{t`LÔ · CHUỒNG`}</span>
              <span className="relative h-full">
                {lots.months
                  .filter((_, index) => index % Math.ceil(lots.months.length / 4) === 0)
                  .map((m) => (
                    <span
                      key={m.label + m.at}
                      className="absolute bottom-0 pl-1.5"
                      style={{ left: `${m.at}%` }}
                    >
                      {m.label}
                    </span>
                  ))}
                <span
                  className="absolute -top-[5px] -translate-x-1/2 text-[10.5px] font-bold"
                  style={{ left: `${lots.todayAt}%`, color: 'var(--ov-rose)' }}
                >
                  {dm(today)}
                </span>
              </span>
              <span className="text-right">{t`CON`}</span>
              <span className="text-right">{t`CÂN TB`}</span>
              <span>{t`TÌNH TRẠNG`}</span>
            </div>
            {lots.rows.map((lot, i) => (
              <Link
                key={lot.id}
                to="/app/lots"
                onMouseEnter={() => setOn(i)}
                onMouseLeave={() => setOn(null)}
                onFocus={() => setOn(i)}
                onBlur={() => setOn(null)}
                className="ov-row ov-lot grid min-h-[42px] flex-1 items-center rounded-xl"
                style={{
                  borderTop: '1px solid var(--ov-line)',
                  background: on === i ? 'rgba(255,255,255,.06)' : undefined,
                }}
              >
                <span className="ov-lot-name flex min-w-0 flex-col leading-[17px]">
                  <span className="ov-ellipsis font-semibold">{lot.name}</span>
                  <span className="ov-ellipsis text-[12px]" style={{ color: 'var(--ov-muted)' }}>
                    {lot.barn}
                  </span>
                </span>
                <span className="ov-lot-track relative h-3.5">
                  <span
                    className="absolute top-1.5 h-0.5 rounded-sm"
                    style={{
                      left: `${lot.left}%`,
                      width: `${lot.width}%`,
                      background: lot.open
                        ? 'linear-gradient(90deg, rgba(255,255,255,.18), transparent)'
                        : 'rgba(255,255,255,.18)',
                    }}
                  />
                  <span
                    className="absolute top-[5px] h-1 rounded-sm"
                    style={{
                      left: `${lot.left}%`,
                      width: `${Math.min(lot.done, lot.width)}%`,
                      background: 'linear-gradient(90deg, rgba(163,230,53,.55), #a3e635)',
                      boxShadow: '0 0 10px rgba(163,230,53,.35)',
                    }}
                  />
                  {lot.pins.map((p) => (
                    <span
                      key={p.label}
                      role="img"
                      aria-label={p.label}
                      title={p.label}
                      className="absolute top-0.5 h-2.5 w-2.5 -ml-[5px] rounded-full"
                      style={{
                        left: `${p.at}%`,
                        background: p.upcoming ? '#0b120e' : '#f4f7f5',
                        boxShadow: 'inset 0 0 0 1.5px #f4f7f5',
                      }}
                    />
                  ))}
                </span>
                <span className="ov-lot-count ov-n flex flex-col text-right leading-[17px]">
                  <b className="font-semibold">
                    {lot.cows}
                    <span className="ov-lot-unit"> {t`con`}</span>
                  </b>
                  <span
                    className="whitespace-nowrap text-[11.5px]"
                    style={{ color: 'var(--ov-muted)' }}
                  >
                    {lot.sub}
                  </span>
                </span>
                <span className="ov-lot-weight ov-n flex flex-col text-right leading-[17px]">
                  <b className="font-semibold">{lot.avg}</b>
                  <span
                    className="whitespace-nowrap text-[11.5px]"
                    style={{ color: 'var(--ov-muted)' }}
                  >
                    {lot.day}
                  </span>
                </span>
                <span
                  className="ov-lot-flag inline-flex items-center gap-[7px] text-[12px] font-semibold"
                  style={{ color: TONE[lot.tone] }}
                >
                  <span
                    className="h-1.5 w-1.5 rounded-full"
                    style={{
                      background: TONE[lot.tone],
                      boxShadow: `0 0 8px ${TONE[lot.tone]}`,
                    }}
                  />
                  {lot.flag}
                </span>
              </Link>
            ))}
            <div
              className="ov-lot-note flex h-[38px] shrink-0 items-center gap-2.5 text-[12px]"
              style={{ borderTop: '1px solid var(--ov-line)' }}
            >
              <Info
                className="h-3.5 w-3.5 shrink-0"
                style={{ color: 'var(--ov-faint)' }}
                aria-hidden
              />
              <span
                className="ov-ellipsis"
                style={{ color: hovered ? 'var(--ov-ink)' : 'var(--ov-muted)' }}
              >
                {hovered
                  ? `${hovered.name} · ${hovered.note}`
                  : t`Di chuột vào một lô để xem lịch sử lô · cân TB là cân gần nhất, chưa cân lại thì là cân lúc nhập`}
              </span>
            </div>
          </div>
        </div>
      )}
    </section>
  );
};
