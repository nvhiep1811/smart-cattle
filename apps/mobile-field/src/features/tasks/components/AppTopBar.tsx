import { router } from 'expo-router';
import { useLingui } from '@lingui/react/macro';
import { WifiOff } from 'lucide-react-native';
import { useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useAccountDisplayName, useProfile } from '@/features/auth';
import { useUnreadCount } from '@/features/notifications';
import { useFieldGuide } from '@/features/onboarding';
import { useI18n } from '@/i18n';
import { useOnline, useOutbox } from '@/sync';
import { colors, MAX_SCALE, useDesign } from '@/theme';
import { OutboxSheet } from './OutboxSheet';
import { TaskHeader } from './TaskHeader';

/** "Lê Thị Mai" → "LM", "demo_worker" → "DE". */
const initialsOf = (name: string) => {
  const parts = name.trim().split(/\s+/);
  if (parts.length >= 2) return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
  return (name.slice(0, 2) || 'NV').toUpperCase();
};

/**
 * The app's one top bar, above every signed-in screen: who is signed in, the bell, theme and language. A hairline under
 * it and nothing more; the screen's own title sits on the page below it (ScreenHeader), never as a second bar.
 */
export function AppTopBar() {
  const { t } = useLingui();
  const insets = useSafeAreaInsets();
  const { u, width } = useDesign();
  const { locale, toggleLocale } = useI18n();
  const unread = useUnreadCount();
  const { openHelp } = useFieldGuide();
  const profile = useProfile();
  const queue = useOutbox(profile?.farmId);
  const pendingCount = queue.items.length;
  const online = useOnline();
  const [queueOpen, setQueueOpen] = useState(false);
  const name = useAccountDisplayName(profile) || profile?.username || t`Nhân viên`;

  // The words change in place: no launch splash over a language switch.
  const switchLanguage = toggleLocale;

  return (
    <View
      style={{
        backgroundColor: '#ffffff',
        paddingTop: Math.max(insets.top, 20) + u(4),
        paddingBottom: u(10),
        paddingHorizontal: u(16),
        borderBottomWidth: StyleSheet.hairlineWidth,
        borderBottomColor: 'rgba(0, 0, 0, 0.12)',
        zIndex: 50,
      }}
    >
      {/* Tablets keep the bar to the content's width. */}
      <View style={{ maxWidth: width > 540 ? 500 : undefined, width: '100%', alignSelf: 'center' }}>
        <TaskHeader
          displayName={name}
          initials={initialsOf(name)}
          avatarTone={colors.brand}
          isOnline={online && queue.waiting === 0}
          languageCode={locale === 'pseudo' ? 'PS' : locale.toUpperCase()}
          onPressProfile={() => router.push('/me')}
          onSwitchLanguage={switchLanguage}
          unread={unread}
          onBell={() => router.push('/bell')}
          pending={pendingCount}
          pendingFailed={queue.failed > 0}
          onPending={() => setQueueOpen(true)}
          onHelp={openHelp}
        />
        {!online || queue.storageFailed || queue.restoring ? (
          <Pressable
            accessibilityRole="button"
            disabled={pendingCount === 0}
            onPress={() => pendingCount > 0 && setQueueOpen(true)}
            style={{
              marginTop: u(6),
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(6),
              paddingHorizontal: u(10),
              paddingVertical: u(6),
              borderRadius: u(10),
              backgroundColor: '#fef3c7',
            }}
          >
            {!online && <WifiOff size={u(14)} color="#92400e" strokeWidth={2} />}
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ flex: 1, fontSize: u(12), fontWeight: '500', color: '#92400e' }}
            >
              {queue.restoring
                ? t`Đang đọc các mục chờ gửi trên máy…`
                : queue.storageFailed
                  ? t`Không thể đọc hoặc lưu hàng đợi. Kiểm tra bộ nhớ máy.`
                  : pendingCount > 0
                    ? t`Đang ngoại tuyến · Mục chờ gửi: ${pendingCount}`
                    : t`Đang ngoại tuyến`}
            </Text>
          </Pressable>
        ) : null}
      </View>
      <OutboxSheet
        open={queueOpen && pendingCount > 0}
        onClose={() => setQueueOpen(false)}
        items={queue.items}
      />
    </View>
  );
}
