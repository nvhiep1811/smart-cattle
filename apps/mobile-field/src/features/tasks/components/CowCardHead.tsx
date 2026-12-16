import { useLingui } from '@lingui/react/macro';
import { Tag, type LucideIcon } from 'lucide-react-native';
import { Text, View } from 'react-native';
import { IconTile } from '@/components/ui';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';

/**
 * The head of the card of the cow being done (Tiêm, Kiểm tra đàn, Làm từng con): its ear tag large and where it is in
 * the herd ("con 2/5"). The cow's progress lives here, in its card — the bar at the top counts the work's steps.
 */
export function CowCardHead({ code, nth, total }: { code: string; nth: number; total: number }) {
  const { t } = useLingui();
  return <CardHead icon={Tag} title={code} side={t`con ${nth}/${total}`} />;
}

/**
 * The head of a work card, the same on every kind (a cow: its tag and "con 2/5"; a place: its name and "ảnh 1/3"):
 * an icon tile, the title large, one figure on the right.
 */
export function CardHead({
  icon,
  title,
  side,
}: {
  icon: LucideIcon;
  title: string;
  side?: string;
}) {
  const { u } = useDesign();
  return (
    <View
      style={{ flexDirection: 'row', alignItems: 'center', gap: u(10), paddingHorizontal: u(4) }}
    >
      <IconTile icon={icon} tone="brand" size={28} />
      <Text
        numberOfLines={1}
        maxFontSizeMultiplier={MAX_SCALE}
        style={[
          iosText(u, 'title3', '700'),
          { flex: 1, letterSpacing: -0.3, color: colors.ink, fontVariant: ['tabular-nums'] },
        ]}
      >
        {title}
      </Text>
      {side ? (
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={[
            iosText(u, 'subheadline'),
            { color: colors.inkMuted, fontVariant: ['tabular-nums'] },
          ]}
        >
          {side}
        </Text>
      ) : null}
    </View>
  );
}
