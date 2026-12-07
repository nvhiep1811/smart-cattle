export type KpiTileState = 'ok' | 'warn' | 'danger' | 'muted' | 'loading';

export type OccupancyIconKind = 'warehouse';
export type AttentionIconKind = 'healthy' | 'alert';
export type BarnGainIconKind = 'up' | 'slow' | 'down' | 'none';
export type UnassignedIconKind = 'clear' | 'pending';

export interface BarnKpiInput {
  occupancy: number;
  capacity: number;
  attentionSevere: number;
  attentionModerate: number;
  dailyGainKg: number | null;
  unassignedCount: number;
}

export interface BarnKpiStates {
  occupancy: { state: KpiTileState; icon: OccupancyIconKind };
  attention: { state: KpiTileState; icon: AttentionIconKind };
  gain: { state: KpiTileState; icon: BarnGainIconKind };
  unassigned: { state: KpiTileState; icon: UnassignedIconKind };
}

/** Capacity share above which the barn overview flags the farm as nearly full. */
const NEAR_FULL_PCT = 95;

/** Resolve the icon kind and semantic state for each of the 4 barn KPI tiles. */
export const resolveBarnKpiStates = (input: BarnKpiInput, targetAdg = 0.8): BarnKpiStates => {
  const fillPct = input.capacity > 0 ? Math.round((input.occupancy / input.capacity) * 100) : 0;

  const occupancy: BarnKpiStates['occupancy'] =
    input.occupancy === 0
      ? { state: 'muted', icon: 'warehouse' }
      : fillPct >= NEAR_FULL_PCT
        ? { state: 'warn', icon: 'warehouse' }
        : { state: 'ok', icon: 'warehouse' };

  const attention: BarnKpiStates['attention'] =
    input.attentionSevere > 0
      ? { state: 'danger', icon: 'alert' }
      : input.attentionModerate > 0
        ? { state: 'warn', icon: 'alert' }
        : { state: 'ok', icon: 'healthy' };

  const gain: BarnKpiStates['gain'] =
    input.dailyGainKg == null
      ? { state: 'muted', icon: 'none' }
      : input.dailyGainKg <= 0
        ? { state: 'danger', icon: 'down' }
        : input.dailyGainKg < targetAdg
          ? { state: 'warn', icon: 'slow' }
          : { state: 'ok', icon: 'up' };

  const unassigned: BarnKpiStates['unassigned'] =
    input.unassignedCount === 0
      ? { state: 'ok', icon: 'clear' }
      : { state: 'warn', icon: 'pending' };

  return { occupancy, attention, gain, unassigned };
};
