/**
 * Work of a day before still the worker's to do: not done, not called off, not handed in and waiting. A task of a
 * lot's or a case's plan day (planDate) is not: a missed feeding or dose is the owner's to give up, not made up.
 */
export function isCarried(
  task: { status: string },
  review: 'SUBMITTED' | 'RETURNED' | undefined,
  planDate?: string | null,
): boolean {
  return (
    (task.status === 'PLANNED' || task.status === 'IN_PROGRESS') &&
    review !== 'SUBMITTED' &&
    !planDate
  );
}

/**
 * The days (yyyy-mm-dd) whose own work is still open. Late work stays on its day, marked on the week strip, and is
 * not pulled into today: the owner moves it to another day (Dời giờ) when it is still to be done.
 */
export function lateDays(
  tasks: readonly { id: string; status: string; scheduledAt: string }[],
  reviewOf: ReadonlyMap<string, 'SUBMITTED' | 'RETURNED'>,
  planOf: ReadonlyMap<string, string | null | undefined>,
): Set<string> {
  return new Set(
    tasks
      .filter((t) => isCarried(t, reviewOf.get(t.id), planOf.get(t.id)))
      .map((t) => t.scheduledAt.slice(0, 10)),
  );
}
