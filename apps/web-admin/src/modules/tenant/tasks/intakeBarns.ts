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
  /** The running lot holding the barn (GET /barns/overview, #22). */
  lotId?: string | null;
  /** An unfinished intake has reserved the barn. */
  intakePending?: boolean;
}

/** The barns a lot can live in: active, not the isolation barn. */
export const lotBarnsOf = <B extends BarnLike>(barns: B[]): B[] =>
  barns.filter((b) => b.status === 'ACTIVE' && b.layout?.purpose !== 'ISOLATION');

/** A barn with cows, a running lot (its own lotId, or lots keyed by barn id) or an intake on the way. */
export const barnTaken = (b: BarnLike, lots: ReadonlyMap<string, unknown> | undefined) =>
  b.occupancy > 0 || !!b.lotId || !!b.intakePending || !!lots?.get(b.id);

/** The empty barns a new lot may go into. */
export const freeLotBarns = <B extends BarnLike>(
  barns: B[],
  lots: ReadonlyMap<string, unknown> | undefined,
): B[] => lotBarnsOf(barns).filter((b) => !barnTaken(b, lots) && b.capacity > 0);

/**
 * Where cows of one lot may be moved (1 chuồng = 1 lô, #22): a barn of their own lot, or an empty barn no lot holds,
 * which then joins their lot. Never another lot's barn, nor the isolation barn (isolating has its own flow), nor the
 * barns the cows stand in. Lots keyed by barn id, as useRunningLots gives them.
 */
export const moveTargetsOf = <B extends BarnLike>(
  barns: B[],
  lots: ReadonlyMap<string, { id?: string }> | undefined,
  lotId: string | null | undefined,
  fromIds: readonly string[],
): { barn: B; empty: boolean }[] =>
  lotBarnsOf(barns)
    .filter((b) => !fromIds.includes(b.id))
    .flatMap((b) => {
      const holder = b.lotId ?? lots?.get(b.id)?.id;
      if (holder) return holder === lotId ? [{ barn: b, empty: false }] : [];
      return b.occupancy === 0 && !b.intakePending ? [{ barn: b, empty: true }] : [];
    })
    // The lot's own barns first, then the empty ones.
    .sort((a, b) => Number(a.empty) - Number(b.empty));
