import { translate } from '@smartcattle/i18n';
import type { CattleSummary } from '../types';

type BarnName = { id: string; name: string };

/** GET /cattle gives a cow its barnId only: its name comes from the farm's barns. */
export function withBarns<T extends CattleSummary>(
  cattle: T[],
  barns: BarnName[],
): (T & { barnName: string | null })[] {
  const names = new Map(barns.map((b) => [b.id, b.name]));
  return cattle.map((c) => ({ ...c, barnName: (c.barnId && names.get(c.barnId)) || null }));
}

/** The barns to filter by: those holding cows, in the farm's order. */
export function barnChoices(cattle: CattleSummary[], barns: BarnName[]): BarnName[] {
  const used = new Set(cattle.map((c) => c.barnId));
  return barns.filter((b) => used.has(b.id)).map((b) => ({ id: b.id, name: b.name }));
}

export function filterCattle<T extends CattleSummary>(
  cattle: T[],
  search: string,
  barnId: string | null,
): T[] {
  const q = search.trim().toLowerCase();
  return cattle.filter((c) => {
    const matchSearch =
      !q || c.code.toLowerCase().includes(q) || (c.name && c.name.toLowerCase().includes(q));
    return matchSearch && (barnId === null || c.barnId === barnId);
  });
}

export function calculateCattleStats(cattle: CattleSummary[]) {
  const total = cattle.length;
  const healthy = cattle.filter((c) => c.healthStatus !== 'TREATING').length;
  const treating = cattle.filter((c) => c.healthStatus === 'TREATING').length;
  return { total, healthy, treating };
}

export function formatCattleSubtitle(item: CattleSummary): string {
  const parts: string[] = [];
  parts.push(
    item.barnName ||
      translate(/*i18n*/ { id: 'field.cattleHelpers.barn', message: 'Chuồng chung' }),
  );
  if (item.breed) parts.push(item.breed);
  if (item.weightKg) parts.push(`${item.weightKg} kg`);
  return parts.join(' · ');
}
