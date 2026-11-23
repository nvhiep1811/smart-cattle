// How late a work is, the way both screens say it (design: Luồng làm việc được giao, mục 06): "Trễ 15 phút" when it
// is not started past its time, "Quá hạn 40 phút" when it is not done past its end. Times are the farm's local time.

export type Lateness = { kind: 'start' | 'due'; text: string } | null;

/** 40 → "40 phút", 90 → "1 giờ 30", 120 → "2 giờ", two days and more → "2 ngày". */
function span(minutes: number) {
  if (minutes < 60) return `${minutes} phút`;
  if (minutes < 24 * 60) {
    const h = Math.floor(minutes / 60);
    const m = minutes % 60;
    return m ? `${h} giờ ${String(m).padStart(2, '0')}` : `${h} giờ`;
  }
  return `${Math.floor(minutes / (24 * 60))} ngày`;
}

export function lateness(
  task: { status: string; scheduledAt: string; dueAt?: string | null },
  nowAt: number,
): Lateness {
  if (task.status !== 'PLANNED' && task.status !== 'IN_PROGRESS') return null;
  const past = (at: string) => Math.floor((nowAt - new Date(at).getTime()) / 60_000);
  if (task.dueAt && past(task.dueAt) > 0)
    return { kind: 'due', text: `Quá hạn ${span(past(task.dueAt))}` };
  if (task.status === 'PLANNED' && past(task.scheduledAt) > 0)
    return { kind: 'start', text: `Trễ ${span(past(task.scheduledAt))}` };
  return null;
}
