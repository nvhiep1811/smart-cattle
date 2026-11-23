import { useLingui } from '@lingui/react/macro';
import { router } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { ChevronLeft, ChevronRight } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { Pressable, RefreshControl, ScrollView, Text, View } from 'react-native';
import type { WorkTask } from '@/api/tasks.api';
import { useI18n } from '@/i18n';
import { colors, MAX_SCALE, useDesign } from '@/theme';
import { useMonthTasks } from '../hooks/useMonthTasks';
import { barnName } from '../utils/month';

const pad = (n: number) => String(n).padStart(2, '0');

/** "06:20" from a local business time or a UTC instant. */
const hm = (at?: string | null) => {
  if (!at) return '';
  if (/Z$|[+-]\d\d:\d\d$/.test(at)) {
    const d = new Date(at);
    return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
  }
  return at.slice(11, 16);
};

/** The local day a task was done on (its completion, else its plan). */
const dayOf = (x: WorkTask) => (x.completedAt ?? x.scheduledAt).slice(0, 10);

/**
 * Lịch sử: the worker's work done in a month, the latest day first, each task at the time it was done with what the
 * owner made of it (Đạt, or Xong for work with no review). Work still open, being done or waiting for the owner is on
 * the home screen; the month calendar holds everything.
 */
export function HistoryScreen() {
  const { t } = useLingui();
  const { u } = useDesign();
  const { format } = useI18n();
  const [cursor, setCursor] = useState(() => {
    const now = new Date();
    return { year: now.getFullYear(), month: now.getMonth() };
  });
  const { tasks, review, accepted, isLoading, refetch } = useMonthTasks(cursor.year, cursor.month);

  // Done: completed and not waiting for the owner (handed-in work waits on the home screen).
  const done = useMemo(
    () =>
      tasks
        .filter((x) => x.status === 'COMPLETED' && review.get(x.id) !== 'SUBMITTED')
        .sort((a, b) =>
          (b.completedAt ?? b.scheduledAt).localeCompare(a.completedAt ?? a.scheduledAt),
        ),
    [tasks, review],
  );
  const days = useMemo(() => {
    const out = new Map<string, WorkTask[]>();
    for (const x of done) out.set(dayOf(x), [...(out.get(dayOf(x)) ?? []), x]);
    return [...out.entries()];
  }, [done]);

  const shift = (step: number) => {
    const next = new Date(cursor.year, cursor.month + step, 1);
    setCursor({ year: next.getFullYear(), month: next.getMonth() });
  };
  const monthName = format.date(new Date(cursor.year, cursor.month, 1), 'month');
  const count = done.length;

  const step = (label: string, onPress: () => void, Icon: typeof ChevronLeft) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      hitSlop={6}
      style={({ pressed }) => ({
        width: u(40),
        height: u(36),
        alignItems: 'center',
        justifyContent: 'center',
        opacity: pressed ? 0.5 : 1,
      })}
    >
      <Icon size={u(20)} strokeWidth={2.4} color={colors.ink} />
    </Pressable>
  );

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />
      <ScrollView
        style={{ flex: 1 }}
        contentContainerStyle={{
          paddingHorizontal: u(16),
          paddingTop: u(14),
          paddingBottom: u(32),
        }}
        showsVerticalScrollIndicator={false}
        refreshControl={<RefreshControl refreshing={false} onRefresh={() => void refetch()} />}
      >
        {/* Lịch sử as a large title, back on its left and the month steps in one grey capsule on its right. */}
        <View style={{ flexDirection: 'row', alignItems: 'center' }}>
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Quay lại`}
            onPress={() => router.navigate('/home')}
            hitSlop={10}
            style={{ width: u(32), height: u(40), justifyContent: 'center', marginLeft: -u(6) }}
          >
            <ChevronLeft size={u(26)} strokeWidth={2.2} color={colors.ink} />
          </Pressable>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            accessibilityRole="header"
            numberOfLines={1}
            style={{
              flex: 1,
              fontSize: u(28),
              fontWeight: '700',
              letterSpacing: -0.5,
              color: colors.ink,
            }}
          >
            {t`Lịch sử`}
          </Text>
          <View
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              borderRadius: u(18),
              backgroundColor: colors.fill,
            }}
          >
            {step(t`Tháng trước`, () => shift(-1), ChevronLeft)}
            <View style={{ width: 1, height: u(16), backgroundColor: colors.lineStrong }} />
            {step(t`Tháng sau`, () => shift(1), ChevronRight)}
          </View>
        </View>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ marginTop: u(2), paddingLeft: u(26), fontSize: u(15), color: colors.inkMuted }}
        >
          {`${monthName.charAt(0).toUpperCase()}${monthName.slice(1)} ${cursor.year} · ${t`${count} việc đã xong`}`}
        </Text>

        {!isLoading && days.length === 0 && (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              marginTop: u(28),
              textAlign: 'center',
              fontSize: u(15),
              color: colors.inkMuted,
            }}
          >
            {t`Chưa có việc nào xong trong tháng này`}
          </Text>
        )}

        {days.map(([day, list]) => {
          const date = new Date(`${day}T00:00:00`);
          const weekday = format.date(date, 'weekday');
          const title = `${weekday.charAt(0).toUpperCase()}${weekday.slice(1)}, ${format.date(date, 'dateShort')}`;
          return (
            <View key={day} style={{ marginTop: u(22) }}>
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                accessibilityRole="header"
                style={{
                  fontSize: u(20),
                  fontWeight: '600',
                  color: colors.ink,
                  marginBottom: u(2),
                }}
              >
                {title}
              </Text>
              {list.map((x, i) => {
                const barn = barnName(x.description) ?? barnName(x.title);
                // What it was about, its barn once (a description often names it already); nothing when there is none.
                const sub = [x.description, barn && !x.description?.includes(barn) ? barn : null]
                  .filter(Boolean)
                  .join(' · ');
                const ok = accepted.has(x.id);
                return (
                  <Pressable
                    key={x.id}
                    accessibilityRole="button"
                    accessibilityLabel={x.title ?? undefined}
                    onPress={() => router.push(`/task/${x.id}`)}
                    style={({ pressed }) => ({
                      flexDirection: 'row',
                      alignItems: 'center',
                      paddingVertical: u(14),
                      borderTopWidth: i === 0 ? 0 : 1,
                      borderTopColor: colors.line,
                      opacity: pressed ? 0.6 : 1,
                    })}
                  >
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{
                        width: u(64),
                        fontSize: u(17),
                        fontWeight: '600',
                        color: colors.ink,
                        fontVariant: ['tabular-nums'],
                      }}
                    >
                      {hm(x.completedAt ?? x.scheduledAt)}
                    </Text>
                    <View style={{ flex: 1, minWidth: 0, gap: u(3), paddingRight: u(12) }}>
                      <Text
                        maxFontSizeMultiplier={MAX_SCALE}
                        numberOfLines={1}
                        style={{ fontSize: u(17), fontWeight: '500', color: colors.ink }}
                      >
                        {x.title || t`Công việc`}
                      </Text>
                      {sub ? (
                        <Text
                          maxFontSizeMultiplier={MAX_SCALE}
                          numberOfLines={1}
                          style={{ fontSize: u(13), color: colors.inkMuted }}
                        >
                          {sub}
                        </Text>
                      ) : null}
                    </View>
                    <Text
                      maxFontSizeMultiplier={MAX_SCALE}
                      style={{ fontSize: u(14), fontWeight: '600', color: colors.brandInk }}
                    >
                      {ok ? t`Đạt` : t`Xong`}
                    </Text>
                  </Pressable>
                );
              })}
            </View>
          );
        })}
      </ScrollView>
    </View>
  );
}
