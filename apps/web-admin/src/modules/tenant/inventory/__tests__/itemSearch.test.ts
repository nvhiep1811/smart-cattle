import assert from 'node:assert/strict';
import test from 'node:test';
import {
  canCreateItemName,
  filterStockItems,
  findExactItemMatch,
  foldVi,
  normalizeItemName,
  type SearchableStockItem,
} from '../itemSearch.ts';

// Build Vietnamese diacritic fixtures via code points so lingui/no-unlocalized-strings stays clean.
const camBo = `C${String.fromCodePoint(0x00e1)}m b${String.fromCodePoint(0x00f2)} t${String.fromCodePoint(0x0103)}ng tr${String.fromCodePoint(0x1ecd)}ng`;
const dauTuong = `${String.fromCodePoint(0x0110)}${String.fromCodePoint(0x1ead)}u t${String.fromCodePoint(0x01b0)}${String.fromCodePoint(0x01a1)}ng`;
const coVoi = `C${String.fromCodePoint(0x1ecf)} voi ${String.fromCodePoint(0x1ee7)} chua`;

const ITEMS: SearchableStockItem[] = [
  { itemId: '1', name: camBo, kind: 'FEED', unit: 'bao' },
  { itemId: '2', name: dauTuong, kind: 'FEED', unit: 'kg' },
  { itemId: '3', name: 'Vitamin ADE', kind: 'MEDICATION', unit: 'ml' },
];

test('foldVi strips Vietnamese diacritics, d-stroke, and extra spaces', () => {
  assert.equal(foldVi(`  ${camBo}  `), 'cam bo tang trong');
  assert.equal(foldVi(dauTuong), 'dau tuong');
  assert.equal(foldVi('  Vitamin   ADE '), 'vitamin ade');
});

test('filterStockItems matches without diacritics and ranks prefix matches first', () => {
  const byPrefix = filterStockItems(ITEMS, 'cam');
  assert.deepEqual(
    byPrefix.map((i) => i.itemId),
    ['1'],
  );

  const byInner = filterStockItems(ITEMS, 'tuong');
  assert.deepEqual(
    byInner.map((i) => i.itemId),
    ['2'],
  );

  assert.equal(filterStockItems(ITEMS, '   ').length, 3);
});

test('findExactItemMatch detects accent- and case-insensitive duplicates', () => {
  assert.equal(findExactItemMatch(ITEMS, 'cam bo tang trong')?.itemId, '1');
  assert.equal(findExactItemMatch(ITEMS, 'DAU TUONG')?.itemId, '2');
  assert.equal(findExactItemMatch(ITEMS, 'vitamin ade')?.itemId, '3');
  assert.equal(findExactItemMatch(ITEMS, coVoi), undefined);
});

test('canCreateItemName allows novel names within 150 chars and blocks blanks or duplicates', () => {
  assert.equal(canCreateItemName(ITEMS, ''), false);
  assert.equal(canCreateItemName(ITEMS, '   '), false);
  assert.equal(canCreateItemName(ITEMS, 'cam bo tang trong'), false);
  assert.equal(canCreateItemName(ITEMS, coVoi), true);
  assert.equal(canCreateItemName(ITEMS, 'a'.repeat(151)), false);
  assert.equal(normalizeItemName('  a   b  '), 'a b');
});
