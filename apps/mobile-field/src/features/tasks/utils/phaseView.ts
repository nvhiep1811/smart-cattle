import {
  lateText,
  rollForward,
  serverNow,
  TASK_PHASE,
  type PhaseItem,
} from '@smartcattle/task-core';

/**
 * A task card's status word and lateness line from the server's phase (spec 2026-11-29-trang-thai-viec): moved on by
 * the clock while offline (upcoming → not started → late), the phone's clock set right by `offset`. Null when the
 * server has not answered for the task yet; the card then falls back to its own reading.
 */
export function phaseView(item: PhaseItem | undefined, offset: number, nowAt: number) {
  if (!item) return null;
  const now = rollForward(item, serverNow(offset, nowAt));
  return {
    label: TASK_PHASE[now.phase].label.toLocaleUpperCase('vi'),
    late: lateText(now.lateness)?.text ?? null,
  };
}
