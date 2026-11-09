// Chấm điểm khi báo (design: luồng làm việc, mục 10, lớp 1), the same rules as the server's HealthSigns: a contagious
// or urgent sign, 40 °C or more, or 3 points pulls the cow out now; 2 points or 39.5–39.9 °C (1 point) is watched; the
// rest is noted. The app shows it before sending; the server triages again on receipt.

export interface SignLike {
  code: string;
  points: number;
  contagious: boolean;
  urgent: boolean;
}

export type TriageLevel = 'PULL' | 'WATCH' | 'NOTE';

export function triage(
  signs: readonly SignLike[],
  picked: readonly string[],
  temperature: number | null,
): { level: TriageLevel; contagious: boolean; points: number } {
  let points = 0;
  let contagious = false;
  let urgent = false;
  for (const code of picked) {
    const s = signs.find((x) => x.code === code);
    if (!s) continue;
    points += s.points;
    contagious ||= s.contagious;
    urgent ||= s.urgent;
  }
  const high = temperature != null && temperature >= 40;
  const fever = temperature != null && temperature >= 39.5 && !high;
  if (fever) points += 1;
  const level: TriageLevel =
    urgent || high || points >= 3 ? 'PULL' : points >= 2 || fever ? 'WATCH' : 'NOTE';
  return { level, contagious, points };
}

/**
 * A temperature check, not a report: nothing picked, nothing noted, no fever. The server keeps it as a reading (it
 * opens no case and does not reopen a recovered one); the screen says so and saves it as such.
 */
export function isCheck(
  signs: readonly SignLike[],
  picked: readonly string[],
  note: string,
  temperature: number | null,
): boolean {
  return (
    temperature != null &&
    picked.length === 0 &&
    note.trim() === '' &&
    triage(signs, picked, temperature).level === 'NOTE'
  );
}
