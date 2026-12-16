import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { StatusBar } from 'expo-status-bar';
import { X, type LucideIcon } from 'lucide-react-native';
import { Modal, Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

export type ShotAction = {
  label: string;
  icon: LucideIcon;
  onPress: () => void;
  danger?: boolean;
};

/**
 * One photo of a skin set, seen whole on black (as the camera that took it): what it is, what the AI read of it, and
 * what may be done with it (take it again, pick another, place it again, take it off). With no actions it is only
 * looked at: the set can no longer be changed.
 */
export function ShotView({
  open,
  title,
  uri,
  verdict,
  note,
  actions,
  onClose,
}: {
  open: boolean;
  title: string;
  uri: string | null;
  /** What the AI read, on its colour: red when it suspects the cow, green when it reads healthy. */
  verdict?: { text: string; bad: boolean } | null;
  /** One line under the title, e.g. where on the cow a close-up is placed. */
  note?: string | null;
  actions: ShotAction[];
  onClose: () => void;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const insets = useSafeAreaInsets();
  return (
    <Modal
      visible={open}
      animationType="fade"
      onRequestClose={onClose}
      presentationStyle="fullScreen"
      statusBarTranslucent
      navigationBarTranslucent
    >
      <View style={{ flex: 1, backgroundColor: '#000' }}>
        <StatusBar style="light" />
        <View
          style={{
            paddingTop: insets.top + u(8),
            paddingHorizontal: u(16),
            paddingBottom: u(12),
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(12),
          }}
        >
          <View style={{ flex: 1, gap: u(4) }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              numberOfLines={1}
              style={{ color: '#fff', fontSize: u(20), fontWeight: '700' }}
            >
              {title}
            </Text>
            {(verdict || note) && (
              <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8) }}>
                {verdict && (
                  <View
                    style={{
                      borderRadius: u(6),
                      paddingHorizontal: u(7),
                      paddingVertical: u(2),
                      backgroundColor: verdict.bad ? colors.danger : colors.brandDeep,
                    }}
                  >
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{ color: '#fff', fontSize: u(13), fontWeight: '600' }}
                    >
                      {verdict.text}
                    </Text>
                  </View>
                )}
                {note && (
                  <Text
                    maxFontSizeMultiplier={MAX_SCALE}
                    numberOfLines={1}
                    style={{ flexShrink: 1, color: 'rgba(255,255,255,0.8)', fontSize: u(13) }}
                  >
                    {note}
                  </Text>
                )}
              </View>
            )}
          </View>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={tr`Đóng ảnh`}
            onPress={onClose}
            hitSlop={10}
            style={{
              width: u(40),
              height: u(40),
              borderRadius: u(20),
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: 'rgba(255,255,255,0.14)',
            }}
          >
            <X size={u(22)} color="#fff" />
          </Pressable>
        </View>

        <View style={{ flex: 1 }}>
          {uri && <Image source={{ uri }} style={{ flex: 1 }} contentFit="contain" />}
        </View>

        {actions.length > 0 && (
          <View
            style={{
              flexDirection: 'row',
              gap: u(10),
              paddingHorizontal: u(16),
              paddingTop: u(14),
              paddingBottom: insets.bottom + u(16),
            }}
          >
            {actions.map((a) => (
              <Pressable
                key={a.label}
                accessibilityRole="button"
                accessibilityLabel={a.label}
                onPress={a.onPress}
                cssInterop={false}
                style={({ pressed }) => ({
                  flex: 1,
                  minHeight: u(64),
                  borderRadius: u(12),
                  alignItems: 'center',
                  justifyContent: 'center',
                  gap: u(5),
                  backgroundColor: pressed ? 'rgba(255,255,255,0.22)' : 'rgba(255,255,255,0.13)',
                })}
              >
                <a.icon size={u(22)} strokeWidth={2} color={a.danger ? '#ff6b6b' : '#fff'} />
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  numberOfLines={1}
                  style={{
                    color: a.danger ? '#ff6b6b' : '#fff',
                    fontSize: u(13),
                    fontWeight: '600',
                  }}
                >
                  {a.label}
                </Text>
              </Pressable>
            ))}
          </View>
        )}
      </View>
    </Modal>
  );
}
