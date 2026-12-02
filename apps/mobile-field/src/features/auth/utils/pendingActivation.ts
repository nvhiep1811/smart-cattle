import type { ActivationPreview } from '@/api/auth.api';
import { kvStorage } from '@/sync';

export type PendingActivation = ActivationPreview & { code: string };

const STORAGE_KEY = 'smartcattle_pending_activation_v1';
/** Keep a short 15-minute TTL so switching apps (e.g. Zalo) on Android does not lose progress, without lingering. */
const TTL_MS = 15 * 60 * 1000;

let pending: PendingActivation | null = null;

export const setPendingActivation = (value: PendingActivation | null) => {
  pending = value;
  if (!value) {
    void Promise.resolve(kvStorage.removeItem(STORAGE_KEY)).catch(() => undefined);
    return;
  }
  const envelope = JSON.stringify({ value, savedAt: Date.now() });
  void Promise.resolve(kvStorage.setItem(STORAGE_KEY, envelope)).catch(() => undefined);
};

export const getPendingActivation = () => pending;

/** Restores an unexpired pending activation after Android background process reclamation. */
export async function restorePendingActivation(): Promise<PendingActivation | null> {
  if (pending) return pending;
  try {
    const raw = await Promise.resolve(kvStorage.getItem(STORAGE_KEY));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as { value?: PendingActivation; savedAt?: number };
    if (!parsed?.value || typeof parsed.savedAt !== 'number') return null;
    if (Date.now() - parsed.savedAt > TTL_MS) {
      await Promise.resolve(kvStorage.removeItem(STORAGE_KEY)).catch(() => undefined);
      return null;
    }
    pending = parsed.value;
    return pending;
  } catch {
    return null;
  }
}
