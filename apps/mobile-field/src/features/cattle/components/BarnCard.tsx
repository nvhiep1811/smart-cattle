import { useLingui } from '@lingui/react/macro';
import { Text, View } from 'react-native';
import type { SlotCow } from '@/api/farm.api';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

/** How full the barn is and its cows' average weight (latest weigh-in, else intake); the count needing a look. */
export function BarnCard({
  occupancy,
  capacity,
  cattle,
  look,
}: {
  occupancy: number;
  capacity: number;
  cattle: SlotCow[];
  look: number;
}) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const weighed = cattle.map((c) => c.latestWeightKg).filter((w): w is number => w != null);
  const avg = weighed.length
    ? Math.round(weighed.reduce((a, b) => a + b, 0) / weighed.length)
    : null;
  const fill = capacity > 0 ? Math.min(1, occupancy / capacity) : 0;
  const big = {
    fontSize: u(28),
    fontWeight: '700' as const,
    letterSpacing: -0.4,
    color: colors.ink,
    fontVariant: ['tabular-nums' as const],
  };
  return (
    <View style={{ padding: u(16), borderRadius: u(16), backgroundColor: colors.fill, gap: u(12) }}>
      <View style={{ flexDirection: 'row', alignItems: 'flex-end' }}>
        <View style={{ flex: 1 }}>
          <Text maxFontSizeMultiplier={MAX_SCALE} style={big}>
            {occupancy}
            <Text style={{ color: colors.faint }}>/{capacity}</Text>
            <Text style={{ fontSize: u(15), fontWeight: '600', color: colors.inkMuted }}>
              {' '}
              {tr`con`}
            </Text>
          </Text>
        </View>
        {avg != null && (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(15), fontWeight: '600', color: colors.inkMuted }}
          >
            {tr`TB`}{' '}
            <Text style={{ fontSize: u(20), fontWeight: '700', color: colors.ink }}>{avg}</Text> kg
          </Text>
        )}
      </View>
      <View
        accessibilityLabel={tr`Đầy ${Math.round(fill * 100)} phần trăm`}
        style={{
          height: u(8),
          borderRadius: u(4),
          backgroundColor: colors.lineStrong,
          overflow: 'hidden',
        }}
      >
        <View
          style={{
            width: `${fill * 100}%`,
            height: '100%',
            backgroundColor: fill >= 1 ? colors.warning : colors.brand,
          }}
        />
      </View>
      {look > 0 && (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ fontSize: u(15), fontWeight: '600', color: colors.danger }}
        >
          {tr`${look} con cần để ý`}
        </Text>
      )}
    </View>
  );
}
