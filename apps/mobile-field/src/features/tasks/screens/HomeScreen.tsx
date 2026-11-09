import { StatusBar } from 'expo-status-bar';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { Alert, AppState, RefreshControl, ScrollView, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { useProfile } from '@/features/auth';
import { msg } from '@lingui/core/macro';
import { useLingui } from '@lingui/react/macro';
import { useI18n } from '@/i18n';
import { useUnreadCount } from '@/features/notifications';
import { colors, useDesign } from '@/theme';
import { SolarShiftArc } from '../components/SolarShiftArc';
import { TaskHeader } from '../components/TaskHeader';
import { WeekCalendarStrip } from '../components/WeekCalendarStrip';
import { UpcomingTaskList } from '../components/UpcomingTaskList';
import type { WorkStatusView } from '../components/WorkStatusPill';
import { workClock } from '../utils/workClock';
import { SmartMascotBubble } from '../components/SmartMascotBubble';
import { buildCurrentWeekDays } from '../utils/calendar';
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
  const { locale, toggleLocale, format } = useI18n();
  const { t } = useLingui();
  const unread = useUnreadCount();

  let profileName = 'Nhân viên';
  try {
    const profile = useProfile();
    if (profile?.displayName) {
      profileName = profile.displayName;
    } else if (profile?.username) {
      profileName = profile.username;
    }
  } catch {
    // If running outside session context or during preview
  }

  // Calculate initials (e.g. "Lê Thị Mai" -> "LM", "demo_worker" -> "DW")
  const getInitials = (name: string) => {
    const parts = name.trim().split(/\s+/);
    if (parts.length >= 2) {
      return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
    }
    return (name.slice(0, 2) || 'NV').toUpperCase();
  };

  const [today, setToday] = useState<Date>(() => new Date());
  const [selectedDate, setSelectedDate] = useState<Date>(() => new Date());
  const [isDarkMode, setIsDarkMode] = useState(false);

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

  const days = useMemo(() => buildCurrentWeekDays(today, selectedDate), [today, selectedDate]);

  const handlePressProfile = useCallback(() => {
    router.push('/me');
  }, []);

  // Real database tasks query for the selected date
  const {
    tasks,
    remainingTasksCount,
    activeTask,
    timelineItems,
    upcomingDailyTasks,
    isRefetching,
    refetch,
  } = useWorkTasks(selectedDate);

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

  const handleSelectUpcomingTask = useCallback((task: DailyTaskItem) => {
    router.push(`/task/${task.id}`);
  }, []);

  const mascotMessage = useMemo(() => {
    if (tasks.length === 0) {
      return 'Hôm nay chưa có lịch công việc được giao.';
    }
    if (remainingTasksCount === 0) {
      return 'Xuất sắc! Bạn đã hoàn thành toàn bộ công việc hôm nay.';
    }
    return `Còn ${remainingTasksCount} công việc cần hoàn thành trong ca hôm nay.`;
  }, [tasks.length, remainingTasksCount]);

  const handlePressMascot = useCallback(() => {
    Alert.alert('Trợ lý SmartCattle', mascotMessage, [{ text: 'Đã hiểu' }]);
  }, [mascotMessage]);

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

      {/* 1. Top Fixed Header: User Presence, Dark Mode, Language Switcher with Subtle Divider & Shadow */}
      <View
        style={{
          backgroundColor: '#ffffff',
          paddingTop: insets.top + u(6),
          paddingBottom: u(10),
          paddingHorizontal: u(16),
          borderBottomWidth: 1,
          borderBottomColor: 'rgba(0, 0, 0, 0.06)',
          shadowColor: '#000000',
          shadowOffset: { width: 0, height: 2 },
          shadowOpacity: 0.04,
          shadowRadius: 3,
          elevation: 2,
          zIndex: 50,
        }}
      >
        <View
          style={{
            maxWidth: containerMaxWidth,
            width: '100%',
            alignSelf: 'center',
          }}
        >
          <TaskHeader
            displayName={profileName}
            initials={getInitials(profileName)}
            avatarTone={colors.brand}
            isOnline={true}
            isDark={isDarkMode}
            languageCode={locale.toUpperCase()}
            onPressProfile={handlePressProfile}
            onToggleTheme={() => setIsDarkMode((prev) => !prev)}
            onSwitchLanguage={toggleLocale}
            unread={unread}
            onBell={() => router.push('/bell')}
          />
        </View>
      </View>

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
          allMonthLabel={t`Cả tháng`}
          days={days}
          onSelectDay={handleSelectDay}
          onViewMonth={() => {
            Alert.alert(monthTitle, t`Xem cả tháng`);
          }}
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
          onViewHistory={() => {
            Alert.alert(t`Lịch sử`, t`Xem cả tháng`);
          }}
        />
      </ScrollView>

      {/* 5. Floating Smart Cattle AI Mascot & Contextual Tooltip */}
      <SmartMascotBubble
        message={mascotMessage}
        badgeCount={remainingTasksCount > 0 ? 1 : 0}
        onPressMascot={handlePressMascot}
        onPressBubble={handlePressMascot}
      />
    </View>
  );
}
