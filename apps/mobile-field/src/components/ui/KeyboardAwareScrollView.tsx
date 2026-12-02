import { Platform, ScrollView, type ScrollViewProps } from 'react-native';
import { useKeyboardScroll } from '@/hooks/useKeyboardScroll';

export type KeyboardAwareScrollViewProps = ScrollViewProps & {
  /** Breathing room (dp) kept between the focused TextInput bottom and the top of the soft keyboard. */
  clearance?: number;
};

/**
 * Drop-in ScrollView for form screens on Android & iOS:
 * - Automatically scrolls the focused TextInput clear of the keyboard when the keyboard opens
 *   AND when the user taps a lower TextInput while the keyboard is already visible.
 * - Sets sensible cross-platform defaults (`keyboardShouldPersistTaps="handled"`, drag dismiss).
 */
export function KeyboardAwareScrollView({
  clearance = 32,
  keyboardShouldPersistTaps = 'handled',
  keyboardDismissMode = Platform.OS === 'ios' ? 'interactive' : 'on-drag',
  scrollEventThrottle = 16,
  onScroll: callerOnScroll,
  onTouchEnd: callerOnTouchEnd,
  ...rest
}: KeyboardAwareScrollViewProps) {
  const { scrollRef, onScroll, scrollToFocused } = useKeyboardScroll(clearance);

  return (
    <ScrollView
      ref={scrollRef}
      keyboardShouldPersistTaps={keyboardShouldPersistTaps}
      keyboardDismissMode={keyboardDismissMode}
      scrollEventThrottle={scrollEventThrottle}
      onScroll={(e) => {
        onScroll(e);
        callerOnScroll?.(e);
      }}
      onTouchEnd={(e) => {
        // When tapping another TextInput while the keyboard is already open, ensure it scrolls into view.
        scrollToFocused(clearance, 120);
        callerOnTouchEnd?.(e);
      }}
      {...rest}
    />
  );
}
