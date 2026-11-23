import { StatusBar } from 'expo-status-bar';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { AppState, RefreshControl, ScrollView, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { msg } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { AssistantSheet } from '@/features/assistant';
import { useI18n } from '@/i18n';
import { colors, useDesign } from '@/theme';
import { SolarShiftArc } from '../components/SolarShiftArc';
import { WeekCalendarStrip } from '../components/WeekCalendarStrip';
import { UpcomingTaskList } from '../components/UpcomingTaskList';
import type { WorkStatusView } from '../components/WorkStatusPill';
import { workClock } from '../utils/workClock';
import { SmartMascotBubble } from '../components/SmartMascotBubble';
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
  const insets = useSafeAreaInsets();
  const { u, width } = useDesign();
  const { format } = useI18n();
  const { t } = useLingui();

  const [today, setToday] = useState<Date>(() => new Date());
  const [selectedDate, setSelectedDate] = useState<Date>(() => new Date());

  // Listen for AppState changes (e.g. background to active) and periodic interval to detect midnight date rollover
  useEffect(() => {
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
      }
    });

    const timer = setInterval(checkDateRoll, 10_000);

    return () => {
      sub.remove();
      clearInterval(timer);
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
    isRefetching,
    refetch,
  } = useWorkTasks(selectedDate);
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
    const now = new Date();
    setToday(now);
    setSelectedDate(now);
    await refetch();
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
    if (tasks.length === 0) {
      return `${isToday ? 'Hôm nay' : `Ngày ${format.date(selectedDate, 'dateShort')}`} chưa có lịch công việc được giao.`;
    }
    if (remainingTasksCount === 0) {
      return `Xuất sắc! Bạn đã hoàn thành toàn bộ công việc ${dayName}.`;
    }
    return `Còn ${remainingTasksCount} công việc cần hoàn thành ${isToday ? 'trong ca hôm nay' : dayName}.`;
  }, [tasks.length, remainingTasksCount, isToday, dayName, format, selectedDate]);

  // The cow opens the worker's assistant, greeting with the day's reminder.
  const [assistantOpen, setAssistantOpen] = useState(false);
  const handlePressMascot = useCallback(() => setAssistantOpen(true), []);
  const closeAssistant = useCallback(() => setAssistantOpen(false), []);

  // "Tháng 11" / "November", straight from Intl, so no translation is needed.
  const monthLabel = format.date(selectedDate, 'month');
  const monthTitle = monthLabel.charAt(0).toUpperCase() + monthLabel.slice(1);
  const workedCount = tasks.filter((task) => task.status === 'COMPLETED').length;
  const totalCount = tasks.length;

  // Max width constraint for iPad and large tablet screens
  const isTablet = width > 540;
  const containerMaxWidth = isTablet ? 500 : undefined;

  return (
    <View style={{ flex: 1, backgroundColor: colors.ground }}>
      <StatusBar style="dark" />

      {/* 1. Top Fixed Header: User Presence, Dark Mode, Language Switcher */}

      <ScrollView
        contentContainerStyle={{
          paddingTop: u(6),
          paddingBottom: Math.max(insets.bottom, u(24)) + u(72),
          paddingHorizontal: u(16),
          maxWidth: containerMaxWidth,
          width: '100%',
          alignSelf: 'center',
        }}
        showsVerticalScrollIndicator={false}
        bounces={true}
        refreshControl={
          <RefreshControl refreshing={isRefetching} onRefresh={() => void handleRefresh()} />
        }
      >
        {/* 2. Week Calendar Strip (Dynamic based on current week) */}
        <WeekCalendarStrip
          monthTitle={monthTitle}
          workedDays={tasks.filter((t) => t.status === 'COMPLETED').length}
          totalDays={tasks.length}
          workedDaysLabel={t`${workedCount}/${totalCount} ngày công`}
          allMonthLabel={t`Lịch tháng`}
          weekOffset={weekOffset}
          weekDays={weekDays}
          onWeekChange={handleWeekChange}
          onSelectDay={handleSelectDay}
          onViewMonth={openMonth}
        />

        {/* 3. Hero Dashboard: Solar Shift Arc & Realtime Celestial Movement */}
        <SolarShiftArc
          remainingTasksCount={remainingTasksCount}
          remainingLabel={t`còn lại`}
          allDoneLabel={t`xong hết`}
          activeTask={activeTask}
          items={timelineItems}
          currentTimeStr="realtime"
          shiftStartStr="6:00"
          shiftEndStr="18:00"
          onPressActiveTask={handlePressActiveTask}
          workStatus={workStatus}
          sun={sun}
        />

        {/* 4. Upcoming Task Schedule List with Action Icons & Barn Badges */}
        <UpcomingTaskList
          tasks={upcomingDailyTasks}
          title={t`Tiếp theo`}
          historyLabel={t`Lịch sử`}
          onSelectTask={handleSelectUpcomingTask}
          onViewHistory={() => router.push('/history')}
        />

        {/* 5. The day's work taken up and still open: being done, or waiting for the owner. Done work is in Lịch sử. */}
        <UpcomingTaskList
          tasks={pendingDailyTasks}
          title={t`Đang làm · đã nộp`}
          emptyText={null}
          onSelectTask={handleSelectUpcomingTask}
        />
      </ScrollView>

      {/* 5. Floating Smart Cattle AI Mascot & Contextual Tooltip */}
      <SmartMascotBubble
        message={mascotMessage}
        badgeCount={remainingTasksCount > 0 ? 1 : 0}
        onPressMascot={handlePressMascot}
        onPressBubble={handlePressMascot}
      />
      <AssistantSheet open={assistantOpen} onClose={closeAssistant} greeting={mascotMessage} />
    </View>
  );
}
