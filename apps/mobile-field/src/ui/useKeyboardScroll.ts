import { useEffect, useRef, type ComponentRef } from 'react';
import { Keyboard, Platform, type ScrollView } from 'react-native';

/**
 * Forms keep the canvas layout, so on short phones (iPhone 8 / SE, small Androids) the keyboard
 * covers the action at the bottom. When it opens, scroll the form to its end so the field being
 * typed in and the main button sit just above the keyboard.
 */
export function useKeyboardScroll() {
  const ref = useRef<ComponentRef<typeof ScrollView>>(null);
  useEffect(() => {
    const event = Platform.OS === 'ios' ? 'keyboardWillShow' : 'keyboardDidShow';
    const sub = Keyboard.addListener(event, () => {
      // After KeyboardAvoidingView has resized the scroll view.
      setTimeout(
        () => ref.current?.scrollToEnd({ animated: true }),
        Platform.OS === 'ios' ? 120 : 60,
      );
    });
    return () => sub.remove();
  }, []);
  return ref;
}
