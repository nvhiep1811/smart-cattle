import {
  UNASSESSED,
  canTickWell,
  conditionHealthy,
  settle,
  type Condition,
} from '../../../../components/domain/condition.ts';

export const FEVER_AT = 39.5;
export const WEIGHT_MIN = 30;
export const WEIGHT_MAX = 1500;
export const TEMP_MIN = 30;
export const TEMP_MAX = 45;
export const MAX_COWS = 50;

export const rowCellId = (rowKey: string, field: RowField) => `self-cow-${rowKey}-${field}`;

export type TagSource = 'STOCK' | 'ON_COW';

export interface CowRow {
  key: string;
  tagSource: TagSource;
  code: string;
  weight: string;
  temperature: string;
  condition: Condition;
  isolationBarnId: string | null;
}

export type RowField = 'earTagCode' | 'weightKg' | 'temperature' | 'healthy' | 'isolationBarnId';
export type RowProblem =
  | 'required'
  | 'badCode'
  | 'twice'
  | 'notFree'
  | 'known'
  | 'range'
  | 'wellWithFever';

export interface RowError {
  key: string;
  field: RowField;
  problem: RowProblem;
  text?: string;
}

export interface BarnRoom {
  id: string;
  name: string;
  free: number;
}

export interface SelfCowBody {
  tagSource: TagSource;
  earTagCode: string;
  weightKg: number;
  temperature: number | null;
  healthy: boolean | null;
  signs: string[];
  otherSigns: string[];
  isolationBarnId: string | null;
}

const CODE_RE = /^[A-Za-z0-9][A-Za-z0-9-]*$/;
const DECIMAL_RE = /^\d+(?:[.,]\d+)?$/;
const SERVER_ROW_RE =
  /^cows\[(\d+)\]\.(earTagCode|weightKg|temperature|healthy|isolationBarnId):\s*(.+)$/;

/** Parses a decimal number typed with '.' or ',' ("39,5" -> 39.5; "" or "abc" -> null). */
export function parseDecimal(text: string): number | null {
  const s = text.trim();
  if (!s || !DECIMAL_RE.test(s)) return null;
  const n = Number(s.replace(',', '.'));
  return Number.isFinite(n) ? n : null;
}

/** Normalizes an ear tag code: trimmed; ON_COW tags are uppercased. */
export function normalizeCode(source: TagSource, code: string): string {
  const trimmed = code.trim();
  return source === 'ON_COW' ? trimmed.toUpperCase() : trimmed;
}

/** True when the row's parsed temperature reaches or exceeds the fever threshold (39.5 °C). */
export function isFever(row: CowRow): boolean {
  const t = parseDecimal(row.temperature);
  return t != null && t >= FEVER_AT;
}

/** Khoẻ can be selected only when no sign is ticked and the cow is not feverish. */
export function canTickWellRow(row: CowRow): boolean {
  return canTickWell(row.condition) && !isFever(row);
}

/** Clears Khoẻ whenever the row's temperature reaches fever. */
export function settleRow(row: CowRow): CowRow {
  const settled = settle(row.condition, isFever(row));
  return settled === row.condition ? row : { ...row, condition: settled };
}

/** Creates an empty STOCK row with unassessed condition. */
export function newRow(key: string): CowRow {
  return {
    key,
    tagSource: 'STOCK',
    code: '',
    weight: '',
    temperature: '',
    condition: UNASSESSED,
    isolationBarnId: null,
  };
}

/** Fills blank STOCK rows with the next unused FREE tags, never repeating codes already in the table. */
export function fillStock(rows: CowRow[], free: string[]): CowRow[] {
  const used = new Set<string>();
  for (const r of rows) {
    const code = normalizeCode(r.tagSource, r.code);
    if (code) used.add(code);
  }
  const available = free.filter((c) => !used.has(c));
  let cursor = 0;
  return rows.map((r) => {
    if (r.tagSource !== 'STOCK' || r.code.trim() !== '') return r;
    const next = available[cursor];
    if (!next) return r;
    cursor += 1;
    used.add(next);
    return { ...r, code: next };
  });
}

/** Validates every row in row order, then field order; duplicate tags report on the later row. */
export function rowErrors(
  rows: CowRow[],
  ctx: { free: ReadonlySet<string>; known: ReadonlySet<string> },
): RowError[] {
  const errors: RowError[] = [];
  const seen = new Set<string>();

  for (const row of rows) {
    const code = normalizeCode(row.tagSource, row.code);
    if (!code) {
      errors.push({ key: row.key, field: 'earTagCode', problem: 'required' });
    } else if (code.length > 80 || !CODE_RE.test(code)) {
      errors.push({ key: row.key, field: 'earTagCode', problem: 'badCode' });
    } else if (seen.has(code)) {
      errors.push({ key: row.key, field: 'earTagCode', problem: 'twice' });
    } else {
      seen.add(code);
      if (row.tagSource === 'STOCK' && !ctx.free.has(code)) {
        errors.push({ key: row.key, field: 'earTagCode', problem: 'notFree' });
      } else if (row.tagSource === 'ON_COW' && ctx.known.has(code)) {
        errors.push({ key: row.key, field: 'earTagCode', problem: 'known' });
      }
    }

    const weightRaw = row.weight.trim();
    if (!weightRaw) {
      errors.push({ key: row.key, field: 'weightKg', problem: 'required' });
    } else {
      const w = parseDecimal(weightRaw);
      if (w == null || w < WEIGHT_MIN || w > WEIGHT_MAX) {
        errors.push({ key: row.key, field: 'weightKg', problem: 'range' });
      }
    }

    const tempRaw = row.temperature.trim();
    if (tempRaw) {
      const temp = parseDecimal(tempRaw);
      if (temp == null || temp < TEMP_MIN || temp > TEMP_MAX) {
        errors.push({ key: row.key, field: 'temperature', problem: 'range' });
      }
    }

    if (row.condition.well && isFever(row)) {
      errors.push({ key: row.key, field: 'healthy', problem: 'wellWithFever' });
    }
  }

  return errors;
}

/** Maps a backend row-scoped error ("cows[i].field: reason") to its table cell. */
export function serverRowError(message: string, rows: CowRow[]): RowError | null {
  const match = SERVER_ROW_RE.exec(message.trim());
  if (!match) return null;
  const idx = Number(match[1]);
  const row = rows[idx];
  if (!row) return null;
  return {
    key: row.key,
    field: match[2] as RowField,
    problem: 'range',
    text: match[3].trim(),
  };
}

/** Allocates `need` cows across existing barns then the optional new barn; omits unused barns. */
export function barnPlan(
  need: number,
  barns: BarnRoom[],
  newBarn: { name: string; capacity: number } | null,
): { rows: { id: string | 'new'; name: string; cows: number }[]; short: number } {
  const out: { id: string | 'new'; name: string; cows: number }[] = [];
  let left = Math.max(0, need);
  for (const b of barns) {
    if (left <= 0) break;
    const room = Math.max(0, b.free);
    const cows = Math.min(left, room);
    if (cows > 0) {
      out.push({ id: b.id, name: b.name, cows });
      left -= cows;
    }
  }
  if (newBarn && left > 0) {
    const cap = Math.max(0, Math.floor(newBarn.capacity));
    const cows = Math.min(left, cap);
    if (cows > 0) {
      out.push({ id: 'new', name: newBarn.name, cows });
      left -= cows;
    }
  }
  return { rows: out, short: Math.max(0, left) };
}

/** Converts UI rows into the backend `SelfCow` request payload. */
export function toRequestCows(rows: CowRow[]): SelfCowBody[] {
  return rows.map((r) => {
    const settled = settleRow(r);
    const temp = parseDecimal(settled.temperature);
    const weight = parseDecimal(settled.weight) ?? 0;
    return {
      tagSource: settled.tagSource,
      earTagCode: normalizeCode(settled.tagSource, settled.code),
      weightKg: Math.round(weight * 100) / 100,
      temperature: temp == null ? null : Math.round(temp * 10) / 10,
      healthy: conditionHealthy(settled.condition),
      signs: [...settled.condition.signs],
      otherSigns: [...settled.condition.extra],
      isolationBarnId: settled.isolationBarnId,
    };
  });
}
