import { useCallback, useEffect, useRef } from 'react';
import {
  Dimensions,
  Keyboard,
  Platform,
  TextInput,
  type KeyboardEvent,
  type NativeScrollEvent,
  type NativeSyntheticEvent,
  type ScrollViewInstance,
} from 'react-native';
import { computeScrollIntoViewDelta } from '@/utils/keyboardOverlap';

/**
 * Focus-aware keyboard scroller for form ScrollViews on Android & iOS.
 * - Scrolls smoothly when the keyboard opens AND when focus moves to a lower TextInput while
 *   the keyboard is already open (`scrollToFocused`).
 * - Captures unshrunk viewport height while the keyboard is closed so Android `adjustResize`
 *   and translucent status-bar coordinates never drift.
 */
export function useKeyboardScroll(defaultClearance = 32) {
  const scrollRef = useRef<ScrollViewInstance>(null);
  const offsetYRef = useRef(0);
  const keyboardHeightRef = useRef(0);
  const restViewportRef = useRef(Math.round(Dimensions.get('window').height));
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  const onScroll = useCallback((e: NativeSyntheticEvent<NativeScrollEvent>) => {
    offsetYRef.current = e.nativeEvent.contentOffset.y;
  }, []);

  const scrollToFocused = useCallback(
    (clearance = defaultClearance, delayMs = Platform.OS === 'ios' ? 90 : 100) => {
      if (Platform.OS === 'web') return;
      if (keyboardHeightRef.current <= 0) return;
      if (timerRef.current) clearTimeout(timerRef.current);

      timerRef.current = setTimeout(() => {
        const kbHeight = keyboardHeightRef.current;
        if (kbHeight <= 0) return;
        const focused = TextInput.State?.currentlyFocusedInput?.() as
          | { measureInWindow?: (cb: (x: number, y: number, w: number, h: number) => void) => void }
          | null
          | undefined;
        if (!focused?.measureInWindow) return;

        focused.measureInWindow((_x, y, _w, h) => {
          const delta = computeScrollIntoViewDelta({
            inputBottom: y + h,
            viewportHeight: restViewportRef.current,
            keyboardHeight: kbHeight,
            clearance,
          });
          if (delta > 0) {
            scrollRef.current?.scrollTo({
              y: Math.max(0, offsetYRef.current + delta),
              animated: true,
            });
          }
        });
      }, delayMs);
    },
    [defaultClearance],
  );

  useEffect(() => {
    if (Platform.OS === 'web') return;
    const showEvent = Platform.OS === 'ios' ? 'keyboardWillShow' : 'keyboardDidShow';
    const hideEvent = Platform.OS === 'ios' ? 'keyboardWillHide' : 'keyboardDidHide';

    const s1 = Keyboard.addListener(showEvent, (e: KeyboardEvent) => {
      const h = Math.round(e.endCoordinates?.height ?? 0);
      if (keyboardHeightRef.current <= 0) {
        const winH = Math.round(Dimensions.get('window').height);
        const screenY = Math.round(e.endCoordinates?.screenY ?? 0);
        // Use the larger of window height and (screenY + kbHeight) so translucent Android bars align cleanly.
        restViewportRef.current = Math.max(winH, screenY > 0 ? screenY + h : winH);
      }
      keyboardHeightRef.current = h;
      scrollToFocused(defaultClearance);
    });

    const s2 = Keyboard.addListener(hideEvent, () => {
      keyboardHeightRef.current = 0;
      if (timerRef.current) clearTimeout(timerRef.current);
      restViewportRef.current = Math.round(Dimensions.get('window').height);
    });

    return () => {
      s1.remove();
      s2.remove();
      if (timerRef.current) clearTimeout(timerRef.current);
    };
  }, [defaultClearance, scrollToFocused]);

  return { scrollRef, onScroll, scrollToFocused };
}
