import { forwardRef } from 'react';
import {
  Platform,
  Text,
  TextInput,
  View,
  type TextInputProps,
  type TextInputInstance,
} from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { KEYBOARD_DONE_ID } from './KeyboardDoneBar';

type Props = Omit<TextInputProps, 'style'> & {
  label: string;
  /** Show "26/200" beside the label. */
  maxLength?: number;
  error?: string;
  /** Inside a grouped card: no own border, the card draws it. */
  bare?: boolean;
};

/**
 * The canvas's labelled field: small muted label (with a live counter when maxLength is set) above
 * large ink text. `multiline` turns it into the description area. Every form in the app uses this.
 */
export const TextField = forwardRef<TextInputInstance, Props>(function TextField(
  { label, maxLength, error, bare, multiline, value, ...rest },
  ref,
) {
  const { u } = useDesign();
  return (
    <View
      style={{
        paddingHorizontal: u(16),
        paddingVertical: u(12),
        gap: u(4),
        borderRadius: bare ? 0 : u(14),
        borderWidth: bare ? 0 : 1,
        borderColor: error ? colors.danger : colors.line,
        backgroundColor: colors.surface,
      }}
    >
      <View style={{ flexDirection: 'row', justifyContent: 'space-between' }}>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
        >
          {label}
        </Text>
        {maxLength ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'footnote'), { color: colors.inkMuted }]}
          >
            {(value ?? '').length}/{maxLength}
          </Text>
        ) : null}
      </View>
      <TextInput
        ref={ref}
        accessibilityLabel={label}
        value={value}
        maxLength={maxLength}
        multiline={multiline}
        placeholderTextColor={colors.inkMuted}
        maxFontSizeMultiplier={MAX_SCALE}
        textAlignVertical={multiline ? 'top' : 'center'}
        inputAccessoryViewID={
          Platform.OS === 'ios' &&
          (rest.keyboardType === 'number-pad' ||
            rest.keyboardType === 'decimal-pad' ||
            rest.keyboardType === 'numeric')
            ? KEYBOARD_DONE_ID
            : rest.inputAccessoryViewID
        }
        style={[
          iosText(u, 'body'),
          {
            color: colors.ink,
            fontWeight: '400',
            padding: 0,
            includeFontPadding: false,
            minHeight: multiline ? u(88) : u(26),
          },
        ]}
        {...rest}
      />
      {error ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'caption1'), { color: colors.danger }]}
        >
          {error}
        </Text>
      ) : null}
    </View>
  );
});
