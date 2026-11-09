import { useLingui } from '@lingui/react/macro';
import type { ReactNode } from 'react';
import { KeyboardAvoidingView, Modal, Platform, Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { colors } from '@/theme/colors';
import { MAX_SCALE, type, useDesign } from '@/theme/responsive';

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
 * Tapping the scrim or the system back closes it; the keyboard pushes it up.
 */
export function Sheet({ open, onClose, title, description, children }: Props) {
  const { t } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  return (
    <Modal
      visible={open}
      transparent
      animationType="slide"
      onRequestClose={onClose}
      statusBarTranslucent
    >
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
        style={{ flex: 1, justifyContent: 'flex-end', backgroundColor: colors.scrim }}
      >
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t`Đóng`}
          onPress={onClose}
          style={{ flex: 1 }}
        />
        <View
          accessibilityViewIsModal
          style={{
            borderTopLeftRadius: u(24),
            borderTopRightRadius: u(24),
            backgroundColor: colors.surface,
            paddingHorizontal: u(20),
            paddingTop: u(10),
            paddingBottom: Math.max(insets.bottom, 16) + u(8),
            gap: u(16),
          }}
        >
          <View
            style={{
              alignSelf: 'center',
              width: u(40),
              height: u(5),
              borderRadius: 99,
              backgroundColor: colors.lineStrong,
            }}
          />
          <View style={{ gap: u(4) }}>
            <Text
              accessibilityRole="header"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 20, 26, -0.02), { fontWeight: '700', color: colors.ink }]}
            >
              {title}
            </Text>
            {description ? (
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 14, 20), { color: colors.inkMuted }]}
              >
                {description}
              </Text>
            ) : null}
          </View>
          {children}
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}
