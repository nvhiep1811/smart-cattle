import { t as ui } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { Image } from 'expo-image';
import { useRouter } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { Check } from 'lucide-react-native';
import { useEffect } from 'react';
import { ActivityIndicator, Pressable, Text, View } from 'react-native';
import { useQueryClient } from '@tanstack/react-query';
import Animated from 'react-native-reanimated';
import { useFirstSync, type Counts, type EntityType } from '@/sync';
import { BrandMark, PrimaryButton } from '@/components/ui';
import { prefetchHomeData } from '@/lib/homePrefetch';
import { useLaunchTransition } from '@/providers/LaunchTransition';
import { fade, pop, rise, successFeedback } from '@/utils/motion';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { useProfile } from '../hooks/session';

const n = (counts: Counts, ...types: EntityType[]) =>
  types.reduce((sum, t) => sum + (counts[t] ?? 0), 0);

/** The canvas's checklist rows, filled from the farm snapshot as it arrives. */
const ROWS: { label: string; detail: (c: Counts) => string }[] = [
  {
    get label() {
      return ui`Chuồng và bò`;
    },
    detail: (c) => ui`${n(c, 'BARN')} chuồng · ${n(c, 'CATTLE')} con`,
  },
  {
    get label() {
      return ui`Việc hôm nay`;
    },
    detail: (c) => ui`${c.todayTasks ?? 0} việc`,
  },
  {
    get label() {
      return ui`Lịch tiêm, bao cám`;
    },
    detail: (c) => ui`${n(c, 'VACCINATION_SCHEDULE', 'FEEDING_SCHEDULE')} lịch`,
  },
];

/** Vietnamese names put the given name last: "Bùi Văn Hùng" → "Hùng". */
const givenName = (name: string) => name.trim().split(/\s+/).pop() ?? name;

/** After the first sign-in: download the farm, show what arrived, then start work. */
export function ReadyScreen() {
  const { t: tr } = useLingui();
  const router = useRouter();
  const queryClient = useQueryClient();
  const { runTransition } = useLaunchTransition();
  const d = useDesign();
  const { u } = d;
  const profile = useProfile();
  const { sync, retry } = useFirstSync(profile.farmId, profile.userId);
  const done = sync.phase === 'done';
  useEffect(() => {
    if (done) {
      successFeedback();
      void prefetchHomeData(queryClient, profile);
    }
  }, [done, queryClient, profile]);
  const counts = sync.phase === 'failed' ? {} : sync.counts;
  const art = u(340);
  const icon = u(24);

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <Image
        source={require('@/assets/images/onboarding/cow-sketch-soft.png')}
        accessibilityIgnoresInvertColors
        contentFit="cover"
        style={{
          position: 'absolute',
          right: -u(96),
          top: d.top(20),
          width: art,
          height: art,
          opacity: 0.6,
        }}
      />
      <BrandMark />

      {/* Canvas: everything sits at the bottom, 28 from the sides and 40 from the bottom. */}
      <View
        style={{
          flex: 1,
          justifyContent: 'flex-end',
          paddingHorizontal: u(28),
          paddingBottom: d.bottom(40),
        }}
      >
        <Text
          accessibilityRole="header"
          maxFontSizeMultiplier={MAX_SCALE}
          style={[type(u, 44, 48, -0.03), { color: colors.brandInk }]}
        >
          {done ? tr`Sẵn sàng,` : tr`Chào,`}
          {'\n'}
          {givenName(profile.displayName)}
        </Text>

        <View
          accessibilityLiveRegion="polite"
          style={{ marginTop: u(28), borderTopWidth: 1, borderTopColor: colors.line }}
        >
          {ROWS.map((row, i) => (
            <Animated.View
              key={row.label}
              entering={rise(i + 1)}
              style={{
                flexDirection: 'row',
                alignItems: 'center',
                gap: u(14),
                height: Math.max(48, u(56)),
                borderBottomWidth: 1,
                borderBottomColor: colors.line,
              }}
            >
              {done ? (
                <Animated.View
                  entering={pop}
                  style={{
                    width: icon,
                    height: icon,
                    borderRadius: icon / 2,
                    backgroundColor: colors.brand,
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <Check size={u(13)} strokeWidth={3.2} color="#fff" />
                </Animated.View>
              ) : (
                <View style={{ width: icon, alignItems: 'center' }}>
                  {sync.phase === 'running' && (
                    <ActivityIndicator size="small" color={colors.brand} />
                  )}
                </View>
              )}
              <Text
                numberOfLines={1}
                maxFontSizeMultiplier={MAX_SCALE}
                style={[
                  type(u, 17, 20, -0.015),
                  { flex: 1, fontWeight: '400', color: done ? colors.ink : colors.inkMuted },
                ]}
              >
                {row.label}
              </Text>
              {done && (
                <Animated.Text
                  entering={fade()}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={[type(u, 13, 17), { color: '#6b766f', fontVariant: ['tabular-nums'] }]}
                >
                  {row.detail(counts)}
                </Animated.Text>
              )}
            </Animated.View>
          ))}
        </View>

        {sync.phase === 'running' && (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              type(u, 13, 18),
              { marginTop: u(12), color: colors.inkMuted, fontVariant: ['tabular-nums'] },
            ]}
          >
            {sync.total
              ? tr`Đang tải dữ liệu trại · ${sync.loaded}/${sync.total}`
              : tr`Đang chuẩn bị dữ liệu trại…`}
          </Text>
        )}
        {sync.phase === 'failed' && (
          <View style={{ marginTop: u(12), gap: u(6) }}>
            <Text
              accessibilityLiveRegion="polite"
              maxFontSizeMultiplier={MAX_SCALE}
              style={[type(u, 15, 19), { color: colors.danger }]}
            >
              {sync.message}
            </Text>
            <Pressable
              accessibilityRole="button"
              onPress={retry}
              style={{ alignSelf: 'flex-start', minHeight: 44, justifyContent: 'center' }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[type(u, 15, 20), { fontWeight: '400', color: colors.brandDeep }]}
              >
                {tr`Thử tải lại`}
              </Text>
            </Pressable>
          </View>
        )}

        <PrimaryButton
          label={sync.phase === 'failed' ? tr`Vào app, tải sau` : tr`Bắt đầu`}
          disabled={sync.phase === 'running'}
          onPress={() => {
            void runTransition(
              async () => {
                router.replace('/home');
                await prefetchHomeData(queryClient, profile, { timeoutMs: 1200 });
              },
              { maxHoldMs: 1400, hapticOnRelease: true },
            );
          }}
          style={{ marginTop: u(28) }}
        />
      </View>
    </View>
  );
}
