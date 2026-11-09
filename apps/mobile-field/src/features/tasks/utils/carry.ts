const WEEKDAY = ['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7'];

/** "Tồn từ hôm qua 19:20" or "Tồn từ T3 03/11 07:00" for work due on a day before `today` (yyyy-mm-dd). */
export function carryLabel(scheduledAt: string, today: string): string {
  const day = scheduledAt.slice(0, 10);
  const yesterday = new Date(Date.parse(`${today}T00:00:00Z`) - 86_400_000)
    .toISOString()
    .slice(0, 10);
  const time = scheduledAt.slice(11, 16);
  if (day === yesterday) return `Tồn từ hôm qua ${time}`;
  const weekday = WEEKDAY[new Date(`${day}T00:00:00Z`).getUTCDay()];
  return `Tồn từ ${weekday} ${day.slice(8, 10)}/${day.slice(5, 7)} ${time}`;
}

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
