import { i18n, translate } from '@smartcattle/i18n';
import { shortDate } from '../../../i18n/fieldDate.ts';
import type { CowState } from '../../../api/health.api';

/** What a cow's card says about its health, in one short line with a tone; null for a healthy cow. */
export function stateLabel(
  s: CowState | undefined,
  today: string,
): { text: string; tone: 'red' | 'amber' | 'blue' } | null {
  if (!s) return null;
  const where = s.isolated
    ? i18n.locale === 'en'
      ? ` · isolated`
      : ' · cách ly'
    : s.separatedInPlace
      ? i18n.locale === 'en'
        ? ` · separated in place`
        : ' · tách tại chỗ'
      : '';
  switch (s.status) {
    case 'SUSPECTED':
      return {
        text: i18n.locale === 'en' ? `Suspected illness${where}` : `Nghi bệnh${where}`,
        tone: 'red',
      };
    // The owner handles a case in one step now, watching or treating alike.
    case 'MONITORING':
    case 'TREATING':
      return {
        text: i18n.locale === 'en' ? `In progress${where}` : `Đang xử lý${where}`,
        tone: 'amber',
      };
    case 'REVIEW':
      return {
        text: i18n.locale === 'en' ? `Awaiting review${where}` : `Chờ đánh giá${where}`,
        tone: 'amber',
      };
    default: {
      const held = s.withdrawalUntil && s.withdrawalUntil >= today ? s.withdrawalUntil : null;
      const until = held ? shortDate(held.slice(8, 10), held.slice(5, 7)) : '';
      // Closed but still in isolation: it waits to be walked back.
      if (s.isolated) {
        const ended =
          s.outcome === 'RECOVERED'
            ? translate(/*i18n*/ { id: 'field.states.recovered', message: 'Khỏi' })
            : s.outcome === 'NOT_SICK'
              ? translate(/*i18n*/ { id: 'field.states.healthy', message: 'Không bệnh' })
              : translate(/*i18n*/ { id: 'field.states.closed', message: 'Đã đóng ca' });
        return {
          text:
            i18n.locale === 'en'
              ? `${ended} · awaiting return to ${s.homeBarnName ?? 'barn'}${held ? ` · withdrawal until ${until}` : ''}`
              : `${ended} · chờ về ${s.homeBarnName ?? 'chuồng'}${held ? ` · ngưng thuốc đến ${until}` : ''}`,
          tone: 'blue',
        };
      }
      return held
        ? {
            text: i18n.locale === 'en' ? `Withdrawal until ${until}` : `Ngưng thuốc đến ${until}`,
            tone: 'blue',
          }
        : null;
    }
  }
}

/** Each cow's state: its open case first (the server lists them first), not an old one still keeping it from sale. */
export function statesByCow(rows: readonly CowState[]): Map<string, CowState> {
  const map = new Map<string, CowState>();
  for (const s of rows) if (!map.has(s.cattleId)) map.set(s.cattleId, s);
  return map;
}
