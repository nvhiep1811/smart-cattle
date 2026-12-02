export type KpiTileState = 'ok' | 'warn' | 'danger' | 'muted' | 'loading';

export type ActiveLotIconKind = 'active' | 'overdue' | 'empty';
export type GainIconKind = 'up' | 'slow' | 'down' | 'none';
export type SpentIconKind = 'active' | 'empty' | 'loading';
export type FinishedIconKind = 'profit' | 'loss' | 'even' | 'none';

export interface LotKpiInput {
  activeLots: number;
  overdueLots: number;
  adg: number | null;
  spent: number | null;
  finished: number | null;
}

export interface LotKpiStates {
  active: { state: KpiTileState; icon: ActiveLotIconKind };
  adg: { state: KpiTileState; icon: GainIconKind };
  spent: { state: KpiTileState; icon: SpentIconKind };
  finished: { state: KpiTileState; icon: FinishedIconKind };
}

/** Count active lots that have already passed their planned end date. */
export const countOverdueLots = (rows: readonly { done: boolean; left: number | null }[]): number =>
  rows.filter((r) => !r.done && r.left != null && r.left < 0).length;

/** Resolve the icon kind and semantic state for each of the 4 lot KPI tiles. */
export const resolveLotKpiStates = (input: LotKpiInput, targetAdg = 0.8): LotKpiStates => {
  const active: LotKpiStates['active'] =
    input.activeLots === 0
      ? { state: 'muted', icon: 'empty' }
      : input.overdueLots > 0
        ? { state: 'warn', icon: 'overdue' }
        : { state: 'ok', icon: 'active' };

  const adg: LotKpiStates['adg'] =
    input.adg == null
      ? { state: 'muted', icon: 'none' }
      : input.adg <= 0
        ? { state: 'danger', icon: 'down' }
        : input.adg < targetAdg
          ? { state: 'warn', icon: 'slow' }
          : { state: 'ok', icon: 'up' };

  const spent: LotKpiStates['spent'] =
    input.spent == null
      ? { state: 'loading', icon: 'loading' }
      : input.spent > 0
        ? { state: 'ok', icon: 'active' }
        : input.activeLots > 0
          ? { state: 'warn', icon: 'empty' }
          : { state: 'muted', icon: 'empty' };

  const finished: LotKpiStates['finished'] =
    input.finished == null
      ? { state: 'muted', icon: 'none' }
      : input.finished > 0
        ? { state: 'ok', icon: 'profit' }
        : input.finished < 0
          ? { state: 'danger', icon: 'loss' }
          : { state: 'muted', icon: 'even' };

  return { active, adg, spent, finished };
};
