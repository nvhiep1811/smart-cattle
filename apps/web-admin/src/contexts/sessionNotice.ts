const SWITCHED_KEY = 'sc_session_switched';

/** Marks that this tab reloaded because another tab switched to a different account. */
export const markSessionSwitched = () => {
  try {
    sessionStorage.setItem(SWITCHED_KEY, '1');
  } catch {
    // Private mode / blocked storage: skip one-time notice.
  }
};

/** Pure read (StrictMode-safe): true when this tab reloaded due to an account switch in another tab. */
export const hasSessionSwitched = (): boolean => {
  try {
    return sessionStorage.getItem(SWITCHED_KEY) === '1';
  } catch {
    return false;
  }
};

/** Clears the one-time cross-tab account-switch flag once the notice effect runs. */
export const clearSessionSwitched = () => {
  try {
    sessionStorage.removeItem(SWITCHED_KEY);
  } catch {
    // Ignore storage restrictions.
  }
};
