/**
 * Cattle Feature Public API: the herd tab (one barn at a time) and a cow's sheet.
 */

export { CattleScreen } from './screens/CattleScreen';
export { CowScreen } from './screens/CowScreen';
export type { CattleSummary, Cow, CattleHealthStatus, CattleStats } from './types';
/** Query keys of the herd's reads, so other features share the same cached cow and barns. */
export { herdKeys } from './hooks/useBarnHerd';
