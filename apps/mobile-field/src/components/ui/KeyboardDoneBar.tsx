import { useLingui } from '@lingui/react/macro';
import { InputAccessoryView, Keyboard, Platform, Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';

/** Shared nativeID attached to iOS `number-pad` / `decimal-pad` inputs so users can dismiss them. */
export const KEYBOARD_DONE_ID = 'smartcattle-keyboard-done-bar';

/**
 * iOS numeric keyboards (`number-pad`, `decimal-pad`) have no Return key.
 * Mounting this once at root (inside AppProviders) gives every numeric input using
 * `inputAccessoryViewID={KEYBOARD_DONE_ID}` a crisp native-feeling "Xong" button.
 */
export function KeyboardDoneBar() {
  const { t } = useLingui();
  if (Platform.OS !== 'ios') return null;

  return (
    <InputAccessoryView nativeID={KEYBOARD_DONE_ID}>
      <View
        style={{
          flexDirection: 'row',
          justifyContent: 'flex-end',
          alignItems: 'center',
          paddingHorizontal: 14,
          height: 44,
          backgroundColor: '#f2f4f3',
          borderTopWidth: 1,
          borderTopColor: colors.line,
        }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t`Xong`}
          onPress={() => Keyboard.dismiss()}
          hitSlop={8}
          style={{
            minHeight: 36,
            paddingHorizontal: 12,
            justifyContent: 'center',
            alignItems: 'center',
          }}
        >
          <Text style={{ fontSize: 16, fontWeight: '600', color: colors.brandDeep }}>
            {t`Xong`}
          </Text>
        </Pressable>
      </View>
    </InputAccessoryView>
  );
}
