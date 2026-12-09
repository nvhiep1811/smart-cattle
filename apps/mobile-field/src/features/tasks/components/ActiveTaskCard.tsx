import { ArrowRight } from 'lucide-react-native';
import { useLingui } from '@lingui/react/macro';
import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme';
import type { ActiveShiftTask } from '../types';

interface ActiveTaskCardProps {
  task: ActiveShiftTask;
  onPressAction?: () => void;
}

export function ActiveTaskCard({ task, onPressAction }: ActiveTaskCardProps) {
  const { t } = useLingui();
  const { u } = useDesign();
  const btnSize = u(44);

  const isCompleted = task.completedCount >= task.totalCount && task.totalCount > 0;
  const isUrgent = task.isUrgent;

  // Badge kicker color: brown/amber for in-progress (#854d0e), green for completed (#166534), red for urgent (#b91c1c)
  const badgeColor =
    task.badgeColor || (isUrgent ? '#b91c1c' : isCompleted ? '#166534' : '#854d0e');
  const statusLabel = {
    'ĐÃ XONG': t`ĐÃ XONG`,
    'ĐANG LÀM': t`ĐANG LÀM`,
    'TIẾP THEO': t`TIẾP THEO`,
    'CHỜ DUYỆT': t`CHỜ DUYỆT`,
    'CẦN LÀM LẠI': t`CẦN LÀM LẠI`,
  };
  const badge = task.badgeText;

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t`Mở công việc ${task.title}`}
      onPress={onPressAction}
      cssInterop={false}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'space-between',
        backgroundColor: '#eff2eb', // Warm ivory-sage cream matching Image 4
        borderRadius: u(28),
        paddingHorizontal: u(18),
        paddingVertical: u(13),
        borderWidth: 1,
        borderColor: 'rgba(0, 0, 0, 0.04)',
        shadowColor: '#000000',
        shadowOpacity: 0.1,
        shadowRadius: u(12),
        shadowOffset: { width: 0, height: u(4) },
        elevation: 4,
        opacity: pressed ? 0.92 : 1,
      })}
    >
      {/* Left: Status kicker (ĐANG LÀM) + Ratio (18/27) */}
      <View style={{ alignItems: 'flex-start', minWidth: u(68) }}>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(11),
            fontWeight: '600',
            color: badgeColor,
            letterSpacing: 0.5,
            textTransform: 'uppercase',
          }}
        >
          {badge && Object.hasOwn(statusLabel, badge)
            ? statusLabel[badge as keyof typeof statusLabel]
            : badge || (isCompleted ? statusLabel['ĐÃ XONG'] : statusLabel['ĐANG LÀM'])}
        </Text>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(22),
            fontWeight: '700',
            color: '#111827',
            marginTop: u(1),
            letterSpacing: -0.6,
          }}
        >
          {task.ratioText || `${task.completedCount}/${task.totalCount}`}
        </Text>
      </View>

      {/* Middle: Title, Progress Bar, Subtitle */}
      <View style={{ flex: 1, marginHorizontal: u(12) }}>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(17),
            fontWeight: '600',
            color: '#111827',
            letterSpacing: -0.2,
          }}
        >
          {task.title}
        </Text>

        {/* Custom Progress Bar matching Image 4 */}
        <View
          style={{
            height: u(4.5),
            borderRadius: u(2.5),
            backgroundColor: '#d5ded7', // Soft sage track
            overflow: 'hidden',
            marginVertical: u(5),
          }}
        >
          <View
            style={{
              height: '100%',
              width: `${Math.min(100, Math.max(0, task.progressPercent))}%`,
              backgroundColor: colors.brand,
              borderRadius: u(2.5),
            }}
          />
        </View>

        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(13),
            fontWeight: '500',
            color: '#52525b',
          }}
        >
          {task.targetInfo}
        </Text>
      </View>

      {/* Right: Circular CTA Indicator [ -> ] */}
      <View
        style={{
          width: Math.max(44, btnSize),
          height: Math.max(44, btnSize),
          borderRadius: Math.max(22, btnSize / 2),
          backgroundColor: colors.brand,
          alignItems: 'center',
          justifyContent: 'center',
          shadowColor: colors.brand,
          shadowOpacity: 0.35,
          shadowRadius: u(6),
          shadowOffset: { width: 0, height: u(3) },
          elevation: 3,
        }}
      >
        <ArrowRight size={u(20)} color="#ffffff" strokeWidth={2.5} />
      </View>
    </Pressable>
  );
}
