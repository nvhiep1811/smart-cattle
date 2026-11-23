import { getStorageItem, setStorageItem } from '@/lib/auth/token-storage';
import { withTimeout } from '@/lib/timeout';

const KEY = 'smartcattle_onboarded';

/** Splash slides show on the first launch only; afterwards the app opens on sign-in. */
export const hasOnboarded = async () => {
  try {
    return (await withTimeout(getStorageItem(KEY), 4000, null, 'Onboarding flag')) === '1';
  } catch (err) {
    // An unreadable flag only means showing the intro again; never keep the splash up.
    console.warn('Could not read the onboarding flag.', err);
    return false;
  }
};

export const markOnboarded = () => setStorageItem(KEY, '1');
