import { useCallback, useEffect, useRef, type ReactNode } from 'react';
import {
  Dimensions,
  Keyboard,
  Platform,
  View,
  type LayoutChangeEvent,
  type StyleProp,
  type ViewInstance,
  type ViewProps,
  type ViewStyle,
} from 'react-native';
import Animated, {
  useAnimatedKeyboard,
  useAnimatedStyle,
  useSharedValue,
} from 'react-native-reanimated';
import { computeAnimatedKeyboardPadding } from '@/utils/keyboardOverlap';

export type KeyboardAwareViewProps = ViewProps & {
  children: ReactNode;
  /** Extra padding (dp) above the keyboard when visible. */
  extraOffset?: number;
  /** Disable keyboard avoidance temporarily (e.g. when a child modal owns the keyboard). */
  enabled?: boolean;
  style?: StyleProp<ViewStyle>;
};

/**
 * 60–120fps UI-thread keyboard container powered by Reanimated `useAnimatedKeyboard`.
 * Tracks the Android/iOS soft keyboard frame-by-frame via native WindowInsetsAnimationCompat
 * (zero 250ms delay, zero abrupt jumps) while measuring true container-bottom vs rest-viewport
 * so `adjustResize`, Android 15 Edge-to-Edge, translucent Modals, and Tabs never double-pad.
 */
function NativeKeyboardAwareView({
  children,
  extraOffset = 0,
  enabled = true,
  style,
  onLayout: callerOnLayout,
  ...rest
}: KeyboardAwareViewProps) {
  const containerRef = useRef<ViewInstance>(null);
  const keyboard = useAnimatedKeyboard({
    isStatusBarTranslucentAndroid: true,
    isNavigationBarTranslucentAndroid: true,
  });

  const initialHeight = Math.round(Dimensions.get('window').height);
  const restViewportSV = useSharedValue(initialHeight);
  const containerBottomSV = useSharedValue(initialHeight);
  const enabledSV = useSharedValue(enabled);
  const extraOffsetSV = useSharedValue(extraOffset);

  useEffect(() => {
    enabledSV.value = enabled;
  }, [enabled, enabledSV]);

  useEffect(() => {
    extraOffsetSV.value = extraOffset;
  }, [extraOffset, extraOffsetSV]);

  const measurePosition = useCallback(() => {
    containerRef.current?.measureInWindow((_x, y, _w, h) => {
      if (h <= 0) return;
      const bottom = Math.round(y + h);
      containerBottomSV.value = bottom;
      if (keyboard.height.value <= 0) {
        const winH = Math.round(Dimensions.get('window').height);
        restViewportSV.value = Math.max(winH, bottom);
      }
    });
  }, [containerBottomSV, keyboard.height, restViewportSV]);

  useEffect(() => {
    // Re-measure after keyboard settles or hides so any Android adjustResize / TabBar layout shift is reflected.
    const showEvent = Platform.OS === 'ios' ? 'keyboardWillShow' : 'keyboardDidShow';
    const hideEvent = Platform.OS === 'ios' ? 'keyboardWillHide' : 'keyboardDidHide';
    const s1 = Keyboard.addListener(showEvent, () => requestAnimationFrame(measurePosition));
    const s2 = Keyboard.addListener(hideEvent, () => requestAnimationFrame(measurePosition));
    return () => {
      s1.remove();
      s2.remove();
    };
  }, [measurePosition]);

  const animatedStyle = useAnimatedStyle(() => {
    if (!enabledSV.value) return { paddingBottom: 0 };
    const pad = computeAnimatedKeyboardPadding({
      keyboardHeight: keyboard.height.value,
      containerBottom: containerBottomSV.value,
      restViewportHeight: restViewportSV.value,
      extraOffset: extraOffsetSV.value,
    });
    return { paddingBottom: pad };
  });

  const handleLayout = (e: LayoutChangeEvent) => {
    if (e.nativeEvent.layout.height > 0) measurePosition();
    callerOnLayout?.(e);
  };

  return (
    <Animated.View
      ref={containerRef}
      onLayout={handleLayout}
      style={[style, animatedStyle]}
      {...rest}
    >
      {children}
    </Animated.View>
  );
}

export function KeyboardAwareView(props: KeyboardAwareViewProps) {
  if (Platform.OS === 'web') {
    const { children, style, extraOffset: _e, enabled: _en, ...rest } = props;
    return (
      <View style={style} {...rest}>
        {children}
      </View>
    );
  }
  return <NativeKeyboardAwareView {...props} />;
}
