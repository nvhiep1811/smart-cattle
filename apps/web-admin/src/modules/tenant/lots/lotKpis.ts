import type { CowEconomics, LotEconomics } from '@/api/tenant/lotEconomics';

// A lot's performance in the feedlot measures beef research reports (Kansas State "Feedlot Facts", UMN Extension):
// days on feed, average daily gain, feed per kg gained, loss and age at sale. Pure, from the lot's own records; a
// measure without the data for it is null, never a guess. The farm records no death apart from other exits (a cull is
// an exit too), so loss counts every cow that left the lot but by sale: died or culled.

export interface LotKpis {
  /** Mean days a cow was in the lot: joined to sold, died or today. */
  daysOnFeed: number | null;
  /** Mean of the cows' own gains (kg a head a day), from their weighings. */
  adg: number | null;
  /** Feed logged for the lot ÷ the kg the cows gained in it. */
  feedPerKgGain: number | null;
  /** Cows that left the lot but by sale (died or culled) ÷ cows it had, in %. */
  lossPct: number;
  /** Mean age in months: at sale for a lot that sold cows, else today. */
  ageMonths: number | null;
  /** Whether ageMonths is the age at sale (else the age today). */
  ageAtSale: boolean;
}

const DAY = 86_400_000;
const days = (from: string, to: string) =>
  Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / DAY);
const months = (from: string, to: string) => days(from, to) / 30.4375;
const mean = (xs: number[]) => (xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : null);

/** A cow moved on to another lot is that lot's, not this one's. */
const counted = (c: CowEconomics) => !(c.leftOn && !c.soldOn && !c.exitedOn);

export function lotKpis(e: LotEconomics): LotKpis {
  const cows = e.cows.filter(counted);
  const sold = cows.filter((c) => c.soldOn);
  const gains = cows
    .map((c) =>
      c.intakeWeightKg != null && c.lastWeightKg != null ? c.lastWeightKg - c.intakeWeightKg : null,
    )
    .filter((g): g is number => g != null && g > 0);
  const gained = gains.reduce((a, b) => a + b, 0);
  const aged = (sold.length ? sold : cows.filter((c) => !c.leftOn)).flatMap((c) =>
    c.bornOn ? [months(c.bornOn, c.soldOn ?? e.today)] : [],
  );
  return {
    daysOnFeed: mean(cows.map((c) => Math.max(0, days(c.joinedOn, c.leftOn ?? e.today)))),
    adg: mean(cows.flatMap((c) => (c.adgKgPerDay != null ? [c.adgKgPerDay] : []))),
    feedPerKgGain: e.feedKg > 0 && gained > 0 ? e.feedKg / gained : null,
    lossPct: cows.length ? (cows.filter((c) => c.exitedOn != null).length / cows.length) * 100 : 0,
    ageMonths: mean(aged),
    ageAtSale: sold.length > 0,
  };
}
