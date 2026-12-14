import { useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import {
  AppState,
  Pressable,
  RefreshControl,
  ScrollView,
  type ScrollViewInstance,
  View,
} from 'react-native';
import { router, useFocusEffect } from 'expo-router';
import { Mascot } from '@/features/assistant/components/Turns';
import { onlineManager, useQueryClient } from '@tanstack/react-query';
import { msg } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { GuideTarget, useGuideRef } from '@/components';
import { useProfile } from '@/features/auth';
import { useI18n } from '@/i18n';
import { setTodayTasksContext } from '@/lib/assistantContext';
import { AssistantLauncher } from '@/lib/assistantLauncher';
import { withTimeout } from '@/lib/timeout';
import { probeNow, requestFarmSync } from '@/sync';
import { colors, useDesign } from '@/theme';
import { subscribeTabScrollToTop } from '@/utils/tabScrollToTop';
import { SolarShiftArc } from '../components/SolarShiftArc';
import { WeekCalendarStrip } from '../components/WeekCalendarStrip';
import { UpcomingTaskList } from '../components/UpcomingTaskList';
import type { WorkStatusView } from '../components/WorkStatusPill';
import { workClock } from '../utils/workClock';
import { collapseMascotBubble, setMascotReminder } from '../utils/mascotBridge';
import { addDays, buildCurrentWeekDays, startOfWeek, weeksBetween } from '../utils/calendar';
import { useSunTimes, useWorkSchedule, useWorkTasks } from '../hooks';
import type { DailyTaskItem, DayWeather } from '../types';

const CLOCK_TITLE = {
  beforeWork: msg`Tới giờ làm`,
  soonWork: msg`Sắp đến giờ làm`,
  soonBreak: msg`Sắp đến giờ nghỉ`,
  soonEnd: msg`Sắp hết giờ làm`,
  working: msg`Trong giờ làm`,
  onBreak: msg`Trong giờ nghỉ`,
  afterWork: msg`Đã hết giờ làm`,
} as const;

/**
 * "Việc hôm nay" - Daily Tasks & Shift Dashboard for Field Workers.
 * Fully driven by real database work_tasks and dynamic calendar.
 */
export function HomeScreen() {
  const openAssistant = useContext(AssistantLauncher);
  const { u, width } = useDesign();
  const { format, locale } = useI18n();
  const { t } = useLingui();
  const guideRef = useGuideRef();
  const { farmId } = useProfile();
  const queryClient = useQueryClient();
  const scrollRef = useRef<ScrollViewInstance>(null);

  useEffect(
    () =>
      subscribeTabScrollToTop('home', () => {
        scrollRef.current?.scrollTo({ y: 0, animated: true });
      }),
    [],
  );

  // Tabs keeps HomeScreen mounted: revalidate today's tasks when returning from another tab/screen
  // (skip initial mount focus since login prefetch or useWorkTasks already owns the first load).
  const firstFocusRef = useRef(true);
  useFocusEffect(
    useCallback(() => {
      if (firstFocusRef.current) {
        firstFocusRef.current = false;
        return;
      }
      if (!farmId) return;
      void queryClient.refetchQueries(
        { queryKey: ['work-tasks', farmId, 'today'], type: 'active' },
        { cancelRefetch: false },
      );
    }, [farmId, queryClient]),
  );

  const [today, setToday] = useState<Date>(() => new Date());
  const [selectedDate, setSelectedDate] = useState<Date>(() => new Date());

  // Listen for AppState changes and schedule a single timer for midnight instead of waking JS every 10s.
  useEffect(() => {
    let midnightTimer: ReturnType<typeof setTimeout> | null = null;

    const scheduleMidnight = () => {
      if (midnightTimer) clearTimeout(midnightTimer);
      const now = new Date();
      const nextMidnight = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1, 0, 0, 1);
      const delay = Math.max(1000, nextMidnight.getTime() - now.getTime());
      midnightTimer = setTimeout(() => {
        checkDateRoll();
        scheduleMidnight();
      }, delay);
    };

    const checkDateRoll = () => {
      const now = new Date();
      setToday((prev) => {
        if (
          now.getDate() !== prev.getDate() ||
          now.getMonth() !== prev.getMonth() ||
          now.getFullYear() !== prev.getFullYear()
        ) {
          // If the user had today selected, auto-advance selectedDate to the new today
          setSelectedDate((sel) => {
            if (
              sel.getDate() === prev.getDate() &&
              sel.getMonth() === prev.getMonth() &&
              sel.getFullYear() === prev.getFullYear()
            ) {
              return now;
            }
            return sel;
          });
          return now;
        }
        return prev;
      });
    };

    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        checkDateRoll();
        scheduleMidnight();
      }
    });

    scheduleMidnight();

    return () => {
      sub.remove();
      if (midnightTimer) clearTimeout(midnightTimer);
    };
  }, []);

  // Real database tasks query for the selected date
  const {
    tasks,
    remainingTasksCount,
    activeTask,
    timelineItems,
    upcomingDailyTasks,
    pendingDailyTasks,
    lateDays,
    isInitialLoading,
    isError,
    refetch,
  } = useWorkTasks(selectedDate);
  const [manualRefreshing, setManualRefreshing] = useState(false);
  // The strip shows the selected day's week; swiping pages whole weeks from this one.
  const weekOffset = weeksBetween(today, selectedDate);
  const weekDays = useCallback(
    (offset: number) =>
      buildCurrentWeekDays(today, selectedDate, addDays(startOfWeek(today), offset * 7)).map(
        (d) => ({
          ...d,
          late: !!d.date && lateDays.has(d.date),
        }),
      ),
    [today, selectedDate, lateDays],
  );
  // Another week keeps the same weekday selected, except the current week, which comes back to today.
  const handleWeekChange = useCallback(
    (offset: number) => {
      setSelectedDate((sel) =>
        offset === 0 ? today : addDays(sel, (offset - weeksBetween(today, sel)) * 7),
      );
    },
    [today],
  );

  const handleSelectDay = useCallback((selectedDay: DayWeather) => {
    if (selectedDay.fullDate) {
      setSelectedDate(selectedDay.fullDate);
    }
  }, []);

  const handleRefresh = useCallback(async () => {
    setManualRefreshing(true);
    try {
      const now = new Date();
      setToday(now);
      setSelectedDate(now);
      // If currently offline, probe once (max 2.5s) instead of letting a paused query hang the spinner forever.
      const reachable = onlineManager.isOnline() ? true : await probeNow();
      if (!reachable) return;
      // Fire background sync without blocking the UI spinner; bound foreground refresh to 4s max.
      void requestFarmSync('MANUAL_REFRESH');
      await withTimeout(refetch(), 4000, undefined, 'Home refresh');
    } finally {
      setManualRefreshing(false);
    }
  }, [refetch]);

  const workSchedule = useWorkSchedule();
  const sun = useSunTimes();
  const workStatus = useCallback(
    (nowMinutes: number): WorkStatusView | null => {
      if (!workSchedule) return null;
      const clock = workClock(nowMinutes, workSchedule);
      const title = t(CLOCK_TITLE[clock.kind]);
      if (!('minutes' in clock)) return { kind: clock.kind, title };
      const h = Math.floor(clock.minutes / 60);
      const m = clock.minutes % 60;
      const time = [h ? t`${h} giờ` : '', m ? t`${m} phút` : ''].filter(Boolean).join(' ');
      return { kind: clock.kind, title, detail: t`còn ${time}` };
    },
    [t, workSchedule],
  );

  // A task opens its run screen: what to hand in, then start and finish it there.
  const handlePressActiveTask = useCallback(() => {
    if (activeTask) router.push(`/task/${activeTask.id}`);
  }, [activeTask]);

  // Quick entry for "Việc khác": capture evidence photo + note and send to owner for +1 pt approval.
  const openOtherWork = useCallback(() => {
    router.push({
      pathname: '/self',
      params: { taskType: 'other', title: 'Việc khác' },
    });
  }, []);

  // The month calendar (with the picked day's work under it) is also where past work is looked back on.
  const openMonth = useCallback(() => {
    const d = selectedDate;
    const day = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    router.push({ pathname: '/month', params: { d: day } });
  }, [selectedDate]);

  const handleSelectUpcomingTask = useCallback((task: DailyTaskItem) => {
    router.push(`/task/${task.id}`);
  }, []);

  const isToday = selectedDate.toDateString() === today.toDateString();
  const dayName = isToday ? 'hôm nay' : `ngày ${format.date(selectedDate, 'dateShort')}`;
  const mascotMessage = useMemo(() => {
    if (isInitialLoading) {
      return t`Đang tải…`;
    }
    if (isError && tasks.length === 0) {
      return t`Chưa tải được lịch hôm nay. Kéo xuống để thử lại.`;
    }
    if (locale === 'en') {
      const when = isToday ? 'today' : `on ${format.date(selectedDate, 'dateShort')}`;
      if (!tasks.length) return `You have no tasks assigned ${when}.`;
      if (!remainingTasksCount)
        return `You’ve completed all your tasks for ${isToday ? 'today' : format.date(selectedDate, 'dateShort')}.`;
      return `You have ${remainingTasksCount} ${remainingTasksCount === 1 ? 'task' : 'tasks'} left ${when}.`;
    }
    if (tasks.length === 0) {
      return `${isToday ? 'Hôm nay' : `Ngày ${format.date(selectedDate, 'dateShort')}`} chưa có lịch công việc được giao.`;
    }
    if (remainingTasksCount === 0) {
      return `Xuất sắc! Bạn đã hoàn thành toàn bộ công việc ${dayName}.`;
    }
    return `Còn ${remainingTasksCount} công việc cần hoàn thành ${isToday ? 'trong ca hôm nay' : dayName}.`;
  }, [
    isInitialLoading,
    isError,
    tasks.length,
    remainingTasksCount,
    isToday,
    dayName,
    locale,
    format,
    selectedDate,
    t,
  ]);

  // Publish the day's reminder to the persistent TabsLayout mascot (single launcher across lookup tabs).
  const scrolledDownRef = useRef(false);
  useEffect(() => {
    setMascotReminder({
      message: mascotMessage,
      suppress: isInitialLoading,
    });
  }, [mascotMessage, isInitialLoading]);
  useEffect(() => {
    if (!isToday) return;
    setTodayTasksContext(
      tasks.map((task) => ({
        id: task.id,
        title: task.title ?? '',
        sourceType: task.sourceType,
        status: task.status,
      })),
    );
  }, [isToday, tasks]);
  const handleScrollCollapse = useCallback(() => {
    collapseMascotBubble();
  }, []);

  // "Tháng 11" / "November", straight from Intl, so no translation is needed.
  const monthLabel = format.date(selectedDate, 'month');
  const monthTitle = monthLabel.charAt(0).toUpperCase() + monthLabel.slice(1);
  const workedCount = tasks.filter((task) => task.status === 'COMPLETED').length;
  const totalCount = tasks.length;

  // Max width constraint for iPad and large tablet screens
  const isTablet = width > 540;
  const containerMaxWidth = isTablet ? 500 : undefined;
  const launcherSize = 56;
  const launcherBottom = u(8);
  const launcherRight = u(16) + (containerMaxWidth ? (width - containerMaxWidth) / 2 : 0);

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      {/* 1. Top Fixed Header: User Presence, Language Switcher */}

      <ScrollView
        ref={scrollRef}
        style={{ flex: 1 }}
        contentContainerStyle={{
          paddingTop: u(6),
          paddingBottom: u(16) + (openAssistant ? launcherSize + launcherBottom : 0),
          paddingHorizontal: u(16),
          maxWidth: containerMaxWidth,
          width: '100%',
          alignSelf: 'center',
        }}
        showsVerticalScrollIndicator={false}
        showsHorizontalScrollIndicator={false}
        directionalLockEnabled
        alwaysBounceHorizontal={false}
        bounces={true}
        onScrollBeginDrag={handleScrollCollapse}
        scrollEventThrottle={120}
        onScroll={(e) => {
          const past = e.nativeEvent.contentOffset.y > 4;
          if (past && !scrolledDownRef.current) {
            scrolledDownRef.current = true;
            handleScrollCollapse();
          } else if (!past) {
            scrolledDownRef.current = false;
          }
        }}
        refreshControl={
          <RefreshControl refreshing={manualRefreshing} onRefresh={() => void handleRefresh()} />
        }
      >
        {/* 2. Week Calendar Strip (Dynamic based on current week) */}
        <GuideTarget name="home.week">
          <WeekCalendarStrip
            monthTitle={monthTitle}
            workedDays={tasks.filter((t) => t.status === 'COMPLETED').length}
            totalDays={tasks.length}
            workedDaysLabel={t`${workedCount}/${totalCount} việc hôm nay`}
            allMonthLabel={t`Lịch tháng`}
            weekOffset={weekOffset}
            weekDays={weekDays}
            onWeekChange={handleWeekChange}
            onSelectDay={handleSelectDay}
            onViewMonth={openMonth}
            onOtherWork={openOtherWork}
            otherWorkLabel={t`Việc khác`}
          />
        </GuideTarget>

        {/* 3. Hero Dashboard: Solar Shift Arc & Realtime Celestial Movement */}
        <GuideTarget name="home.arc">
          <SolarShiftArc
            remainingTasksCount={remainingTasksCount}
            remainingLabel={t`còn lại`}
            allDoneLabel={t`xong hết`}
            activeTask={activeTask}
            items={timelineItems}
            isLoading={isInitialLoading}
            currentTimeStr="realtime"
            shiftStartStr="6:00"
            shiftEndStr="18:00"
            onPressActiveTask={handlePressActiveTask}
            workStatus={workStatus}
            sun={sun}
          />
        </GuideTarget>

        {/* 4. Upcoming Task Schedule List with Action Icons & Barn Badges */}
        <GuideTarget name="home.next">
          <UpcomingTaskList
            tasks={upcomingDailyTasks}
            title={t`Tiếp theo`}
            historyLabel={t`Lịch sử`}
            emptyText={
              isInitialLoading
                ? t`Đang tải…`
                : isError && tasks.length === 0
                  ? t`Chưa tải được lịch hôm nay.`
                  : undefined
            }
            onRetry={isError && tasks.length === 0 ? () => void handleRefresh() : undefined}
            onSelectTask={handleSelectUpcomingTask}
            onViewHistory={() => router.push('/history')}
          />
        </GuideTarget>

        {/* 5. The day's work taken up and still open: being done, or waiting for the owner. Done work is in Lịch sử. */}
        <UpcomingTaskList
          tasks={pendingDailyTasks}
          title={t`Đang làm · đã nộp`}
          emptyText={null}
          onSelectTask={handleSelectUpcomingTask}
        />
      </ScrollView>

      {openAssistant ? (
        <Pressable
          ref={guideRef('home.assistant')}
          cssInterop={false}
          accessibilityRole="button"
          accessibilityLabel={t`Mở Trợ lý AI`}
          onPress={openAssistant}
          style={({ pressed }) => ({
            position: 'absolute',
            right: launcherRight,
            bottom: launcherBottom,
            opacity: pressed ? 0.72 : 1,
          })}
        >
          <Mascot size={launcherSize} />
        </Pressable>
      ) : null}
    </View>
  );
}
