import { Text, View } from 'react-native';
import { useProfile } from '@/features/auth';
import { useMyPoints } from '@/features/health';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

/**
 * My points this month (design: khẩn cấp và điểm nhân viên): one number, then the latest lines, each with its day, why
 * and the cow. Plus in green, minus in red; the owner's decisions and late work write them.
 */
export function ProfilePoints() {
  const { u } = useDesign();
  const { membershipId } = useProfile();
  const now = new Date();
  const month = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
  const mine = useMyPoints(month, membershipId).data;
  const total = mine?.total ?? 0;
  const lines = (mine?.lines ?? []).slice(0, 5);
  const signed = (n: number) => (n > 0 ? `+${n}` : String(n));
  return (
    <View style={{ backgroundColor: colors.fill, borderRadius: u(20), padding: u(16), gap: u(10) }}>
      <View
        style={{ flexDirection: 'row', alignItems: 'baseline', justifyContent: 'space-between' }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(12),
            fontWeight: '600',
            color: colors.inkMuted,
            textTransform: 'uppercase',
          }}
        >
          {`Điểm tháng ${now.getMonth() + 1}`}
        </Text>
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            fontSize: u(28),
            fontWeight: '700',
            letterSpacing: -0.6,
            color: total < 0 ? colors.danger : colors.ink,
            fontVariant: ['tabular-nums'],
          }}
        >
          {signed(total)}
        </Text>
      </View>
      {lines.length === 0 ? (
        <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(15), color: colors.inkMuted }}>
          Chưa có điểm tháng này
        </Text>
      ) : (
        lines.map((l) => (
          <View
            key={l.id}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(12),
              paddingTop: u(10),
              borderTopWidth: 1,
              borderTopColor: colors.line,
            }}
          >
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                width: u(44),
                fontSize: u(13),
                fontWeight: '400',
                color: colors.inkMuted,
                fontVariant: ['tabular-nums'],
              }}
            >
              {`${l.day.slice(8, 10)}/${l.day.slice(5, 7)}`}
            </Text>
            <View style={{ flex: 1 }}>
              <Text
                numberOfLines={1}
                maxFontSizeMultiplier={MAX_SCALE}
                style={{ fontSize: u(15), fontWeight: '400', color: colors.ink }}
              >
                {l.reason}
              </Text>
              {l.cattleCode ? (
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{ fontSize: u(13), color: colors.inkMuted }}
                >
                  {l.cattleCode}
                </Text>
              ) : null}
            </View>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={{
                fontSize: u(17),
                fontWeight: '600',
                color: l.points < 0 ? colors.danger : colors.brandInk,
                fontVariant: ['tabular-nums'],
              }}
            >
              {signed(l.points)}
            </Text>
          </View>
        ))
      )}
    </View>
  );
}
