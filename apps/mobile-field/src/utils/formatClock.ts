const pad = (n: number) => String(n).padStart(2, '0');

/**
 * Formats an ISO timestamp into local `HH:mm` clock text.
 * - Farm-local `LocalDateTime` strings without offset (e.g. "2026-12-01T08:30:00") preserve their wall clock "08:30".
 * - Offset/UTC `Instant` strings (ending in "Z" or "+/-HH:mm") convert to the device's local timezone
 *   instead of slicing raw UTC digits (which would be off by 7h in Vietnam).
 */
export function formatClock(iso?: string | null, fallback = ''): string {
  if (!iso) return fallback;
  const trimmed = iso.trim();
  const hasOffset = /(?:Z|[+-]\d{2}:?\d{2})$/i.test(trimmed);
  if (hasOffset) {
    const parsed = new Date(trimmed);
    if (!Number.isNaN(parsed.getTime())) {
      return `${pad(parsed.getHours())}:${pad(parsed.getMinutes())}`;
    }
  }
  const match = trimmed.match(/T(\d{2}:\d{2})/);
  if (match) return match[1];
  return trimmed.length >= 16 ? trimmed.slice(11, 16) : fallback;
}
