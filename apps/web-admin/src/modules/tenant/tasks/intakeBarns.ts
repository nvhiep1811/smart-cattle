/**
 * Where a new lot may go (1 chuồng = 1 lô): an active barn that is not the isolation barn, with no cow and no running
 * lot. Nhập bò in the giao-việc menu opens only while one exists; the intake's barn picker lists the same barns.
 */
interface BarnLike {
  id: string;
  status: string;
  occupancy: number;
  capacity: number;
  layout?: { purpose?: string | null } | null;
}

/** The barns a lot can live in: active, not the isolation barn. */
export const lotBarnsOf = <B extends BarnLike>(barns: B[]): B[] =>
  barns.filter((b) => b.status === 'ACTIVE' && b.layout?.purpose !== 'ISOLATION');

/** A barn with cows or a running lot (lots keyed by barn id). */
export const barnTaken = (b: BarnLike, lots: ReadonlyMap<string, unknown> | undefined) =>
  b.occupancy > 0 || !!lots?.get(b.id);

/** The empty barns a new lot may go into. */
export const freeLotBarns = <B extends BarnLike>(
  barns: B[],
  lots: ReadonlyMap<string, unknown> | undefined,
): B[] => lotBarnsOf(barns).filter((b) => !barnTaken(b, lots) && b.capacity > 0);
