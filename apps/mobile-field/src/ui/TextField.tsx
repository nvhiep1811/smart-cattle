import { forwardRef, type ComponentRef } from 'react';
import { Text, TextInput, View, type TextInputProps } from 'react-native';
import { colors } from '@/theme/colors';
import { MAX_SCALE, type, useDesign } from '@/theme/responsive';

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
export const TextField = forwardRef<ComponentRef<typeof TextInput>, Props>(function TextField(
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
          style={[type(u, 13, 18), { color: colors.inkMuted }]}
        >
          {label}
        </Text>
        {maxLength ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[type(u, 13, 18), { color: colors.inkMuted }]}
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
        placeholderTextColor={colors.faint}
        maxFontSizeMultiplier={MAX_SCALE}
        textAlignVertical={multiline ? 'top' : 'center'}
        style={[
          type(u, multiline ? 16 : 18, multiline ? 22 : 24),
          {
            color: colors.ink,
            fontWeight: multiline ? '400' : '600',
            padding: 0,
            minHeight: multiline ? u(88) : undefined,
          },
        ]}
        {...rest}
      />
      {error ? (
        <Text maxFontSizeMultiplier={MAX_SCALE} style={[type(u, 12, 16), { color: colors.danger }]}>
          {error}
        </Text>
      ) : null}
    </View>
  );
});
