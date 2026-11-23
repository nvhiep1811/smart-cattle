import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { placeOf, separationPlaces, type BarnLike } from '../features/health/utils/separation.ts';

const barn = (id: string, over: Partial<BarnLike> = {}): BarnLike => ({
  id,
  name: `Chuồng ${id}`,
  capacity: 10,
  occupancy: 0,
  status: 'ACTIVE',
  layout: null,
  ...over,
});
const here = { id: 'A', name: 'Chuồng A', purpose: null };

describe('Khẩn · Gửi: where the cow is taken first', () => {
  it('offers in place first, then isolation barns with room, then empty barns; never a barn with a herd', () => {
    const places = separationPlaces(
      [
        barn('A', { occupancy: 8 }),
        barn('E'),
        barn('H', { occupancy: 3 }),
        barn('I', { occupancy: 2, capacity: 5, layout: { purpose: 'ISOLATION' } }),
        barn('F', { occupancy: 5, capacity: 5, layout: { purpose: 'ISOLATION' } }),
        barn('X', { status: 'INACTIVE' }),
      ],
      here,
    );
    assert.deepEqual(
      places.map((p) => [p.kind, p.name, p.room]),
      [
        ['here', 'Tại chỗ · Chuồng A', null],
        ['isolation', 'Chuồng I', 3],
        ['empty', 'Chuồng E', null],
      ],
    );
    assert.deepEqual(places[1].separation, { mode: 'MOVED', toBarnId: 'I' });
    assert.deepEqual(places[0].separation, { mode: 'IN_PLACE' });
    assert.deepEqual(
      places.map((p) => p.short),
      ['Tại chỗ', 'Chuồng I', 'Chuồng E'],
    );
  });

  it('picks an isolation barn first, else an empty one, else in place; what was picked stays', () => {
    const iso = barn('I', { layout: { purpose: 'ISOLATION' } });
    assert.equal(placeOf(separationPlaces([barn('E'), iso], here), null).key, 'I');
    assert.equal(placeOf(separationPlaces([barn('E')], here), null).key, 'E');
    assert.equal(
      placeOf(separationPlaces([barn('H', { occupancy: 1 })], here), null).key,
      'IN_PLACE',
    );
    assert.equal(placeOf(separationPlaces([barn('E'), iso], here), 'IN_PLACE').key, 'IN_PLACE');
    // A barn picked that has since filled up falls back to the best one left.
    assert.equal(placeOf(separationPlaces([barn('E')], here), 'I').key, 'E');
  });

  it('keeps a cow already in an isolation barn where it is', () => {
    const places = separationPlaces([barn('E')], {
      id: 'I',
      name: 'Cách ly',
      purpose: 'ISOLATION',
    });
    assert.deepEqual(
      places.map((p) => p.name),
      ['Tại chỗ · Cách ly'],
    );
  });
});
