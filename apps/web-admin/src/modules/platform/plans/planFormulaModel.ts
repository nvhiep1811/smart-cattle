/*
 * Plan formula (Super Admin). Pure mirror of the backend `PlanFormula.quote`; the numbers in
 * __tests__/planFormulaModel.test.ts are the shared examples of docs/superpowers/plans/goi-hop-dong-api.md §4.
 */

export interface PlanFormula {
  baseFeeVnd: number;
  perCowVnd: number;
  freeCows: number;
  staffBase: number;
  staffPerStep: number;
  farms: number;
  scanOn: boolean;
  scanBase: number;
  scanPerCow: number;
  botOn: boolean;
  botBase: number;
  botPerCow: number;
  fcrReport: boolean;
  lotProfit: boolean;
  stepCows: number;
}

export interface PlanQuote {
  cows: number;
  priceVnd: number;
  staffSeats: number;
  farms: number;
  /** Photos per month; null when the plan has no skin scan. */
  aiVisionMonthly: number | null;
  /** Assistant questions per month; null when the plan has no assistant. */
  aiAgentMonthly: number | null;
  fcrReport: boolean;
  lotProfit: boolean;
}

/** Staff grow by `staffPerStep` for every 50 cows, whatever the buying step is. */
export const STAFF_STEP_COWS = 50;

/** Half up, tolerant of binary noise such as 0.4 × 125 = 50.00000000000001. */
export const roundHalfUp = (x: number) => Math.floor(x + 0.5 + 1e-9);

/** Cows a buyer may pick: at least 1, and a whole number of steps above the free cows. */
export function isValidCows(f: PlanFormula, cows: number): boolean {
  if (!Number.isInteger(cows) || cows < 1) return false;
  if (cows <= f.freeCows) return true;
  return f.stepCows > 0 && (cows - f.freeCows) % f.stepCows === 0;
}

export function quotePlan(f: PlanFormula, cows: number): PlanQuote {
  if (!isValidCows(f, cows))
    throw new RangeError(`cows ${cows} is not a valid herd size for this plan`);
  const ai = (on: boolean, base: number, perCow: number) =>
    on ? roundHalfUp(base + perCow * cows) : null;
  return {
    cows,
    priceVnd: f.baseFeeVnd + f.perCowVnd * Math.max(0, cows - f.freeCows),
    staffSeats: f.staffBase + f.staffPerStep * Math.floor(cows / STAFF_STEP_COWS),
    farms: f.farms,
    aiVisionMonthly: ai(f.scanOn, f.scanBase, f.scanPerCow),
    aiAgentMonthly: ai(f.botOn, f.botBase, f.botPerCow),
    fcrReport: f.fcrReport,
    lotProfit: f.lotProfit,
  };
}
