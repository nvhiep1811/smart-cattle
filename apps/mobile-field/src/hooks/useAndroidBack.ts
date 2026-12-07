import { useEffect } from 'react';
import { BackHandler, Platform } from 'react-native';

/**
 * Intercepts Android hardware/gesture Back presses while `enabled` is true.
 * Return `true` from `onBack` to indicate the press was handled (preventing default exit).
 */
export function useAndroidBack(onBack: () => boolean, enabled = true) {
  useEffect(() => {
    if (Platform.OS !== 'android' || !enabled) return;
    const sub = BackHandler.addEventListener('hardwareBackPress', onBack);
    return () => sub.remove();
  }, [onBack, enabled]);
}
