import { useLingui } from '@lingui/react/macro';
import { Camera } from 'lucide-react-native';
import { Linking, Text, View } from 'react-native';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { PrimaryButton } from './PrimaryButton';

/**
 * What a camera screen shows before it may use the camera: an icon, why it is needed and one button (ask, or open
 * Settings once the phone will not ask again). It fills the space it is given and stands alone: the screen must not
 * draw its viewfinder frame over it (Android starts without the permission, so this is the first thing seen there).
 */
export function CameraPermission({
  message,
  canOpenSettings,
  onAllow,
}: {
  message: string;
  /** The phone will not ask again: the button opens Settings. */
  canOpenSettings: boolean;
  onAllow: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  return (
    <View
      style={{
        flex: 1,
        alignItems: 'center',
        justifyContent: 'center',
        paddingHorizontal: u(28),
        gap: u(20),
      }}
    >
      <View
        style={{
          width: u(64),
          height: u(64),
          borderRadius: u(32),
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: 'rgba(255,255,255,0.12)',
        }}
      >
        <Camera size={u(28)} strokeWidth={1.8} color="#fff" />
      </View>
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ color: '#fff', fontSize: u(17), lineHeight: u(23), textAlign: 'center' }}
      >
        {message}
      </Text>
      <PrimaryButton
        label={canOpenSettings ? t`Mở Cài đặt` : t`Cho phép dùng camera`}
        onPress={() => (canOpenSettings ? void Linking.openSettings() : onAllow())}
        style={{ alignSelf: 'stretch' }}
      />
    </View>
  );
}
