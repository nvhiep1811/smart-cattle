export type { CattleHealthStatus, CattleSummary, Cow, CattlePage } from '@/api/cattle.api';

export interface CattleStats {
  total: number;
  healthy: number;
  treating: number;
}
