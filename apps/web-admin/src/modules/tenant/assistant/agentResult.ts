export function scopedHerd(data: unknown) {
  if (
    !data ||
    typeof data !== 'object' ||
    'activeCattleCount' in data ||
    'totalCattleCount' in data
  )
    return null;
  const barns = 'byBarn' in data && Array.isArray(data.byBarn) ? data.byBarn : [];
  const lots =
    'byProductionBatch' in data && Array.isArray(data.byProductionBatch)
      ? data.byProductionBatch
      : [];
  if (barns.length + lots.length !== 1) return null;
  const row: unknown = barns[0] ?? lots[0];
  if (
    !row ||
    typeof row !== 'object' ||
    !('id' in row) ||
    typeof row.id !== 'string' ||
    !('name' in row) ||
    typeof row.name !== 'string' ||
    !('cattleCount' in row) ||
    typeof row.cattleCount !== 'number' ||
    !Number.isSafeInteger(row.cattleCount) ||
    row.cattleCount < 0
  )
    return null;
  return { barn: barns.length === 1, id: row.id, name: row.name, count: row.cattleCount };
}

export function adviceUnavailable(data: unknown) {
  return (
    !!data && typeof data === 'object' && 'generation' in data && data.generation === 'FALLBACK'
  );
}

export async function turnReference(key: string) {
  if (!globalThis.crypto?.subtle) return '';
  const hash = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(key));
  return Array.from(new Uint8Array(hash, 0, 6), (byte) => byte.toString(16).padStart(2, '0')).join(
    '',
  );
}
