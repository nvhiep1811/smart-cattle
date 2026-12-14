export type PeriodStatus = 'DRAFT' | 'ACTIVE' | 'DISABLED';

export interface FixedPolicyState {
  scanOn: boolean;
  aiVisionWindowLimit: number;
  botOn: boolean;
  aiAgentWindowLimit: number;
  aiWindowHours: number;
  fcrReport: boolean;
  lotProfit: boolean;
  prioritySupport: boolean;
}

export interface FixedPeriodSavings {
  monthlyPriceVnd: number;
  yearlyPriceVnd: number;
  twelveMonthRetailVnd: number;
  monthlyEquivalentRoundedVnd: number;
  yearlySavingsVnd: number;
  monthlySavingsRoundedVnd: number;
  savingsPercentRounded: number | null;
  hasSavings: boolean;
  payTenMonths: boolean;
  warnNoSavings: boolean;
}

export interface FixedPlanDraft {
  tierRank: string;
  monthlyPriceVnd: string;
  monthlyStatus: PeriodStatus;
  yearlyPriceVnd: string;
  yearlyStatus: PeriodStatus;
  scanOn: boolean;
  aiVisionWindowLimit: string;
  botOn: boolean;
  aiAgentWindowLimit: string;
  aiWindowHours: string;
  fcrReport: boolean;
  lotProfit: boolean;
  prioritySupport: boolean;
}

export type FixedFieldKey =
  | 'tierRank'
  | 'monthlyPriceVnd'
  | 'yearlyPriceVnd'
  | 'aiVisionWindowLimit'
  | 'aiAgentWindowLimit'
  | 'aiWindowHours';

const MAX_PRICE_VND = 999_999_999_999;

const roundHalfUp = (numerator: number, denominator: number): number =>
  Math.floor((numerator * 2 + denominator) / (2 * denominator));

/** Mirrors backend FixedPlanPricing.savings(monthly, yearly) using exact integer VND math. */
export const computePeriodSavings = (monthlyPriceVnd: number, yearlyPriceVnd: number): FixedPeriodSavings => {
  if (!Number.isInteger(monthlyPriceVnd) || monthlyPriceVnd < 0 || monthlyPriceVnd > MAX_PRICE_VND) {
    throw new RangeError('monthlyPriceVnd out of range');
  }
  if (!Number.isInteger(yearlyPriceVnd) || yearlyPriceVnd < 0 || yearlyPriceVnd > MAX_PRICE_VND) {
    throw new RangeError('yearlyPriceVnd out of range');
  }
  const twelveMonthRetailVnd = monthlyPriceVnd * 12;
  const monthlyEquivalentRoundedVnd = roundHalfUp(yearlyPriceVnd, 12);
  if (monthlyPriceVnd === 0) {
    return {
      monthlyPriceVnd,
      yearlyPriceVnd,
      twelveMonthRetailVnd: 0,
      monthlyEquivalentRoundedVnd,
      yearlySavingsVnd: 0,
      monthlySavingsRoundedVnd: 0,
      savingsPercentRounded: null,
      hasSavings: false,
      payTenMonths: false,
      warnNoSavings: false,
    };
  }
  const yearlySavingsVnd = twelveMonthRetailVnd - yearlyPriceVnd;
  if (yearlySavingsVnd <= 0) {
    return {
      monthlyPriceVnd,
      yearlyPriceVnd,
      twelveMonthRetailVnd,
      monthlyEquivalentRoundedVnd,
      yearlySavingsVnd: 0,
      monthlySavingsRoundedVnd: 0,
      savingsPercentRounded: null,
      hasSavings: false,
      payTenMonths: false,
      warnNoSavings: true,
    };
  }
  const monthlySavingsRoundedVnd = roundHalfUp(yearlySavingsVnd, 12);
  const savingsBasisPoints = roundHalfUp(yearlySavingsVnd * 10_000, twelveMonthRetailVnd);
  const savingsPercentRounded = savingsBasisPoints / 100;
  return {
    monthlyPriceVnd,
    yearlyPriceVnd,
    twelveMonthRetailVnd,
    monthlyEquivalentRoundedVnd,
    yearlySavingsVnd,
    monthlySavingsRoundedVnd,
    savingsPercentRounded,
    hasSavings: true,
    payTenMonths: yearlyPriceVnd === monthlyPriceVnd * 10,
    warnNoSavings: false,
  };
};

const parseNonNegativeInt = (raw: string): number | null => {
  const trimmed = raw.trim().replace(/[.,_\s]/g, '');
  if (!/^\d+$/.test(trimmed)) return null;
  const num = Number(trimmed);
  return Number.isSafeInteger(num) ? num : null;
};

export interface ParsedFixedDraft {
  errors: Partial<Record<FixedFieldKey, string>>;
  tierRank: number | null;
  monthlyPriceVnd: number | null;
  yearlyPriceVnd: number | null;
  policy: FixedPolicyState | null;
}

export const parseFixedDraft = (draft: FixedPlanDraft, isDefaultPlan: boolean): ParsedFixedDraft => {
  const errors: Partial<Record<FixedFieldKey, string>> = {};

  let tierRank: number | null = null;
  if (draft.tierRank.trim() !== '') {
    tierRank = parseNonNegativeInt(draft.tierRank);
    if (tierRank === null || tierRank > 32767) errors.tierRank = 'invalid';
  }

  const monthlyPriceVnd = parseNonNegativeInt(draft.monthlyPriceVnd);
  if (monthlyPriceVnd === null || monthlyPriceVnd > MAX_PRICE_VND) {
    errors.monthlyPriceVnd = 'invalid';
  } else if (isDefaultPlan && monthlyPriceVnd !== 0) {
    errors.monthlyPriceVnd = 'free_must_be_zero';
  } else if (!isDefaultPlan && draft.monthlyStatus === 'ACTIVE' && monthlyPriceVnd <= 0) {
    errors.monthlyPriceVnd = 'active_must_be_positive';
  }

  const yearlyPriceVnd = parseNonNegativeInt(draft.yearlyPriceVnd);
  if (yearlyPriceVnd === null || yearlyPriceVnd > MAX_PRICE_VND) {
    errors.yearlyPriceVnd = 'invalid';
  } else if (isDefaultPlan && yearlyPriceVnd !== 0) {
    errors.yearlyPriceVnd = 'free_must_be_zero';
  } else if (!isDefaultPlan && draft.yearlyStatus === 'ACTIVE' && yearlyPriceVnd <= 0) {
    errors.yearlyPriceVnd = 'active_must_be_positive';
  }

  const aiWindowHours = parseNonNegativeInt(draft.aiWindowHours);
  if (aiWindowHours === null || aiWindowHours < 1 || aiWindowHours > 168) {
    errors.aiWindowHours = 'invalid';
  }

  const aiVisionWindowLimit = draft.scanOn ? parseNonNegativeInt(draft.aiVisionWindowLimit) : 0;
  if (draft.scanOn && aiVisionWindowLimit === null) {
    errors.aiVisionWindowLimit = 'invalid';
  }

  const aiAgentWindowLimit = draft.botOn ? parseNonNegativeInt(draft.aiAgentWindowLimit) : 0;
  if (draft.botOn && aiAgentWindowLimit === null) {
    errors.aiAgentWindowLimit = 'invalid';
  }

  const valid = Object.keys(errors).length === 0;
  return {
    errors,
    tierRank,
    monthlyPriceVnd,
    yearlyPriceVnd,
    policy: valid
      ? {
          scanOn: draft.scanOn,
          aiVisionWindowLimit: aiVisionWindowLimit ?? 0,
          botOn: draft.botOn,
          aiAgentWindowLimit: aiAgentWindowLimit ?? 0,
          aiWindowHours: aiWindowHours ?? 5,
          fcrReport: draft.fcrReport,
          lotProfit: draft.lotProfit,
          prioritySupport: draft.prioritySupport,
        }
      : null,
  };
};
