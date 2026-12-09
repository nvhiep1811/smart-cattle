import { UNASSESSED } from '../../../../components/domain/condition.ts';
import { MAX_COWS, newRow, settleRow, type CowRow } from './rows.ts';

export type GridApplyResult = {
  rows: CowRow[];
  appliedCount: number;
  truncated: boolean;
  ignoredConditionCount: number;
};

const stripBom = (text: string): string => (text.charCodeAt(0) === 0xfeff ? text.slice(1) : text);

/** One pasted line: tab-separated (Excel / Google Sheets), else semicolons, else spaces (tabs a chat or Zalo text
 * turned into spaces; no cell holds a space: tags have none, numbers neither, Tình trạng is "Khoẻ" or blank). */
const splitPastedLine = (line: string): string[] => {
  if (line.includes('\t')) return line.split('\t').map((cell) => cell.trim());
  if (line.includes(';')) return line.split(';').map((cell) => cell.trim());
  return line.trim().split(/\s+/);
};

/** Split spreadsheet clipboard text (Excel / Google Sheets / Zalo table) into rows of cells. */
export const parseClipboardGrid = (raw: string): string[][] => {
  const text = stripBom(raw);
  const lines = text.split(/\r\n|\n|\r/);
  const out: string[][] = [];
  for (const line of lines) {
    if (line.trim() === '') continue;
    out.push(splitPastedLine(line));
  }
  return out;
};

/** Whether a paste into one cell is a table to spread over the grid rather than one value: tabs, line breaks,
 * semicolons, or several values separated by spaces. */
export const isGridPaste = (raw: string): boolean => {
  const text = raw.trim();
  return /[\t\n\r;]/.test(text) || /\S\s+\S/.test(text);
};

/** Detect whether the first non-empty CSV line uses ';' or ',' as delimiter outside quotes. */
const detectDelimiter = (line: string): ',' | ';' => {
  let inQuotes = false;
  let commas = 0;
  let semis = 0;
  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (ch === '"') {
      if (inQuotes && line[i + 1] === '"') i++;
      else inQuotes = !inQuotes;
    } else if (!inQuotes) {
      if (ch === ',') commas++;
      else if (ch === ';') semis++;
    }
  }
  return semis > commas ? ';' : ',';
};

/** RFC-4180 CSV parser supporting UTF-8 BOM, ',' or ';' delimiter, quoted values, and decimal commas. */
export const parseCsv = (raw: string): string[][] => {
  const text = stripBom(raw);
  const firstLine = text.split(/\r\n|\n|\r/).find((l) => l.trim() !== '') ?? '';
  if (!firstLine) return [];
  const delim = detectDelimiter(firstLine);

  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let inQuotes = false;

  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if (inQuotes) {
      if (ch === '"') {
        if (text[i + 1] === '"') {
          cell += '"';
          i++;
        } else {
          inQuotes = false;
        }
      } else {
        cell += ch;
      }
      continue;
    }
    if (ch === '"') {
      inQuotes = true;
    } else if (ch === delim) {
      row.push(cell.trim());
      cell = '';
    } else if (ch === '\r' || ch === '\n') {
      if (ch === '\r' && text[i + 1] === '\n') i++;
      row.push(cell.trim());
      if (row.some((c) => c !== '')) rows.push(row);
      row = [];
      cell = '';
    } else {
      cell += ch;
    }
  }
  row.push(cell.trim());
  if (row.some((c) => c !== '')) rows.push(row);
  return rows;
};

const foldSimple = (s: string): string =>
  s
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/gi, 'd')
    .trim()
    .toLowerCase();

const isHeaderRow = (cells: string[]): boolean => {
  const joined = cells.map(foldSimple).join(' ');
  return (
    joined.includes('ma the') ||
    joined.includes('the tai') ||
    joined.includes('ear tag') ||
    joined.includes('can (kg)') ||
    joined.includes('nhiet') ||
    joined.includes('tinh trang')
  );
};

const parseConditionCell = (raw: string): { recognized: boolean; well: boolean } => {
  const v = foldSimple(raw);
  if (v === '' || v === '-' || v === '—') return { recognized: true, well: false };
  if (v === 'khoe' || v === 'healthy') return { recognized: true, well: true };
  return { recognized: false, well: false };
};

/**
 * Fill self-intake rows from a 2D spreadsheet/CSV grid starting at (startIndex, startCol).
 * Never saves; only fills rows, preserves existing rows outside the pasted region, caps at MAX_COWS (50),
 * enforces fever locking (≥ 39.5 °C), and only accepts "Khoẻ" or blank in the condition column.
 */
export const applyGridToRows = (
  current: CowRow[],
  startIndex: number,
  startCol: 0 | 1 | 2 | 3,
  grid: string[][],
  freeTagSet: ReadonlySet<string>,
  nextKey: () => string,
): GridApplyResult => {
  const data =
    startCol === 0 && grid.length > 0 && isHeaderRow(grid[0]) ? grid.slice(1) : grid;
  if (data.length === 0) {
    return { rows: current, appliedCount: 0, truncated: false, ignoredConditionCount: 0 };
  }

  const next = current.map((r) => ({ ...r }));
  let appliedCount = 0;
  let truncated = false;
  let ignoredConditionCount = 0;

  for (let i = 0; i < data.length; i++) {
    const rowIdx = startIndex + i;
    if (rowIdx >= MAX_COWS) {
      truncated = true;
      break;
    }
    while (next.length <= rowIdx) {
      next.push(newRow(nextKey()));
    }
    let row = next[rowIdx];
    const cells = data[i];
    for (let c = 0; c < cells.length; c++) {
      const col = startCol + c;
      const val = cells[c]?.trim() ?? '';
      if (col === 0) {
        if (val !== '') {
          if (freeTagSet.has(val)) {
            row = { ...row, tagSource: 'STOCK', code: val };
          } else {
            row = { ...row, tagSource: 'ON_COW', code: val.toUpperCase() };
          }
        }
      } else if (col === 1) {
        row = { ...row, weight: val };
      } else if (col === 2) {
        row = settleRow({ ...row, temperature: val });
      } else if (col === 3) {
        const parsed = parseConditionCell(val);
        if (!parsed.recognized) {
          ignoredConditionCount++;
          row = { ...row, condition: UNASSESSED, isolationBarnId: null };
        } else {
          row = settleRow({
            ...row,
            condition: parsed.well ? { ...UNASSESSED, well: true } : UNASSESSED,
            isolationBarnId: null,
          });
        }
      }
    }
    next[rowIdx] = row;
    appliedCount++;
  }

  return { rows: next, appliedCount, truncated, ignoredConditionCount };
};

/** UTF-8 BOM CSV template with the four spec columns and zero fake sample numbers. */
export const buildCsvTemplate = (): string =>
  // eslint-disable-next-line lingui/no-unlocalized-strings -- Canonical Vietnamese CSV template header per spec 5.5
  '\uFEFFMã thẻ tai,Cân (kg),Nhiệt (°C),Tình trạng\r\n';
