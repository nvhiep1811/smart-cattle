import { useLingui } from '@lingui/react/macro';
import { router, useFocusEffect } from 'expo-router';
import { ChevronRight } from 'lucide-react-native';
import { useCallback, useMemo } from 'react';
import { Pressable, Text, View } from 'react-native';
import { useProfile } from '@/features/auth';
import { useMyPoints } from '@/features/health';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { summarizePoints } from '../utils/pointsView';

const signed = (n: number) => (n > 0 ? `+${n}` : String(n));

/**
 * Clean SmartCattle summary card for monthly points on Profile:
 * plain typography (no colored status pills) + a hairline-separated "Xem chi tiết" action row.
 */
export function ProfilePoints() {
  const { t } = useLingui();
  const { u } = useDesign();
  const { membershipId } = useProfile();
  const now = new Date();
  const monthNum = now.getMonth() + 1;
  const month = `${now.getFullYear()}-${String(monthNum).padStart(2, '0')}`;
  const { data: mine, refetch } = useMyPoints(month, membershipId);

  // Tabs keeps Profile mounted: refresh monthly points whenever the worker returns to Profile.
  useFocusEffect(
    useCallback(() => {
      if (membershipId) void refetch();
    }, [membershipId, refetch]),
  );

  const lines = useMemo(() => mine?.lines ?? [], [mine?.lines]);
  const summary = useMemo(() => summarizePoints(lines), [lines]);
  const total = mine?.total ?? summary.total;

  const summaryParts: { text: string; tone: 'danger' | 'brand' | 'muted' }[] = [];
  if (summary.overdueCount > 0) {
    summaryParts.push({ text: t`${summary.overdueCount} việc quá hạn`, tone: 'danger' });
  }
  if (summary.earned > 0) {
    summaryParts.push({ text: t`Cộng +${summary.earned}`, tone: 'brand' });
  }
  if (summary.deducted < 0) {
    summaryParts.push({ text: t`Trừ ${summary.deducted}`, tone: 'muted' });
  }

  return (
    <View
      style={{
        backgroundColor: '#ffffff',
        borderRadius: u(20),
        borderWidth: 1,
        borderColor: '#eef0ee',
        overflow: 'hidden',
      }}
    >
      <View
        style={{
          paddingHorizontal: u(16),
          paddingVertical: u(16),
          flexDirection: 'row',
          alignItems: 'center',
          justifyContent: 'space-between',
          gap: u(12),
        }}
      >
        <View style={{ flex: 1, minWidth: 0, gap: u(4) }}>
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{
              fontSize: u(12),
              fontWeight: '600',
              color: colors.inkMuted,
              textTransform: 'uppercase',
              letterSpacing: 0.3,
            }}
          >
            {t`Điểm tháng ${monthNum}`}
          </Text>

          {lines.length === 0 ? (
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{ fontSize: u(14), color: colors.inkMuted }}
            >
              {t`Chưa có phát sinh tháng này`}
            </Text>
          ) : (
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              numberOfLines={2}
              style={{ fontSize: u(14), color: colors.inkSoft }}
            >
              {summaryParts.map((part, idx) => (
                <Text
                  key={part.text}
                  style={{
                    color:
                      part.tone === 'danger'
                        ? colors.danger
                        : part.tone === 'brand'
                          ? colors.brandInk
                          : colors.inkMuted,
                    fontWeight: part.tone === 'muted' ? '400' : '500',
                  }}
                >
                  {idx > 0 ? ' · ' : ''}
                  {part.text}
                </Text>
              ))}
            </Text>
          )}
        </View>

        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(30),
            fontWeight: '700',
            letterSpacing: -0.8,
            color: total < 0 ? colors.danger : total > 0 ? colors.brand : colors.ink,
            fontVariant: ['tabular-nums'],
          }}
        >
          {signed(total)}
        </Text>
      </View>

      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t`Xem chi tiết điểm tháng ${monthNum}`}
        onPress={() => router.push('/points')}
        cssInterop={false}
        style={({ pressed }) => ({
          flexDirection: 'row',
          alignItems: 'center',
          justifyContent: 'space-between',
          paddingHorizontal: u(16),
          paddingVertical: u(13),
          borderTopWidth: 1,
          borderTopColor: '#f1f3f1',
          backgroundColor: pressed ? '#f6f8f6' : '#ffffff',
        })}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ fontSize: u(14), fontWeight: '600', color: colors.brandDeep }}
        >
          {t`Xem chi tiết`}
        </Text>
        <ChevronRight size={u(18)} strokeWidth={2} color={colors.brandDeep} />
      </Pressable>
    </View>
  );
}
