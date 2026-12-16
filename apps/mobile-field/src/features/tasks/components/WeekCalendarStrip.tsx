import { CalendarDays, Plus } from 'lucide-react-native';
import { useLingui } from '@lingui/react/macro';
import { useEffect, useMemo, useRef, useState } from 'react';
import { FlatList, Platform, Pressable, Text, View, type LayoutChangeEvent } from 'react-native';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import { useI18n } from '@/i18n';
import type { DayWeather } from '../types';

/** Weeks reachable by swiping, either side of this week. */
const RANGE = 52;
const OFFSETS = Array.from({ length: 2 * RANGE + 1 }, (_, i) => i - RANGE);

interface WeekCalendarStripProps {
  monthTitle: string;
  workedDays: number;
  totalDays: number;
  workedDaysLabel?: string;
  allMonthLabel?: string;
  /** The week shown, in weeks from this week (0 = this week). */
  weekOffset: number;
  /** The seven days of the week `offset` weeks from this one. */
  weekDays: (offset: number) => DayWeather[];
  /** The person swiped to another week. */
  onWeekChange?: (offset: number) => void;
  onSelectDay?: (day: DayWeather) => void;
  onViewMonth?: () => void;
  /** Quick entry to self-reported "Việc khác" right next to the month calendar icon. */
  onOtherWork?: () => void;
  otherWorkLabel?: string;
}

export function WeekCalendarStrip({
  monthTitle,
  workedDays,
  totalDays,
  workedDaysLabel,
  allMonthLabel,
  weekOffset,
  weekDays,
  onWeekChange,
  onSelectDay,
  onViewMonth,
  onOtherWork,
  otherWorkLabel,
}: WeekCalendarStripProps) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  // Weeks are pages of a horizontal list as wide as the strip: a swipe pages one week with the platform's own
  // momentum and snap. The page width is known once the strip is laid out.
  const [pageWidth, setPageWidth] = useState(0);
  const list = useRef<FlatList<number>>(null);
  const syncedOffsetRef = useRef<number | null>(null);
  const onLayout = (e: LayoutChangeEvent) => {
    const next = Math.round(e.nativeEvent.layout.width);
    setPageWidth((prev) => (prev === next ? prev : next));
  };
  // The page the list came to rest on. Native lists report it at the end of the momentum; the web build has no such
  // event, so there it is read once scrolling has been still for a moment.
  const settle = useRef<ReturnType<typeof setTimeout> | null>(null);
  const restedAt = (x: number) => {
    const offset = Math.round(x / pageWidth) - RANGE;
    syncedOffsetRef.current = offset;
    if (offset !== weekOffset) onWeekChange?.(offset);
  };
  // A week picked elsewhere (the month sheet, refresh back to today) brings its page into view.
  // Skip the very first layout (initialScrollIndex already positioned it) and user-driven swipes.
  useEffect(() => {
    if (!pageWidth) return;
    if (syncedOffsetRef.current === null) {
      syncedOffsetRef.current = weekOffset;
      return;
    }
    if (syncedOffsetRef.current === weekOffset) return;
    syncedOffsetRef.current = weekOffset;
    list.current?.scrollToOffset({ offset: (weekOffset + RANGE) * pageWidth, animated: true });
  }, [weekOffset, pageWidth]);
  // Every page reads the selection and late marks, so the list re-renders its visible pages when they change.
  const weeks = useMemo(() => {
    const shown = new Map<number, DayWeather[]>();
    for (const offset of [weekOffset - 1, weekOffset, weekOffset + 1])
      shown.set(offset, weekDays(offset));
    return shown;
  }, [weekDays, weekOffset]);

  return (
    <View style={{ marginTop: u(14), marginBottom: u(8) }}>
      {/* Top Header: Tháng 10 · 2/22 ngày công, then the month calendar button */}
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          justifyContent: 'space-between',
          marginBottom: u(14),
          paddingHorizontal: u(4),
        }}
      >
        <View style={{ flexDirection: 'row', alignItems: 'center' }}>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              type(u, 17, 20),
              {
                fontWeight: '500',
                color: colors.ink,
              },
            ]}
          >
            {monthTitle}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              type(u, 15, 20),
              {
                color: colors.inkSoft,
                marginLeft: u(4),
              },
            ]}
          >
            · {workedDaysLabel || tr`${workedDays}/${totalDays} ngày công`}
          </Text>
        </View>

        <View style={{ flexDirection: 'row', alignItems: 'center', gap: u(8) }}>
          {onOtherWork ? (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={otherWorkLabel ?? tr`Việc khác`}
              hitSlop={8}
              onPress={onOtherWork}
              cssInterop={false}
              style={({ pressed }) => ({
                width: Math.max(44, u(38)),
                height: Math.max(44, u(38)),
                borderRadius: u(12),
                alignItems: 'center',
                justifyContent: 'center',
                backgroundColor: pressed ? colors.line : colors.fill,
              })}
            >
              <Plus size={u(20)} strokeWidth={2.2} color={colors.ink} />
            </Pressable>
          ) : null}
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={allMonthLabel ?? tr`Cả tháng`}
            hitSlop={8}
            onPress={onViewMonth}
            cssInterop={false}
            style={({ pressed }) => ({
              width: Math.max(44, u(38)),
              height: Math.max(44, u(38)),
              borderRadius: u(12),
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: pressed ? colors.line : colors.fill,
            })}
          >
            <CalendarDays size={u(20)} strokeWidth={2.1} color={colors.brandInk} />
          </Pressable>
        </View>
      </View>

      {/* 7 days of the week; swipe sideways for the previous or next week */}
      <View onLayout={onLayout}>
        {pageWidth > 0 && (
          <FlatList
            ref={list}
            horizontal
            pagingEnabled
            directionalLockEnabled
            showsHorizontalScrollIndicator={false}
            data={OFFSETS}
            keyExtractor={String}
            extraData={weeks}
            initialScrollIndex={weekOffset + RANGE}
            getItemLayout={(_, index) => ({ length: pageWidth, offset: pageWidth * index, index })}
            initialNumToRender={1}
            maxToRenderPerBatch={2}
            windowSize={3}
            onMomentumScrollEnd={(e) => restedAt(e.nativeEvent.contentOffset.x)}
            scrollEventThrottle={32}
            onScroll={
              Platform.OS === 'web'
                ? (e) => {
                    const x = e.nativeEvent.contentOffset.x;
                    if (settle.current) clearTimeout(settle.current);
                    settle.current = setTimeout(() => restedAt(x), 160);
                  }
                : undefined
            }
            renderItem={({ item }) => (
              <WeekRow
                width={pageWidth}
                days={weeks.get(item) ?? weekDays(item)}
                onSelectDay={onSelectDay}
              />
            )}
          />
        )}
      </View>
    </View>
  );
}

/** One week's seven days: weekday and date (selected = black disc, late = red text). */
function WeekRow({
  width,
  days,
  onSelectDay,
}: {
  width: number;
  days: DayWeather[];
  onSelectDay?: (day: DayWeather) => void;
}) {
  const { u } = useDesign();
  const { t } = useLingui();
  const { format, locale } = useI18n();
  return (
    <View
      style={{
        width,
        flexDirection: 'row',
        alignItems: 'flex-start',
        justifyContent: 'space-between',
        paddingHorizontal: u(2),
      }}
    >
      {days.map((item, idx) => {
        const isSelected = !!item.isSelected;
        const isFaint = !!item.isPast;
        const circleSize = u(38);
        const weekday = item.fullDate ? format.date(item.fullDate, 'weekday') : item.dayOfWeek;
        const shortWeekday =
          item.fullDate && locale === 'en'
            ? new Intl.DateTimeFormat('en', { weekday: 'short' }).format(item.fullDate)
            : item.dayOfWeek;
        const dateLabel = item.fullDate ? format.date(item.fullDate, 'dateShort') : item.dayNumber;

        return (
          <Pressable
            key={`${item.dayOfWeek}-${item.dayNumber}-${idx}`}
            accessibilityRole="button"
            accessibilityLabel={
              item.late ? t`${weekday}, ${dateLabel}, còn việc trễ` : t`${weekday}, ${dateLabel}`
            }
            accessibilityState={{ selected: isSelected }}
            hitSlop={4}
            onPress={() => onSelectDay?.(item)}
            style={{
              alignItems: 'center',
              gap: u(6),
              width: circleSize + u(6),
            }}
          >
            {/* Day of Week Label: T2, T3... */}
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(12),
                fontWeight: isSelected ? '800' : '600',
                color: isSelected ? colors.ink : isFaint ? '#cbd5e1' : colors.inkSoft,
              }}
            >
              {shortWeekday}
            </Text>

            {/* Day Number Circle */}
            <View
              style={{
                width: circleSize,
                height: circleSize,
                borderRadius: circleSize / 2,
                backgroundColor: isSelected ? '#111412' : 'transparent',
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(16),
                  fontWeight: isSelected ? '800' : '700',
                  color: item.late
                    ? isSelected
                      ? '#ff8a8a'
                      : colors.danger
                    : isSelected
                      ? '#ffffff'
                      : isFaint
                        ? '#cbd5e1'
                        : colors.ink,
                }}
              >
                {item.dayNumber}
              </Text>
            </View>
          </Pressable>
        );
      })}
    </View>
  );
}
