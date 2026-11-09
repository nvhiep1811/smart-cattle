import { ChevronRight, Cloud, CloudRain, CloudSun, Sun, Wind } from 'lucide-react-native';
import { Pressable, Text, View } from 'react-native';
import { colors, MAX_SCALE, type, useDesign } from '@/theme';
import type { DayWeather } from '../types';

interface WeekCalendarStripProps {
  monthTitle: string;
  workedDays: number;
  totalDays: number;
  workedDaysLabel?: string;
  allMonthLabel?: string;
  days: DayWeather[];
  onSelectDay?: (day: DayWeather) => void;
  onViewMonth?: () => void;
}

export function WeekCalendarStrip({
  monthTitle,
  workedDays,
  totalDays,
  workedDaysLabel,
  allMonthLabel = 'Cả tháng',
  days,
  onSelectDay,
  onViewMonth,
}: WeekCalendarStripProps) {
  const { u } = useDesign();

  const renderWeatherIcon = (icon: DayWeather['weatherIcon'], size: number) => {
    switch (icon) {
      case 'sun':
        return <Sun size={size} color="#eab308" strokeWidth={2} />;
      case 'sun-cloud':
        return <CloudSun size={size} color="#ca8a04" strokeWidth={2} />;
      case 'rain':
        return <CloudRain size={size} color="#0284c7" strokeWidth={2} />;
      case 'cloud':
        return <Cloud size={size} color="#71717a" strokeWidth={2} />;
      case 'wind':
        return <Wind size={size} color="#94a3b8" strokeWidth={2} />;
    }
  };

  return (
    <View style={{ marginTop: u(14), marginBottom: u(8) }}>
      {/* Top Header: Tháng 10 · 2/22 ngày công & Cả tháng > */}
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
              type(u, 16, 20),
              {
                fontWeight: '700',
                color: colors.ink,
              },
            ]}
          >
            {monthTitle}
          </Text>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              type(u, 14, 20),
              {
                color: colors.inkSoft,
                marginLeft: u(4),
              },
            ]}
          >
            · {workedDaysLabel || `${workedDays}/${totalDays} ngày công`}
          </Text>
        </View>

        <Pressable
          accessibilityRole="button"
          accessibilityLabel={allMonthLabel}
          hitSlop={8}
          onPress={onViewMonth}
          style={{ flexDirection: 'row', alignItems: 'center', gap: u(2) }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(14),
              fontWeight: '700',
              color: colors.brandInk,
            }}
          >
            {allMonthLabel}
          </Text>
          <ChevronRight size={u(16)} strokeWidth={2.5} color={colors.brandInk} />
        </Pressable>
      </View>

      {/* 7 Days of the Week */}
      <View
        style={{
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

          return (
            <Pressable
              key={`${item.dayOfWeek}-${item.dayNumber}-${idx}`}
              accessibilityRole="button"
              accessibilityLabel={`${item.dayOfWeek} ngày ${item.dayNumber}`}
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
                {item.dayOfWeek}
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
                    color: isSelected ? '#ffffff' : isFaint ? '#cbd5e1' : colors.ink,
                  }}
                >
                  {item.dayNumber}
                </Text>
              </View>

              {/* Weather Forecast below Day: Icon + Temp */}
              <View
                style={{
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(2),
                  marginTop: u(2),
                }}
              >
                {renderWeatherIcon(item.weatherIcon, u(13))}
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(11),
                    fontWeight: '600',
                    color: isFaint ? '#cbd5e1' : colors.inkSoft,
                  }}
                >
                  {item.tempCelsius}°
                </Text>
              </View>
            </Pressable>
          );
        })}
      </View>
    </View>
  );
}
