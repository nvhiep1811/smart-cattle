import { useLingui } from '@lingui/react/macro';
import { router, useLocalSearchParams } from 'expo-router';
import { Check, ChevronLeft, ChevronRight, Clock, RotateCcw, X } from 'lucide-react-native';
import { useMemo, useState } from 'react';
import { Pressable, RefreshControl, ScrollView, StyleSheet, Text, View } from 'react-native';
import type { WorkTask } from '@/api/tasks.api';
import { ScreenHeader } from '@/components/ui';
import { useI18n } from '@/i18n';
import { colors, MAX_SCALE, useDesign } from '@/theme';
import { formatClock } from '@/utils/formatClock';
import { WorkDataNotice } from '../components/WorkDataNotice';
import { useMonthTasks } from '../hooks/useMonthTasks';
import { isCarried } from '../utils/carry';
import { barnName, dayStates, monthCells, monthStats, type DayState } from '../utils/month';

const pad = (n: number) => String(n).padStart(2, '0');
const keyOf = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const hm = (at?: string | null) => formatClock(at);

type Mark = 'done' | 'wait' | 'redo' | 'late' | 'off' | 'todo';

/**
 * A worker's month (design: "Lịch làm tháng" + "Lịch sử việc" as one screen, in the home screen's white look): the month
 * as a large title with what is late, left and done, the days week by week (iOS month view), and the picked day's work
 * as rows that open the task.
 */
export function MonthScreen() {
  const { t } = useLingui();
  const { u, contentMaxWidth } = useDesign();
  const { format } = useI18n();
  const { d } = useLocalSearchParams<{ d?: string }>();
  const today = keyOf(new Date());
  const nowAt = new Date().getTime();
  const [picked, setPicked] = useState(() => (d && /^\d{4}-\d\d-\d\d$/.test(d) ? d : today));
  const [cursor, setCursor] = useState(() => {
    const at = new Date(`${picked}T00:00:00`);
    return { year: at.getFullYear(), month: at.getMonth() };
  });
  const { tasks, review, plan, handedInAt, status, isRefetching, refetch } = useMonthTasks(
    cursor.year,
    cursor.month,
  );

  const cells = useMemo(() => monthCells(cursor.year, cursor.month), [cursor]);
  const states = useMemo(() => dayStates(tasks, review, plan, today), [tasks, review, plan, today]);
  const stats = useMemo(() => monthStats(tasks, review, plan, today), [tasks, review, plan, today]);
  const { late, ahead, doneDays } = stats;
  const dayTasks = useMemo(
    () => tasks.filter((x) => x.scheduledAt.slice(0, 10) === picked),
    [tasks, picked],
  );

  const shift = (step: number) => {
    const next = new Date(cursor.year, cursor.month + step, 1);
    setCursor({ year: next.getFullYear(), month: next.getMonth() });
    // Land on today when it is in that month, else on its first day.
    setPicked(
      keyOf(next) <= today && today < keyOf(new Date(next.getFullYear(), next.getMonth() + 1, 1))
        ? today
        : keyOf(next),
    );
  };

  const pickedDate = new Date(`${picked}T00:00:00`);
  const weekday = format.date(pickedDate, 'weekday');
  const dayTitle = `${weekday.charAt(0).toUpperCase()}${weekday.slice(1)}, ${format.date(pickedDate, 'dateShort')}`;
  const live = dayTasks.filter((x) => x.status !== 'CANCELLED');
  const taskCount = live.length;
  const doneCount = live.filter(
    (x) => x.status === 'COMPLETED' || review.get(x.id) === 'SUBMITTED',
  ).length;
  const weekdays = [t`T2`, t`T3`, t`T4`, t`T5`, t`T6`, t`T7`, t`CN`];

  const markOf = (x: WorkTask): { mark: Mark; text: string } => {
    const { cancellationReason } = x;
    if (x.status === 'CANCELLED')
      return {
        mark: 'off',
        text: cancellationReason ? t`Đã huỷ · ${cancellationReason}` : t`Đã huỷ`,
      };
    if (x.status === 'COMPLETED') {
      const at = hm(x.completedAt);
      return { mark: 'done', text: at ? t`Xong ${at}` : t`Đã xong` };
    }
    const state = review.get(x.id);
    if (state === 'SUBMITTED') {
      const at = hm(handedInAt.get(x.id));
      return { mark: 'wait', text: t`Đã nộp ${at}` };
    }
    if (state === 'RETURNED') return { mark: 'redo', text: t`Chủ trại trả lại · làm lại` };
    if (x.scheduledAt.slice(0, 10) < today)
      return isCarried(x, state, plan.get(x.id))
        ? { mark: 'late', text: t`Trễ hạn · chưa làm` }
        : { mark: 'off', text: t`Bỏ lỡ · chủ trại xử lý` };
    // Today's work past its deadline and not handed in is late already, not just "not started".
    if (x.dueAt && new Date(x.dueAt).getTime() < nowAt)
      return {
        mark: 'late',
        text: x.status === 'IN_PROGRESS' ? t`Trễ hạn · đang làm` : t`Trễ hạn · chưa làm`,
      };
    return { mark: 'todo', text: x.status === 'IN_PROGRESS' ? t`Đang làm` : t`Chưa làm` };
  };

  const monthName = format.date(new Date(cursor.year, cursor.month, 1), 'month');
  const facts = [
    late ? { key: 'late', text: t`${late} trễ hạn`, danger: true } : null,
    ahead ? { key: 'ahead', text: t`${ahead} việc còn lại`, danger: false } : null,
    doneDays ? { key: 'done', text: t`${doneDays} ngày xong`, danger: false } : null,
  ].filter((f): f is { key: string; text: string; danger: boolean } => !!f);

  const weeks: (string | null)[][] = [];
  for (let i = 0; i < cells.length; i += 7) weeks.push(cells.slice(i, i + 7));

  const step = (label: string, onPress: () => void, Icon: typeof ChevronLeft) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      hitSlop={6}
      cssInterop={false}
      style={({ pressed }) => ({
        width: 48,
        height: 48,
        alignItems: 'center',
        justifyContent: 'center',
        opacity: pressed ? 0.5 : 1,
      })}
    >
      <Icon size={u(20)} strokeWidth={2.4} color={colors.ink} />
    </Pressable>
  );

  return (
    <View
      style={{
        flex: 1,
        backgroundColor: colors.ground,
        maxWidth: contentMaxWidth,
        width: '100%',
        alignSelf: 'center',
      }}
    >
      <ScreenHeader
        compact
        title={`${monthName.charAt(0).toUpperCase()}${monthName.slice(1)} ${cursor.year}`}
        back={() => router.navigate('/home')}
        actions={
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
        }
      />
      <ScrollView
        style={{ flex: 1 }}
        contentContainerStyle={{
          paddingHorizontal: u(16),
          paddingTop: u(4),
          paddingBottom: u(32),
        }}
        showsVerticalScrollIndicator={false}
        refreshControl={
          <RefreshControl refreshing={isRefetching} onRefresh={() => void refetch()} />
        }
      >
        {status === 'ready' ? (
          <>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              numberOfLines={1}
              style={{ marginTop: u(2), fontSize: u(15), color: colors.inkMuted }}
            >
              {facts.length
                ? facts.map((f, i) => (
                    <Text
                      key={f.key}
                      style={f.danger ? { color: colors.danger, fontWeight: '600' } : null}
                    >
                      {i ? ' · ' : ''}
                      {f.text}
                    </Text>
                  ))
                : tasks.length === 0
                  ? t`Chưa có việc tháng này`
                  : null}
            </Text>

            {/* The days, week by week under hairlines, as the iOS month view. */}
            <View style={{ flexDirection: 'row', marginTop: u(20), marginBottom: u(4) }}>
              {weekdays.map((w) => (
                <Text
                  key={w}
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    flex: 1,
                    textAlign: 'center',
                    fontSize: u(12),
                    fontWeight: '400',
                    color: colors.inkMuted,
                  }}
                >
                  {w}
                </Text>
              ))}
            </View>
            {weeks.map((week, w) => (
              <View
                key={`week-${w}`}
                style={{
                  flexDirection: 'row',
                  borderTopWidth: StyleSheet.hairlineWidth,
                  borderTopColor: colors.lineStrong,
                  paddingTop: u(6),
                  paddingBottom: u(2),
                }}
              >
                {week.map((day, i) => (
                  <View key={day ?? `blank-${w}-${i}`} style={{ flex: 1, alignItems: 'center' }}>
                    {day ? (
                      <DayCell
                        day={day}
                        state={states.get(day)}
                        today={day === today}
                        selected={day === picked}
                        onPress={() => setPicked(day)}
                        lateLabel={t`còn việc trễ`}
                        doneLabel={t`đã xong`}
                      />
                    ) : null}
                  </View>
                ))}
              </View>
            ))}

            {/* The picked day's work, rows as in "Tiếp theo". */}
            <View
              style={{
                flexDirection: 'row',
                justifyContent: 'space-between',
                alignItems: 'baseline',
                marginTop: u(22),
                paddingTop: u(16),
                borderTopWidth: StyleSheet.hairlineWidth,
                borderTopColor: colors.lineStrong,
              }}
            >
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{
                  fontSize: u(20),
                  fontWeight: '700',
                  letterSpacing: -0.3,
                  color: colors.ink,
                }}
              >
                {dayTitle}
              </Text>
              {taskCount ? (
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ fontSize: u(15), color: colors.inkMuted }}
                >
                  {t`${doneCount}/${taskCount} xong`}
                </Text>
              ) : null}
            </View>

            {dayTasks.length ? (
              <View style={{ marginTop: u(4) }}>
                {dayTasks.map((x, i) => {
                  const { mark, text } = markOf(x);
                  const barn = barnName(x.description) ?? barnName(x.title);
                  return (
                    <Pressable
                      key={x.id}
                      accessibilityRole="button"
                      onPress={() => router.push(`/task/${x.id}`)}
                      cssInterop={false}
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
                          color: mark === 'off' ? colors.inkMuted : colors.ink,
                          fontVariant: ['tabular-nums'],
                        }}
                      >
                        {formatClock(x.scheduledAt)}
                      </Text>
                      <View style={{ flex: 1, minWidth: 0, gap: u(3), paddingRight: u(12) }}>
                        <Text
                          maxFontSizeMultiplier={MAX_SCALE}
                          numberOfLines={1}
                          style={{
                            fontSize: u(17),
                            fontWeight: '600',
                            color: mark === 'off' ? colors.inkMuted : colors.ink,
                          }}
                        >
                          {x.title || t`Công việc`}
                        </Text>
                        <Text
                          maxFontSizeMultiplier={MAX_SCALE}
                          numberOfLines={1}
                          style={{ fontSize: u(13), color: colors.inkMuted }}
                        >
                          <Text
                            style={
                              mark === 'late'
                                ? { color: colors.danger, fontWeight: '600' }
                                : mark === 'redo'
                                  ? { color: '#c2410c', fontWeight: '600' }
                                  : mark === 'done' || mark === 'wait'
                                    ? { color: colors.brandInk, fontWeight: '500' }
                                    : null
                            }
                          >
                            {text}
                          </Text>
                          {barn ? ` · ${barn}` : ''}
                        </Text>
                      </View>
                      <MarkIcon mark={mark} size={u(26)} />
                    </Pressable>
                  );
                })}
              </View>
            ) : (
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ paddingVertical: u(22), fontSize: u(15), color: colors.inkMuted }}
              >
                {t`Không có việc ngày này`}
              </Text>
            )}
          </>
        ) : (
          <WorkDataNotice status={status} onRetry={() => void refetch()} />
        )}
      </ScrollView>
    </View>
  );
}

/**
 * One day: a 38px circle as on the home week strip. Picked black with a white number, today's number green, a late
 * day's number glowing red, a done day ticked in green under it; days without work in grey.
 */
function DayCell({
  day,
  state,
  today,
  selected,
  onPress,
  lateLabel,
  doneLabel,
}: {
  day: string;
  state: DayState | undefined;
  today: boolean;
  selected: boolean;
  onPress: () => void;
  lateLabel: string;
  doneLabel: string;
}) {
  const { u } = useDesign();
  const done = state === 'done';
  const late = state === 'late';
  const number = Number(day.slice(8, 10));
  const size = u(38);
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ selected }}
      accessibilityLabel={`${number}${late ? `, ${lateLabel}` : done ? `, ${doneLabel}` : ''}`}
      onPress={onPress}
      hitSlop={2}
      style={{ alignItems: 'center', height: size + u(12) }}
    >
      <View
        style={{
          width: size,
          height: size,
          borderRadius: size / 2,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: selected ? '#111412' : 'transparent',
        }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(17),
            fontWeight: selected || today || late ? '700' : state ? '600' : '400',
            fontVariant: ['tabular-nums'],
            color: selected
              ? late
                ? '#ff8a8a'
                : '#ffffff'
              : late
                ? colors.danger
                : today
                  ? colors.brand
                  : state
                    ? colors.ink
                    : '#9aa09c',
            ...(late
              ? {
                  textShadowColor: 'rgba(239, 68, 68, 0.55)',
                  textShadowOffset: { width: 0, height: 0 },
                  textShadowRadius: u(8),
                }
              : null),
          }}
        >
          {number}
        </Text>
      </View>
      {done ? (
        <Check size={u(11)} strokeWidth={3.2} color={colors.brand} style={{ marginTop: u(1) }} />
      ) : null}
    </Pressable>
  );
}

/** A task's state at the end of its row: done tick, handed in clock, sent back, late or called off cross, still open ring. */
function MarkIcon({ mark, size }: { mark: Mark; size: number }) {
  const inner = Math.round(size * 0.55);
  const ring = (color: string, fill?: string) => ({
    width: size,
    height: size,
    borderRadius: size / 2,
    alignItems: 'center' as const,
    justifyContent: 'center' as const,
    borderWidth: fill ? 0 : 1.75,
    borderColor: color,
    backgroundColor: fill ?? 'transparent',
  });
  switch (mark) {
    case 'done':
      return (
        <View style={ring(colors.brand, colors.brand)}>
          <Check size={inner} strokeWidth={3} color="#ffffff" />
        </View>
      );
    case 'wait':
      return (
        <View style={ring(colors.brand)}>
          <Clock size={inner} strokeWidth={2.4} color={colors.brand} />
        </View>
      );
    case 'redo':
      return (
        <View style={ring('#c2410c')}>
          <RotateCcw size={inner} strokeWidth={2.4} color="#c2410c" />
        </View>
      );
    case 'late':
      return (
        <View style={ring(colors.danger)}>
          <X size={inner} strokeWidth={2.6} color={colors.danger} />
        </View>
      );
    case 'off':
      return (
        <View style={ring(colors.lineStrong)}>
          <X size={inner} strokeWidth={2.4} color={colors.inkMuted} />
        </View>
      );
    default:
      return <View style={ring(colors.lineStrong)} />;
  }
}
