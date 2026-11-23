import { router } from 'expo-router';
import { useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useProfile } from '@/features/auth';
import { useUnreadCount } from '@/features/notifications';
import { useI18n } from '@/i18n';
import { useOnline, useOutbox } from '@/sync';
import { colors, useDesign } from '@/theme';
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
  const insets = useSafeAreaInsets();
  const { u, width } = useDesign();
  const { locale, toggleLocale } = useI18n();
  const unread = useUnreadCount();
  const profile = useProfile();
  const [isDark, setIsDark] = useState(false);
  const queue = useOutbox(profile?.farmId);
  const online = useOnline();
  const [queueOpen, setQueueOpen] = useState(false);
  const name = profile?.displayName || profile?.username || 'Nhân viên';

  return (
    <View
      style={{
        backgroundColor: '#ffffff',
        paddingTop: insets.top + u(6),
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
          isDark={isDark}
          languageCode={locale === 'pseudo' ? 'PS' : locale.toUpperCase()}
          onPressProfile={() => router.push('/me')}
          onToggleTheme={() => setIsDark((prev) => !prev)}
          onSwitchLanguage={toggleLocale}
          unread={unread}
          onBell={() => router.push('/bell')}
          pending={queue.items.length}
          pendingFailed={queue.failed > 0}
          onPending={() => setQueueOpen(true)}
        />
      </View>
      <OutboxSheet
        open={queueOpen && queue.items.length > 0}
        onClose={() => setQueueOpen(false)}
        items={queue.items}
      />
    </View>
  );
}
