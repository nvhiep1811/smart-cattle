import { useLingui } from '@lingui/react/macro';
import {
  Boxes,
  ClipboardCheck,
  PackageOpen,
  Stethoscope,
  TriangleAlert,
  type LucideIcon,
} from 'lucide-react';
import React from 'react';
import { Link } from 'react-router-dom';
import type { AgendaRow, AgendaState, Need, NeedKind } from '../utils/overview';

const NEED: Record<NeedKind, { icon: LucideIcon; tone: string; tint: string }> = {
  review: {
    icon: ClipboardCheck,
    tone: '#a3e635',
    tint: 'rgba(163,230,53,.14)',
  },
  case: { icon: Stethoscope, tone: '#fb7185', tint: 'rgba(251,113,133,.14)' },
  request: {
    icon: PackageOpen,
    tone: '#f4f7f5',
    tint: 'rgba(255,255,255,.08)',
  },
  quota: {
    icon: TriangleAlert,
    tone: '#fbbf24',
    tint: 'rgba(251,191,36,.14)',
  },
  stock: { icon: Boxes, tone: '#fbbf24', tint: 'rgba(251,191,36,.14)' },
};

const AGENDA: Record<AgendaState, { time: string; state: string; fill: string; ring: string }> = {
  late: { time: '#fb7185', state: '#fb7185', fill: '#fb7185', ring: '#fb7185' },
  doing: {
    time: 'var(--ov-ink)',
    state: '#a3e635',
    fill: 'rgba(163,230,53,.25)',
    ring: '#a3e635',
  },
  next: {
    time: 'var(--ov-muted)',
    state: 'var(--ov-faint)',
    fill: 'transparent',
    ring: 'var(--ov-faint)',
  },
  done: {
    time: 'var(--ov-faint)',
    state: 'var(--ov-faint)',
    fill: 'var(--ov-faint)',
    ring: 'var(--ov-faint)',
  },
};

/** What waits on the owner today, then today's work in time order. */
export const TodayIsland: React.FC<{
  needs: Need[] | null;
  agenda: AgendaRow[] | null;
  hours: string | null;
}> = ({ needs, agenda, hours }) => {
  const { t } = useLingui();
  const stateText: Record<AgendaState, string> = {
    late: t`Trễ`,
    doing: t`Đang làm`,
    next: t`Sắp tới`,
    done: t`Xong`,
  };
  const total = needs?.reduce((n, x) => n + x.count, 0) ?? 0;

  return (
    <section
      className="ov-island ov-aside flex min-h-0 flex-col overflow-hidden"
      style={{ padding: '18px 20px 12px' }}
      aria-label={t`Cần bạn hôm nay`}
    >
      <div className="mb-1 flex items-baseline gap-2.5">
        <h2 className="ov-h">{t`Cần bạn hôm nay`}</h2>
        {needs && <span className="ov-k ov-n">{t`${total} mục`}</span>}
      </div>
      {!needs ? (
        <span className="ov-k py-2">{t`Đang tải…`}</span>
      ) : !needs.length ? (
        <span className="ov-k py-2">{t`Không có gì chờ bạn.`}</span>
      ) : (
        <div className="ov-scroll min-h-[54px] shrink">
          {needs.map((n) => {
            const look = NEED[n.kind];
            const Icon = look.icon;
            return (
              <Link
                key={n.kind}
                to={n.to}
                className="ov-row flex items-center gap-3 rounded-xl py-[9px]"
              >
                <span
                  className="flex h-8 w-8 shrink-0 items-center justify-center rounded-[10px]"
                  style={{ background: look.tint, color: look.tone }}
                >
                  <Icon className="h-4 w-4" aria-hidden />
                </span>
                <span className="flex min-w-0 flex-1 flex-col leading-[17px]">
                  <span className="font-semibold">{n.title}</span>
                  <span
                    className="ov-ellipsis text-[12px]"
                    style={{ color: 'var(--ov-muted)' }}
                    title={n.detail}
                  >
                    {n.detail}
                  </span>
                </span>
                <span className="ov-n text-[20px] font-semibold" style={{ color: look.tone }}>
                  {n.count}
                </span>
              </Link>
            );
          })}
        </div>
      )}

      <div
        className="mb-0.5 mt-2.5 shrink-0 flex items-baseline gap-2.5 pt-3"
        style={{ borderTop: '1px solid var(--ov-line)' }}
      >
        <h2 className="ov-h">{t`Lịch hôm nay`}</h2>
        {hours && <span className="ov-k ov-n">{hours}</span>}
      </div>
      <div className="ov-scroll min-h-[58px] flex-1">
        {!agenda ? (
          <span className="ov-k">{t`Đang tải…`}</span>
        ) : !agenda.length ? (
          <span className="ov-k">{t`Hôm nay chưa có việc nào.`}</span>
        ) : (
          agenda.map((a) => {
            const look = AGENDA[a.state];
            return (
              <div
                key={a.key}
                className="grid h-[29px] items-center gap-2.5"
                style={{ gridTemplateColumns: '44px 10px 1fr auto' }}
              >
                <span className="ov-n text-[12.5px] font-semibold" style={{ color: look.time }}>
                  {a.at}
                </span>
                <span
                  className="box-border h-2 w-2 rounded-full"
                  style={{
                    background: look.fill,
                    border: `1.5px solid ${look.ring}`,
                  }}
                />
                <span
                  className="ov-ellipsis text-[13px]"
                  style={{
                    color: a.state === 'done' ? 'var(--ov-muted)' : undefined,
                  }}
                  title={a.what}
                >
                  {a.what}
                </span>
                <span className="text-[11.5px] font-semibold" style={{ color: look.state }}>
                  {stateText[a.state]}
                </span>
              </div>
            );
          })
        )}
      </div>
    </section>
  );
};
