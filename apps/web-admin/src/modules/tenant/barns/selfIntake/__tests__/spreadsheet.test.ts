/* eslint-disable lingui/no-unlocalized-strings */
import assert from 'node:assert/strict';
import test from 'node:test';
import { newRow } from '../rows.ts';
import {
  applyGridToRows,
  buildCsvTemplate,
  isGridPaste,
  parseClipboardGrid,
  parseCsv,
} from '../spreadsheet.ts';

let seq = 0;
const nextKey = () => `k-${++seq}`;

test('parseClipboardGrid splits Excel/Sheets TSV rows and trims cells', () => {
  const tsv = 'VN-001\t412\t38,6\tKhoẻ\r\nOWN-2\t398\t\t\r\n\r\n';
  assert.deepEqual(parseClipboardGrid(tsv), [
    ['VN-001', '412', '38,6', 'Khoẻ'],
    ['OWN-2', '398', '', ''],
  ]);
});

test('parseClipboardGrid also splits rows whose tabs became spaces, or that use semicolons', () => {
  // Copied from a chat window or Zalo text: the tabs arrive as runs of spaces.
  assert.deepEqual(parseClipboardGrid('DX-01    312    38,6    Khoẻ\nDX-02  298,5  38,4\n'), [
    ['DX-01', '312', '38,6', 'Khoẻ'],
    ['DX-02', '298,5', '38,4'],
  ]);
  assert.deepEqual(parseClipboardGrid('DX-01;312;38,6;Khoẻ\r\nDX-02;298,5;;'), [
    ['DX-01', '312', '38,6', 'Khoẻ'],
    ['DX-02', '298,5', '', ''],
  ]);
});

test('a space-separated paste with a header fills rows and skips the header', () => {
  const grid = parseClipboardGrid(
    'Mã thẻ tai    Cân (kg)    Nhiệt (°C)    Tình trạng\nDX-2612-01    312    38,6    Khoẻ\nDX-2612-09    267,5    39,8',
  );
  const res = applyGridToRows([newRow('r0')], 0, 0, grid, new Set(), nextKey);
  assert.equal(res.appliedCount, 2);
  assert.equal(res.rows[0].code, 'DX-2612-01');
  assert.equal(res.rows[0].weight, '312');
  assert.equal(res.rows[1].code, 'DX-2612-09');
  assert.equal(res.rows[1].temperature, '39,8');
});

test('isGridPaste: tabs, line breaks or spaces between values mean a table, one value does not', () => {
  assert.equal(isGridPaste('VN-001\t412'), true);
  assert.equal(isGridPaste('VN-001\nVN-002'), true);
  assert.equal(isGridPaste('DX-2612-02   298,5   38,4   Khoẻ'), true);
  assert.equal(isGridPaste('DX-01;312;38,6'), true);
  assert.equal(isGridPaste('VN-001'), false);
  assert.equal(isGridPaste(' 38,6 '), false);
});

test('parseCsv handles UTF-8 BOM, comma and semicolon delimiters, and quoted decimal commas', () => {
  const commaCsv =
    '\uFEFFMã thẻ tai,Cân (kg),Nhiệt (°C),Tình trạng\r\nVN-001,412,"38,6",Khoẻ\r\nOWN-2,"398,5","",\r\n';
  assert.deepEqual(parseCsv(commaCsv), [
    ['Mã thẻ tai', 'Cân (kg)', 'Nhiệt (°C)', 'Tình trạng'],
    ['VN-001', '412', '38,6', 'Khoẻ'],
    ['OWN-2', '398,5', '', ''],
  ]);

  const semiCsv = '\uFEFFMã thẻ tai;Cân (kg);Nhiệt (°C);Tình trạng\nVN-001;412,5;39,5;Khoẻ\n';
  assert.deepEqual(parseCsv(semiCsv), [
    ['Mã thẻ tai', 'Cân (kg)', 'Nhiệt (°C)', 'Tình trạng'],
    ['VN-001', '412,5', '39,5', 'Khoẻ'],
  ]);
});

test('applyGridToRows skips header, detects STOCK vs ON_COW, locks Khoẻ on fever, ignores non-Khoẻ condition', () => {
  const freeTags = new Set(['VN-001', 'VN-002']);
  const grid = [
    ['Mã thẻ tai', 'Cân (kg)', 'Nhiệt (°C)', 'Tình trạng'],
    ['VN-001', '412', '38,6', 'Khoẻ'],
    ['own-09', '395', '39,5', 'Khoẻ'],
    ['OWN-10', '400', '38,4', 'Ho nhẹ'],
  ];
  const res = applyGridToRows([newRow('r0')], 0, 0, grid, freeTags, nextKey);
  assert.equal(res.appliedCount, 3);
  assert.equal(res.truncated, false);
  assert.equal(res.ignoredConditionCount, 1);
  assert.equal(res.rows.length, 3);

  assert.equal(res.rows[0].tagSource, 'STOCK');
  assert.equal(res.rows[0].code, 'VN-001');
  assert.equal(res.rows[0].weight, '412');
  assert.equal(res.rows[0].temperature, '38,6');
  assert.equal(res.rows[0].condition.well, true);

  // Fever 39,5 must NOT stay well even though pasted cell said Khoẻ.
  assert.equal(res.rows[1].tagSource, 'ON_COW');
  assert.equal(res.rows[1].code, 'OWN-09');
  assert.equal(res.rows[1].condition.well, false);

  // Non-Khoẻ text ("Ho nhẹ") is ignored; symptoms must be picked in the table.
  assert.equal(res.rows[2].condition.well, false);
  assert.deepEqual(res.rows[2].condition.signs, []);
});

test('applyGridToRows supports pasting starting at weight column (startCol = 1)', () => {
  const initial = [
    { ...newRow('r0'), tagSource: 'STOCK' as const, code: 'VN-001' },
    { ...newRow('r1'), tagSource: 'STOCK' as const, code: 'VN-002' },
  ];
  const res = applyGridToRows(
    initial,
    0,
    1,
    [
      ['410', '38,5'],
      ['425', '38,8'],
    ],
    new Set(['VN-001', 'VN-002']),
    nextKey,
  );
  assert.equal(res.rows[0].code, 'VN-001');
  assert.equal(res.rows[0].weight, '410');
  assert.equal(res.rows[0].temperature, '38,5');
  assert.equal(res.rows[1].code, 'VN-002');
  assert.equal(res.rows[1].weight, '425');
});

test('applyGridToRows caps at 50 rows and reports truncated', () => {
  const big = Array.from({ length: 60 }, (_, i) => [`OWN-${i + 1}`, '400']);
  const res = applyGridToRows([newRow('r0')], 0, 0, big, new Set(), nextKey);
  assert.equal(res.rows.length, 50);
  assert.equal(res.appliedCount, 50);
  assert.equal(res.truncated, true);
});

test('buildCsvTemplate starts with UTF-8 BOM, has the 4 exact headers, and contains no fake sample numbers', () => {
  const csv = buildCsvTemplate();
  assert.ok(csv.startsWith('\uFEFF'));
  const lines = csv
    .slice(1)
    .split(/\r?\n/)
    .filter((l) => l.length > 0);
  assert.equal(lines.length, 1);
  assert.equal(lines[0], 'Mã thẻ tai,Cân (kg),Nhiệt (°C),Tình trạng');
});
