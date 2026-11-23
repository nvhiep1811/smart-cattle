// Tình trạng of a cow, as the worker gives it: not assessed, Khoẻ, or the signs it shows — never Khoẻ and a sign at once.
// Ticking a sign takes Khoẻ off; while a sign is ticked Khoẻ cannot be pressed (take the signs off first). The server
// holds the same rule (V196): it is sent healthy true for Khoẻ, nothing otherwise, and tells "not healthy" from the signs.

export interface Condition {
  well: boolean;
  /** Codes of the farm's signs (GET /health-signs). */
  signs: string[];
  /** Signs typed that the farm's list lacks. */
  extra: string[];
}

export const UNASSESSED: Condition = { well: false, signs: [], extra: [] };

const hasSigns = (c: Condition) => c.signs.length > 0 || c.extra.length > 0;

/** Khoẻ can be pressed only while no sign is ticked. */
export const canTickWell = (c: Condition) => !hasSigns(c);

/** Ticks Khoẻ or takes it off; while a sign is ticked it changes nothing. */
export const toggleWell = (c: Condition): Condition =>
  hasSigns(c) ? c : { well: !c.well, signs: [], extra: [] };

/** Ticks one of the farm's signs or takes it off; a sign takes Khoẻ off. */
export const toggleSign = (c: Condition, code: string): Condition => ({
  well: false,
  signs: c.signs.includes(code) ? c.signs.filter((s) => s !== code) : [...c.signs, code],
  extra: c.extra,
});

/** Adds a typed sign (trimmed, once whatever its case, at most max of them); a sign takes Khoẻ off. */
export function addExtra(c: Condition, label: string, max: number): Condition {
  const text = label.trim();
  const known = c.extra.some((e) => e.toLocaleLowerCase('vi') === text.toLocaleLowerCase('vi'));
  if (!text || known || c.extra.length >= max) return c;
  return { well: false, signs: c.signs, extra: [...c.extra, text] };
}

export const removeExtra = (c: Condition, label: string): Condition => ({
  ...c,
  extra: c.extra.filter((e) => e !== label),
});

/**
 * Khoẻ taken off once the server sees a sign of illness in the readings (fever or warm, a skin the AI suspects, weight
 * lost): those are the cow's condition then, and Khoẻ cannot be pressed (V198).
 */
export const settle = (c: Condition, flagged: boolean): Condition =>
  flagged && c.well ? { ...c, well: false } : c;

/** What the server is sent: true for Khoẻ, else nothing. */
export const conditionHealthy = (c: Condition): true | null =>
  c.well && !hasSigns(c) ? true : null;
