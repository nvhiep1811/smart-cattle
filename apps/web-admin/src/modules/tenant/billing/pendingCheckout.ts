/**
 * Non-authoritative browser hint remembering which farm/order the owner just opened on pay.payos.vn.
 * Used solely to locate which (farmId, orderId) to query from the backend on returnUrl/cancelUrl;
 * payment status and farm authorization always come exclusively from verified backend API responses.
 */

export const PENDING_CHECKOUT_STORAGE_KEY = 'smartcattle:billing:pending-checkout';
export const PENDING_CHECKOUT_TTL_MS = 2 * 60 * 60 * 1000;

const PAYOS_LINK_ID_RE = /^[A-Za-z0-9_-]{8,128}$/;
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface PendingCheckoutHint {
  farmId: string;
  orderId: string;
  paymentLinkId: string | null;
  farmName: string;
  planName: string;
  savedAt: number;
}

export interface KeyValueStorage {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

const defaultStorage = (): KeyValueStorage | null => {
  try {
    const candidate = (globalThis as { localStorage?: KeyValueStorage }).localStorage;
    return candidate && typeof candidate.getItem === 'function' ? candidate : null;
  } catch {
    return null;
  }
};

/** Extracts PayOS paymentLinkId from a verified https://pay.payos.vn/web/{id} checkout URL. */
export const extractPaymentLinkId = (checkoutUrl?: string | null): string | null => {
  if (!checkoutUrl) return null;
  try {
    const parsed = new URL(checkoutUrl);
    if (parsed.protocol !== 'https:' || parsed.hostname !== 'pay.payos.vn') return null;
    const match = /^\/web\/([^/]+)$/.exec(parsed.pathname);
    if (!match) return null;
    return PAYOS_LINK_ID_RE.test(match[1]) ? match[1] : null;
  } catch {
    return null;
  }
};

/** Reads and strictly validates the optional `?id=` PayOS link identifier from a redirect query string. */
export const parseSafePayOsLinkId = (search: string): string | null => {
  try {
    const raw = new URLSearchParams(search).get('id')?.trim();
    if (!raw || !PAYOS_LINK_ID_RE.test(raw)) return null;
    return raw;
  } catch {
    return null;
  }
};

export const savePendingCheckout = (
  hint: Omit<PendingCheckoutHint, 'savedAt'>,
  storage: KeyValueStorage | null = defaultStorage(),
  now: number = Date.now(),
): void => {
  if (!storage || !UUID_RE.test(hint.farmId) || !UUID_RE.test(hint.orderId)) return;
  const payload: PendingCheckoutHint = {
    farmId: hint.farmId,
    orderId: hint.orderId,
    paymentLinkId:
      hint.paymentLinkId && PAYOS_LINK_ID_RE.test(hint.paymentLinkId) ? hint.paymentLinkId : null,
    farmName: hint.farmName.slice(0, 120),
    planName: hint.planName.slice(0, 120),
    savedAt: now,
  };
  try {
    storage.setItem(PENDING_CHECKOUT_STORAGE_KEY, JSON.stringify(payload));
  } catch {
    // Ignore storage quota / private-mode restrictions; fallback order discovery still works.
  }
};

export const readPendingCheckout = (
  ownedFarmIds: readonly string[],
  urlLinkId?: string | null,
  storage: KeyValueStorage | null = defaultStorage(),
  now: number = Date.now(),
): PendingCheckoutHint | null => {
  if (!storage) return null;
  let raw: string | null;
  try {
    raw = storage.getItem(PENDING_CHECKOUT_STORAGE_KEY);
  } catch {
    return null;
  }
  if (!raw) return null;

  let parsed: Partial<PendingCheckoutHint>;
  try {
    parsed = JSON.parse(raw) as Partial<PendingCheckoutHint>;
  } catch {
    clearPendingCheckout(undefined, storage);
    return null;
  }

  const validShape =
    typeof parsed.farmId === 'string' &&
    UUID_RE.test(parsed.farmId) &&
    typeof parsed.orderId === 'string' &&
    UUID_RE.test(parsed.orderId) &&
    typeof parsed.savedAt === 'number' &&
    Number.isFinite(parsed.savedAt);

  if (!validShape) {
    clearPendingCheckout(undefined, storage);
    return null;
  }

  const age = now - parsed.savedAt!;
  if (age > PENDING_CHECKOUT_TTL_MS || age < -60_000) {
    clearPendingCheckout(undefined, storage);
    return null;
  }

  // Account-switch / BOLA guard: never reuse a hint belonging to a farm this account does not own.
  if (!ownedFarmIds.includes(parsed.farmId!)) {
    clearPendingCheckout(undefined, storage);
    return null;
  }

  const storedLinkId =
    typeof parsed.paymentLinkId === 'string' && PAYOS_LINK_ID_RE.test(parsed.paymentLinkId)
      ? parsed.paymentLinkId
      : null;

  // If PayOS passed an `id` and our stored hint carries a different link id, do not misattribute it.
  if (urlLinkId && storedLinkId && storedLinkId !== urlLinkId) {
    return null;
  }

  return {
    farmId: parsed.farmId!,
    orderId: parsed.orderId!,
    paymentLinkId: storedLinkId,
    farmName: typeof parsed.farmName === 'string' ? parsed.farmName : '',
    planName: typeof parsed.planName === 'string' ? parsed.planName : '',
    savedAt: parsed.savedAt!,
  };
};

export const clearPendingCheckout = (
  orderId?: string,
  storage: KeyValueStorage | null = defaultStorage(),
): void => {
  if (!storage) return;
  try {
    if (orderId) {
      const raw = storage.getItem(PENDING_CHECKOUT_STORAGE_KEY);
      if (!raw) return;
      const parsed = JSON.parse(raw) as Partial<PendingCheckoutHint>;
      if (parsed.orderId !== orderId) return;
    }
    storage.removeItem(PENDING_CHECKOUT_STORAGE_KEY);
  } catch {
    try {
      storage.removeItem(PENDING_CHECKOUT_STORAGE_KEY);
    } catch {
      // ignore
    }
  }
};
