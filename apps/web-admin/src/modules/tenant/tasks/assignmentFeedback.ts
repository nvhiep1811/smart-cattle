type Progress = { done: number; of: number } | null;
type Board = { farmId: string | null; date: string };
type Feedback = {
  scope: Board;
  errors: Record<string, string>;
  pending: Set<string>;
  bulk: Progress;
};
type Change = { key: string; busy: boolean } | { key: string; error: string } | { bulk: Progress };

export function createFeedback(farmId: string | null, date: string): Feedback {
  return { scope: { farmId, date }, errors: {}, pending: new Set(), bulk: null };
}

// Each visit has its own identity, even if the user switches A → B → A before a request settles.
export const forBoard =
  (scope: Board, change: Change) =>
  (current: Feedback): Feedback => {
    if (current.scope !== scope) return current;
    if ('bulk' in change) return { ...current, bulk: change.bulk };
    if ('error' in change)
      return { ...current, errors: { ...current.errors, [change.key]: change.error } };
    const pending = new Set(current.pending);
    if (change.busy) pending.add(change.key);
    else pending.delete(change.key);
    return { ...current, pending };
  };

export async function handOutBatch<T>(
  rows: readonly T[],
  assign: (row: T) => Promise<void>,
  active: () => boolean,
  report: (progress: Progress) => void,
) {
  const of = rows.length;
  report({ done: 0, of });
  try {
    for (const [index, row] of rows.entries()) {
      if (!active()) break;
      await assign(row);
      report({ done: index + 1, of });
    }
  } finally {
    report(null);
  }
}
