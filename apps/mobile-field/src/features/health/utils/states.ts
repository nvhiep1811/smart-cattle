import type { CowState } from '../../../api/health.api';

/** What a cow's card says about its health, in one short line with a tone; null for a healthy cow. */
export function stateLabel(
  s: CowState | undefined,
  today: string,
): { text: string; tone: 'red' | 'amber' | 'blue' } | null {
  if (!s) return null;
  const where = s.isolated ? ' · cách ly' : s.separatedInPlace ? ' · tách tại chỗ' : '';
  switch (s.status) {
    case 'SUSPECTED':
      return { text: `Nghi bệnh${where}`, tone: 'red' };
    // The owner handles a case in one step now, watching or treating alike.
    case 'MONITORING':
    case 'TREATING':
      return { text: `Đang xử lý${where}`, tone: 'amber' };
    case 'REVIEW':
      return { text: `Chờ đánh giá${where}`, tone: 'amber' };
    default: {
      const held = s.withdrawalUntil && s.withdrawalUntil >= today ? s.withdrawalUntil : null;
      const until = held ? `${held.slice(8, 10)}/${held.slice(5, 7)}` : '';
      // Closed but still in isolation: it waits to be walked back.
      if (s.isolated) {
        const ended =
          s.outcome === 'RECOVERED'
            ? 'Khỏi'
            : s.outcome === 'NOT_SICK'
              ? 'Không bệnh'
              : 'Đã đóng ca';
        return {
          text: `${ended} · chờ về ${s.homeBarnName ?? 'chuồng'}${held ? ` · ngưng thuốc đến ${until}` : ''}`,
          tone: 'blue',
        };
      }
      return held ? { text: `Ngưng thuốc đến ${until}`, tone: 'blue' } : null;
    }
  }
}

/** Each cow's state: its open case first (the server lists them first), not an old one still keeping it from sale. */
export function statesByCow(rows: readonly CowState[]): Map<string, CowState> {
  const map = new Map<string, CowState>();
  for (const s of rows) if (!map.has(s.cattleId)) map.set(s.cattleId, s);
  return map;
}
