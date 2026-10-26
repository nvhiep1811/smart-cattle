import { StatusBar } from 'expo-status-bar';
import { LogOut } from 'lucide-react-native';
import { useState } from 'react';
import { Pressable, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useProfile, useSession } from '@/features/auth';
import { colors } from '@/theme';

/**
 * Landing screen after sign-in. Stands in for "Việc hôm nay" until that screen and the
 * local cache are built; it proves the session and lets testers sign out.
 */
export function HomeScreen() {
  const insets = useSafeAreaInsets();
  const profile = useProfile();
  const { signOut } = useSession();
  const [busy, setBusy] = useState(false);

  return (
    <View
      style={{
        flex: 1,
        backgroundColor: colors.ground,
        paddingTop: insets.top + 16,
        paddingHorizontal: 20,
      }}
    >
      <StatusBar style="dark" />
      <View style={{ flexDirection: 'row', alignItems: 'center' }}>
        <View style={{ flex: 1 }}>
          <Text style={{ fontSize: 13, fontWeight: '600', color: colors.brandInk }}>
            {profile.farmName}
          </Text>
          <Text
            accessibilityRole="header"
            style={{ fontSize: 26, fontWeight: '700', color: colors.ink, letterSpacing: -0.6 }}
          >
            Việc hôm nay
          </Text>
        </View>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel="Đăng xuất"
          disabled={busy}
          onPress={async () => {
            setBusy(true);
            await signOut().finally(() => setBusy(false));
          }}
          style={{ width: 44, height: 44, alignItems: 'center', justifyContent: 'center' }}
        >
          <LogOut size={22} strokeWidth={1.8} color={colors.inkMuted} />
        </Pressable>
      </View>
      <View
        style={{
          marginTop: 24,
          padding: 20,
          borderRadius: 20,
          backgroundColor: '#fff',
          borderWidth: 1,
          borderColor: colors.line,
          gap: 6,
        }}
      >
        <Text style={{ fontSize: 16, fontWeight: '600', color: colors.ink }}>
          Chào {profile.displayName}
        </Text>
        <Text style={{ fontSize: 14, lineHeight: 20, color: colors.inkMuted }}>
          Màn Việc hôm nay đang được dựng. Đăng nhập và tải dữ liệu trại đã chạy với máy chủ thật.
        </Text>
      </View>
    </View>
  );
}
