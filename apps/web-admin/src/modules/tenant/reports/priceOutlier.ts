/**
 * Pure price-outlier detection for feed logs.
 * Normal market fluctuations (up or down within 3x) are never flagged; only extreme typo-level swings
 * (> 3x or < 1/3 of the feed type's median price in the lot) trigger a warning.
 */

export const PRICE_OUTLIER_RATIO = 3;

export const isPriceOutlier = (
  unitPrice: number | null | undefined,
  medianPrice: number | null | undefined,
): boolean => {
  if (unitPrice == null || medianPrice == null || medianPrice <= 0 || unitPrice < 0) return false;
  return (
    unitPrice > medianPrice * PRICE_OUTLIER_RATIO || unitPrice * PRICE_OUTLIER_RATIO < medianPrice
  );
};

/** Human-readable multiplier against the reference/median price (e.g. "10" for 10x higher or lower). */
export const priceDeviationMultiplier = (
  unitPrice: number | null | undefined,
  referencePrice: number | null | undefined,
): number | null => {
  if (unitPrice == null || referencePrice == null || unitPrice <= 0 || referencePrice <= 0) {
    return null;
  }
  const ratio =
    unitPrice >= referencePrice ? unitPrice / referencePrice : referencePrice / unitPrice;
  return Math.round(ratio * 10) / 10;
};

export interface FeedPriceOutlierGroup {
  feedTypeId: string;
  feedTypeName: string;
  unit: string;
  medianUnitPrice: number;
  outlierCount: number;
  maxMultiplier: number;
  fromDay: string;
  toDayExclusive: string;
  sampleOutlierPrice: number;
}

const nextDay = (isoDate: string): string => {
  const [y, m, d] = isoDate.split('-').map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d + 1));
  return dt.toISOString().slice(0, 10);
};

export const detectOutlierGroups = (
  items: readonly {
    status: string;
    fedAt: string;
    feedTypeId: string;
    feedTypeName: string;
    unit: string;
    unitPrice: number | null;
  }[],
  medianByType: ReadonlyMap<string, number | null>,
): FeedPriceOutlierGroup[] => {
  const grouped = new Map<
    string,
    {
      feedTypeName: string;
      unit: string;
      median: number;
      count: number;
      maxRatio: number;
      minDay: string;
      maxDay: string;
      samplePrice: number;
    }
  >();

  for (const row of items) {
    if (row.status !== 'ACTIVE') continue;
    const median = medianByType.get(row.feedTypeId);
    if (!isPriceOutlier(row.unitPrice, median) || median == null || row.unitPrice == null) continue;
    const day = row.fedAt.slice(0, 10);
    const mult = priceDeviationMultiplier(row.unitPrice, median) ?? PRICE_OUTLIER_RATIO;
    const prev = grouped.get(row.feedTypeId);
    if (!prev) {
      grouped.set(row.feedTypeId, {
        feedTypeName: row.feedTypeName,
        unit: row.unit,
        median,
        count: 1,
        maxRatio: mult,
        minDay: day,
        maxDay: day,
        samplePrice: row.unitPrice,
      });
    } else {
      prev.count += 1;
      if (mult > prev.maxRatio) {
        prev.maxRatio = mult;
        prev.samplePrice = row.unitPrice;
      }
      if (day < prev.minDay) prev.minDay = day;
      if (day > prev.maxDay) prev.maxDay = day;
    }
  }

  return [...grouped.entries()].map(([feedTypeId, g]) => ({
    feedTypeId,
    feedTypeName: g.feedTypeName,
    unit: g.unit,
    medianUnitPrice: g.median,
    outlierCount: g.count,
    maxMultiplier: g.maxRatio,
    fromDay: g.minDay,
    toDayExclusive: nextDay(g.maxDay),
    sampleOutlierPrice: g.samplePrice,
  }));
};
