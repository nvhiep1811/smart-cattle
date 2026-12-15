// Unsent form drafts kept in this browser only (a per-viewer convenience, never the record): one per form, user and
// farm, dropped once it is old, when the form is sent or discarded, and all of them at sign-out. Storage can be off or
// full (private window, blocked site data): every access is guarded and a missing draft is simply a fresh form.

const PREFIX = 'sc_draft:';
const MAX_AGE_MS = 24 * 60 * 60 * 1000;

interface Stored<T> {
  v: number;
  savedAt: number;
  fields: T;
}

const keyOf = (form: string, user: string, farm: string) => `${PREFIX}${form}:${user}:${farm}`;

/**
 * The draft and when it was saved, if one is there, of this shape version and younger than a day; anything else is
 * removed. The form still checks the fields it reads (a draft is only ever written by this browser, but kept by it too).
 */
export const readDraft = <T>(
  form: string,
  version: number,
  user: string,
  farm: string,
): { fields: T; savedAt: number } | null => {
  try {
    const raw = localStorage.getItem(keyOf(form, user, farm));
    if (!raw) return null;
    const stored = JSON.parse(raw) as Stored<T>;
    if (
      stored?.v !== version ||
      typeof stored.savedAt !== 'number' ||
      Date.now() - stored.savedAt > MAX_AGE_MS ||
      typeof stored.fields !== 'object' ||
      stored.fields === null
    ) {
      localStorage.removeItem(keyOf(form, user, farm));
      return null;
    }
    return { fields: stored.fields, savedAt: stored.savedAt };
  } catch {
    return null;
  }
};

export const writeDraft = <T>(
  form: string,
  version: number,
  user: string,
  farm: string,
  fields: T,
) => {
  try {
    const stored: Stored<T> = { v: version, savedAt: Date.now(), fields };
    localStorage.setItem(keyOf(form, user, farm), JSON.stringify(stored));
  } catch {
    // No storage: the form still works, it just is not kept.
  }
};

export const clearDraft = (form: string, user: string, farm: string) => {
  try {
    localStorage.removeItem(keyOf(form, user, farm));
  } catch {
    // Nothing kept to clear.
  }
};

/** Clear a single scope at sign-out, or every draft if the scope is omitted. */
export const clearAllDrafts = (scope?: string) => {
  try {
    for (let i = localStorage.length - 1; i >= 0; i--) {
      const key = localStorage.key(i);
      if (key?.startsWith(PREFIX) && (scope === undefined || key.endsWith(`:${scope}`))) {
        localStorage.removeItem(key);
      }
    }
  } catch {
    // Nothing kept to clear.
  }
};
