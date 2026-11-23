import React, { useMemo } from 'react';
import type { Sale } from '@/api/tenant/dashboard';
import type { Cattle, ProductionBatch } from '@/api/tenant/herd';
import type { MemberPoints } from '@/api/tenant/taskAcceptance';
import { useDiagnoses, useWorkBetween } from '@/hooks/queries/tenant/useDashboard';
import { useHealthCases } from '@/hooks/queries/tenant/useHealthCases';
import { buildHealth, buildHerd, buildWeek, lowPoints, ymd } from '../utils/overview';
import { HealthIsland, HerdIsland, WeekIsland } from './BottomIslands';

/** The bottom row: the week's work, health over 30 days and the herd over 30 days. */
export const BottomRow: React.FC<{
  today: string;
  now: Date;
  points: MemberPoints[] | undefined;
  board: { lots: ProductionBatch[]; cattle: Cattle[] } | undefined;
  sales: Sale[] | undefined;
}> = ({ today, now, points, board, sales }) => {
  const from = ymd(new Date(now.getFullYear(), now.getMonth(), now.getDate() - 6));
  const to = ymd(new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1));
  const work = useWorkBetween(`${from}T00:00:00`, `${to}T00:00:00`);
  const scans = useDiagnoses(true);
  const open = useHealthCases('OPEN');
  const closed = useHealthCases('CLOSED');

  const week = useMemo(() => (work.data ? buildWeek(today, work.data) : null), [today, work.data]);
  const low = useMemo(() => lowPoints(points ?? []), [points]);
  const health = useMemo(
    () =>
      scans.data && open.data && closed.data
        ? buildHealth(today, scans.data, open.data, closed.data)
        : null,
    [today, scans.data, open.data, closed.data],
  );
  const herd = useMemo(() => {
    if (!board || !sales) return null;
    const lotName = new Map(board.lots.map((l) => [l.id, l.name] as const));
    return buildHerd(today, board.cattle, sales, lotName);
  }, [today, board, sales]);

  return (
    <div className="ov-r3">
      <WeekIsland week={week} low={low} />
      <HealthIsland health={health} />
      <HerdIsland herd={herd} />
    </div>
  );
};
