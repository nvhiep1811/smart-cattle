import { useLingui } from '@lingui/react/macro';
import { useEffect, type ReactNode } from 'react';
import { Keyboard, Modal, Platform, Pressable, ScrollView, Text, View } from 'react-native';
import { Gesture, GestureDetector, GestureHandlerRootView } from 'react-native-gesture-handler';
import Animated, {
  useAnimatedStyle,
  useSharedValue,
  withSpring,
  withTiming,
} from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useKeyboardOverlap } from '@/hooks/useKeyboardOverlap';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { computeSheetBounds } from '@/utils/keyboardOverlap';
import { KeyboardAwareView } from './KeyboardAwareView';

type Props = {
  open: boolean;
  onClose: () => void;
  title: string;
  /** One muted line under the title. */
  description?: string;
  children: ReactNode;
};

/**
 * Bottom sheet over a dimmed screen (rate a ticket, give a reason…): grab handle, title, content.
 * Tapping the scrim, dragging the handle downward, or pressing Android Back with the IME hidden closes it;
 * `KeyboardAwareView` lifts it at 60–120fps while `computeSheetBounds` prevents clipping behind Status Bar.
 */
export function Sheet({ open, onClose, title, description, children }: Props) {
  const { t } = useLingui();
  const { u, height } = useDesign();
  const insets = useSafeAreaInsets();
  const { containerRef, onLayout, overlap } = useKeyboardOverlap();
  const { scrollRef, onScroll, scrollToFocused } = useKeyboardScroll(28);
  const dragY = useSharedValue(0);

  useEffect(() => {
    if (open) dragY.set(0);
  }, [open, dragY]);

  const pan = Gesture.Pan()
    .runOnJS(true)
    .onUpdate((e) => {
      dragY.set(Math.max(0, e.translationY));
    })
    .onEnd((e) => {
      if (e.translationY > 85 || e.velocityY > 550) {
        dragY.set(withTiming(360, { duration: 160 }));
        onClose();
      } else {
        dragY.set(withSpring(0, { damping: 20, stiffness: 280 }));
      }
    });

  const sheetAnim = useAnimatedStyle(() => ({
    transform: [{ translateY: dragY.value }],
  }));

  const safeMaxHeight = Math.min(
    Math.round(height * 0.88),
    computeSheetBounds({
      screenHeight: height,
      containerHeight: height,
      keyboardOverlap: overlap,
      safeTop: insets.top,
      topGap: 12,
    }).full,
  );

  return (
    <Modal
      visible={open}
      transparent
      animationType="slide"
      onRequestClose={() => {
        // Android's native Modal can receive Back before the IME consumes it.
        if (Platform.OS === 'android' && Keyboard.isVisible()) {
          Keyboard.dismiss();
          return;
        }
        onClose();
      }}
      statusBarTranslucent
      navigationBarTranslucent
    >
      <GestureHandlerRootView style={{ flex: 1 }}>
        <View ref={containerRef} onLayout={onLayout} style={{ flex: 1 }}>
          <KeyboardAwareView
            style={{ flex: 1, justifyContent: 'flex-end', backgroundColor: colors.scrim }}
          >
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t`Đóng`}
              onPress={onClose}
              style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0 }}
            />
            <Animated.View
              accessibilityViewIsModal
              onStartShouldSetResponder={() => true}
              style={[
                {
                  maxHeight: safeMaxHeight,
                  borderTopLeftRadius: u(24),
                  borderTopRightRadius: u(24),
                  backgroundColor: colors.surface,
                  paddingHorizontal: u(20),
                  paddingTop: u(10),
                  paddingBottom: Math.max(insets.bottom, 16) + u(8),
                  gap: u(14),
                },
                sheetAnim,
              ]}
            >
              <GestureDetector gesture={pan}>
                <View style={{ gap: u(12) }}>
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={t`Đóng`}
                    hitSlop={10}
                    onPress={onClose}
                    style={{ alignSelf: 'center', paddingVertical: u(4) }}
                  >
                    <View
                      style={{
                        width: u(40),
                        height: u(5),
                        borderRadius: 99,
                        backgroundColor: colors.lineStrong,
                      }}
                    />
                  </Pressable>
                  <View style={{ gap: u(4) }}>
                    <Text
                      accessibilityRole="header"
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={[iosText(u, 'title3'), { color: colors.ink }]}
                    >
                      {title}
                    </Text>
                    {description ? (
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        style={[iosText(u, 'subheadline'), { color: colors.inkMuted }]}
                      >
                        {description}
                      </Text>
                    ) : null}
                  </View>
                </View>
              </GestureDetector>
              <ScrollView
                ref={scrollRef}
                bounces={false}
                keyboardShouldPersistTaps="handled"
                keyboardDismissMode={Platform.OS === 'ios' ? 'interactive' : 'on-drag'}
                showsVerticalScrollIndicator={false}
                scrollEventThrottle={16}
                onScroll={onScroll}
                onTouchEnd={() => scrollToFocused(28, 120)}
              >
                {children}
              </ScrollView>
            </Animated.View>
          </KeyboardAwareView>
        </View>
      </GestureHandlerRootView>
    </Modal>
  );
}
