/**
 * Pure search & deduplication helpers for the inventory item combobox.
 * Keeps Vietnamese accent folding and exact-name duplicate checks testable without DOM/React.
 */

export interface SearchableStockItem {
  itemId: string;
  name: string;
  kind: 'FEED' | 'MEDICATION';
  unit: string;
}

/** Collapse internal whitespace and trim ends before matching or creating an item name. */
export const normalizeItemName = (raw: string): string => raw.trim().replace(/\s+/g, ' ');

/** Lower-case and strip Vietnamese diacritics so "cam bo" matches "Cám bò" and "dau" matches "Đậu". */
export const foldVi = (text: string): string =>
  normalizeItemName(text)
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toLowerCase();

/** Return items whose name contains the folded query, placing prefix matches first. */
export const filterStockItems = <T extends SearchableStockItem>(
  items: readonly T[],
  query: string,
): T[] => {
  const needle = foldVi(query);
  if (!needle) return [...items];
  const prefix: T[] = [];
  const inner: T[] = [];
  for (const item of items) {
    const hay = foldVi(item.name);
    if (hay.startsWith(needle)) prefix.push(item);
    else if (hay.includes(needle)) inner.push(item);
  }
  return [...prefix, ...inner];
};

/** Find an existing item with the same folded name (prevents creating near-duplicates like "Cam bo" vs "Cám bò"). */
export const findExactItemMatch = <T extends SearchableStockItem>(
  items: readonly T[],
  rawName: string,
): T | undefined => {
  const target = foldVi(rawName);
  if (!target) return undefined;
  return items.find((item) => foldVi(item.name) === target);
};

/** Whether the typed query can be offered as a brand-new item name. */
export const canCreateItemName = <T extends SearchableStockItem>(
  items: readonly T[],
  rawName: string,
): boolean => {
  const clean = normalizeItemName(rawName);
  if (clean.length === 0 || clean.length > 150) return false;
  return !findExactItemMatch(items, clean);
};
