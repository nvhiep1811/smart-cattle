import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Dimensions,
  Keyboard,
  Platform,
  type KeyboardEvent,
  type LayoutChangeEvent,
  type ViewInstance,
} from 'react-native';
import { computeAnimatedKeyboardPadding } from '@/utils/keyboardOverlap';

/** True while the soft keyboard is visible on native platforms. */
export function useKeyboardOpen(): boolean {
  const [open, setOpen] = useState(false);

  useEffect(() => {
    if (Platform.OS === 'web') return;
    const showEvent = Platform.OS === 'ios' ? 'keyboardWillShow' : 'keyboardDidShow';
    const hideEvent = Platform.OS === 'ios' ? 'keyboardWillHide' : 'keyboardDidHide';
    const s1 = Keyboard.addListener(showEvent, () => setOpen(true));
    const s2 = Keyboard.addListener(hideEvent, () => setOpen(false));
    return () => {
      s1.remove();
      s2.remove();
    };
  }, []);

  return open;
}

/**
 * Measures the exact overlap between the soft keyboard and a container view using absolute
 * container bottom vs unshrunk viewport height.
 * Works consistently across Android (adjustResize, Android 15 edge-to-edge, MIUI, Expo Go, Modals,
 * TabBar unmounting) and iOS (full-screen, tabs, sheets) without double-padding or drift.
 */
export function useKeyboardOverlap(extraOffset = 0) {
  const containerRef = useRef<ViewInstance>(null);
  const restViewportRef = useRef(Dimensions.get('window').height);
  const containerBottomRef = useRef(Dimensions.get('window').height);
  const keyboardHeightRef = useRef(0);
  const [overlap, setOverlap] = useState(0);
  const [keyboardHeight, setKeyboardHeight] = useState(0);

  const recompute = useCallback(
    (kbHeight: number) => {
      if (kbHeight <= 0) {
        setOverlap(0);
        return;
      }
      const next = computeAnimatedKeyboardPadding({
        keyboardHeight: kbHeight,
        containerBottom: containerBottomRef.current,
        restViewportHeight: restViewportRef.current,
        extraOffset,
      });
      setOverlap(next);
    },
    [extraOffset],
  );

  const measurePosition = useCallback(() => {
    containerRef.current?.measureInWindow((_x, y, _w, h) => {
      if (h <= 0) return;
      const bottom = Math.round(y + h);
      containerBottomRef.current = bottom;
      if (keyboardHeightRef.current <= 0) {
        const winH = Math.round(Dimensions.get('window').height);
        restViewportRef.current = Math.max(winH, bottom);
      } else {
        recompute(keyboardHeightRef.current);
      }
    });
  }, [recompute]);

  const onLayout = useCallback(
    (e: LayoutChangeEvent) => {
      if (e.nativeEvent.layout.height <= 0) return;
      measurePosition();
    },
    [measurePosition],
  );

  useEffect(() => {
    if (Platform.OS === 'web') return;
    const showEvent = Platform.OS === 'ios' ? 'keyboardWillShow' : 'keyboardDidShow';
    const hideEvent = Platform.OS === 'ios' ? 'keyboardWillHide' : 'keyboardDidHide';

    const onShow = (e: KeyboardEvent) => {
      const h = Math.round(e.endCoordinates?.height ?? 0);
      keyboardHeightRef.current = h;
      setKeyboardHeight(h);
      measurePosition();
      recompute(h);
    };

    const onHide = () => {
      keyboardHeightRef.current = 0;
      setKeyboardHeight(0);
      setOverlap(0);
      requestAnimationFrame(measurePosition);
    };

    const s1 = Keyboard.addListener(showEvent, onShow);
    const s2 = Keyboard.addListener(hideEvent, onHide);
    return () => {
      s1.remove();
      s2.remove();
    };
  }, [measurePosition, recompute]);

  return {
    containerRef,
    onLayout,
    overlap,
    keyboardHeight,
    keyboardOpen: keyboardHeight > 0,
  };
}
