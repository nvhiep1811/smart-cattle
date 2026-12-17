import type { PlanFormula } from './planFormulaModel.ts';

/* Inputs of the formula editor: strings while typing, a PlanFormula once every field is valid. */

export const EMPTY_FORMULA: PlanFormula = {
  baseFeeVnd: 0,
  perCowVnd: 0,
  freeCows: 0,
  staffBase: 0,
  staffPerStep: 0,
  farms: 1,
  scanOn: false,
  scanBase: 0,
  scanPerCow: 0,
  botOn: false,
  botBase: 0,
  botPerCow: 0,
  fcrReport: false,
  lotProfit: false,
  stepCows: 50,
};

export type NumberKey =
  | 'baseFeeVnd'
  | 'perCowVnd'
  | 'freeCows'
  | 'staffBase'
  | 'staffPerStep'
  | 'farms'
  | 'scanBase'
  | 'scanPerCow'
  | 'botBase'
  | 'botPerCow'
  | 'stepCows';
export type FlagKey = 'scanOn' | 'botOn' | 'fcrReport' | 'lotProfit';

export type FormulaDraft = Record<NumberKey, string> & Record<FlagKey, boolean>;
export type FormulaErrors = Partial<Record<NumberKey, 'required' | 'invalid' | 'min' | 'max'>>;

const SPEC: Record<NumberKey, { int: boolean; min: number; max: number; ai?: 'scanOn' | 'botOn' }> =
  {
    baseFeeVnd: { int: true, min: 0, max: 1e10 },
    perCowVnd: { int: true, min: 0, max: 1e9 },
    freeCows: { int: true, min: 0, max: 1000 },
    staffBase: { int: true, min: 0, max: 1000 },
    staffPerStep: { int: true, min: 0, max: 1000 },
    farms: { int: true, min: 1, max: 1000 },
    stepCows: { int: true, min: 1, max: 1000 },
    scanBase: { int: false, min: 0, max: 1e6, ai: 'scanOn' },
    scanPerCow: { int: false, min: 0, max: 1e6, ai: 'scanOn' },
    botBase: { int: false, min: 0, max: 1e6, ai: 'botOn' },
    botPerCow: { int: false, min: 0, max: 1e6, ai: 'botOn' },
  };
export const NUMBER_KEYS = Object.keys(SPEC) as NumberKey[];

/** "1,5" and "1.5" both read as 1.5; anything else is null. Negative numbers are left to the range check. */
export function parseDecimal(v: string): number | null {
  const s = v.trim().replace(',', '.');
  if (!/^-?\d+(\.\d+)?$/.test(s)) return null;
  return Number(s);
}

const show = (n: number) => String(n).replace('.', ',');

export function draftOfFormula(f: PlanFormula): FormulaDraft {
  const d = {} as FormulaDraft;
  for (const k of NUMBER_KEYS) d[k] = show(f[k]);
  d.scanOn = f.scanOn;
  d.botOn = f.botOn;
  d.fcrReport = f.fcrReport;
  d.lotProfit = f.lotProfit;
  return d;
}

export function formulaFromDraft(d: FormulaDraft): {
  formula: PlanFormula | null;
  errors: FormulaErrors;
} {
  const errors: FormulaErrors = {};
  const out = {
    ...EMPTY_FORMULA,
    scanOn: d.scanOn,
    botOn: d.botOn,
    fcrReport: d.fcrReport,
    lotProfit: d.lotProfit,
  };
  for (const k of NUMBER_KEYS) {
    const s = SPEC[k];
    if (s.ai && !d[s.ai]) {
      out[k] = d[k].trim() === '' ? 0 : (parseDecimal(d[k]) ?? 0);
      continue;
    }
    if (d[k].trim() === '') {
      errors[k] = 'required';
      continue;
    }
    const n = parseDecimal(d[k]);
    if (n === null || (s.int && !Number.isInteger(n))) {
      errors[k] = 'invalid';
      continue;
    }
    if (n < s.min) {
      errors[k] = 'min';
      continue;
    }
    if (n > s.max) {
      errors[k] = 'max';
      continue;
    }
    out[k] = n;
  }
  return Object.keys(errors).length ? { formula: null, errors } : { formula: out, errors };
}

export const sameFormula = (a: PlanFormula, b: PlanFormula) =>
  (Object.keys(a) as (keyof PlanFormula)[]).every((k) => a[k] === b[k]);
