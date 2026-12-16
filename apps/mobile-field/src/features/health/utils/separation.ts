import { i18n, translate } from '@smartcattle/i18n';
// Where a cow with urgent readings is taken before they are sent (design: khẩn cấp và điểm nhân viên, mục 2): kept
// apart where it stands, or moved into an isolation barn with room or an empty barn. Never a barn with a herd in it.

export type BarnLike = {
  id: string;
  name: string;
  capacity: number;
  occupancy: number;
  status: string;
  layout?: { purpose?: string | null } | null;
};

export type Separation = { mode: 'MOVED' | 'IN_PLACE'; toBarnId?: string | null };

export type Place = {
  key: string;
  kind: 'here' | 'isolation' | 'empty';
  name: string;
  /** As the "Tách sang" row shows it: "Tại chỗ", or the barn's name. */
  short: string;
  /** Room left, for an isolation barn. */
  room: number | null;
  separation: Separation;
};

const byName = (a: BarnLike, b: BarnLike) => a.name.localeCompare(b.name, 'vi');

/**
 * The places to choose from, in order: in place (always, first), isolation barns with room, empty barns. A cow in an
 * isolation barn already is only kept where it is.
 */
export function separationPlaces(
  barns: BarnLike[],
  here: { id: string; name: string; purpose: string | null } | null,
): Place[] {
  const inPlace: Place = {
    key: 'IN_PLACE',
    kind: 'here',
    name: here
      ? i18n.locale === 'en'
        ? `In place · ${here.name}`
        : `Tại chỗ · ${here.name}`
      : translate(/*i18n*/ { id: 'field.separation.inPlace', message: 'Tại chỗ' }),
    short: translate(/*i18n*/ { id: 'field.separation.inPlace', message: 'Tại chỗ' }),
    room: null,
    separation: { mode: 'IN_PLACE' },
  };
  if (here?.purpose === 'ISOLATION') return [inPlace];
  const open = barns.filter((b) => b.status === 'ACTIVE' && b.id !== here?.id);
  const isolation = open
    .filter((b) => b.layout?.purpose === 'ISOLATION' && b.occupancy < b.capacity)
    .sort(byName)
    .map((b): Place => ({
      key: b.id,
      kind: 'isolation',
      name: b.name,
      short: b.name,
      room: b.capacity - b.occupancy,
      separation: { mode: 'MOVED', toBarnId: b.id },
    }));
  const empty = open
    .filter((b) => b.layout?.purpose !== 'ISOLATION' && b.occupancy === 0 && b.capacity > 0)
    .sort(byName)
    .map((b): Place => ({
      key: b.id,
      kind: 'empty',
      name: b.name,
      short: b.name,
      room: null,
      separation: { mode: 'MOVED', toBarnId: b.id },
    }));
  return [inPlace, ...isolation, ...empty];
}

/** The place picked, else the best one: an isolation barn with room, else an empty barn, else in place. */
export const placeOf = (places: Place[], picked: string | null) =>
  places.find((p) => p.key === picked) ??
  places.find((p) => p.kind === 'isolation') ??
  places.find((p) => p.kind === 'empty') ??
  places[0];
