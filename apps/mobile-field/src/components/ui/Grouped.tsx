import { ChevronRight, type LucideIcon } from 'lucide-react-native';
import { Children, Fragment, isValidElement, type ReactNode } from 'react';
import { Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';

/** Small caps title over a group ("LÀM NGAY", "LỊCH SỬ"), optionally with a count or a link on the right. */
export function GroupTitle({ children, right }: { children: string; right?: ReactNode }) {
  const { u } = useDesign();
  return (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'baseline',
        justifyContent: 'space-between',
        paddingHorizontal: u(4),
        marginBottom: u(6),
      }}
    >
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={[iosText(u, 'footnote'), { letterSpacing: 0.3, color: colors.inkMuted }]}
      >
        {children}
      </Text>
      {right}
    </View>
  );
}

/** iOS grouped panel: rows on a rounded fill, split by hairlines. `tone="white"` sits on a grey card. */
export function Group({
  children,
  tone = 'fill',
}: {
  children: ReactNode;
  tone?: 'fill' | 'white';
}) {
  const { u } = useDesign();
  const rows = Children.toArray(children).filter(isValidElement);
  return (
    <View
      style={{
        borderRadius: u(14),
        backgroundColor: tone === 'white' ? colors.surface : colors.fill,
        overflow: 'hidden',
      }}
    >
      {rows.map((row, i) => (
        <Fragment key={row.key ?? i}>
          {i > 0 && <View style={{ height: 1, marginLeft: u(14), backgroundColor: colors.line }} />}
          {row}
        </Fragment>
      ))}
    </View>
  );
}

export type TileTone = 'plain' | 'brand' | 'danger' | 'warning';

const TILE: Record<TileTone, { bg: string; fg: string }> = {
  plain: { bg: colors.surface, fg: colors.ink },
  brand: { bg: colors.brandSoft, fg: colors.brandInk },
  danger: { bg: colors.dangerSoft, fg: colors.danger },
  warning: { bg: '#fdf3e1', fg: colors.warning },
};

/** The 32px rounded icon square that leads a row; its tint says whether the row needs attention. */
export function IconTile({
  icon: Icon,
  tone = 'plain',
  size = 32,
}: {
  icon: LucideIcon;
  tone?: TileTone;
  size?: number;
}) {
  const { u } = useDesign();
  const t = TILE[tone];
  return (
    <View
      style={{
        width: u(size),
        height: u(size),
        borderRadius: u(9),
        backgroundColor: t.bg,
        alignItems: 'center',
        justifyContent: 'center',
      }}
    >
      <Icon size={u(size * 0.53)} strokeWidth={2} color={t.fg} />
    </View>
  );
}

type RowProps = {
  icon?: LucideIcon;
  tone?: TileTone;
  title: string;
  /** Second line; coloured when it reports a state ("Sốt", "Hoãn · đang sốt"). */
  sub?: string | null;
  subColor?: string;
  /** Keep long text readable in rows without a detail destination. */
  wrapText?: boolean;
  /** Value or control on the right. */
  right?: ReactNode;
  /** In place of the icon tile, e.g. a photo thumbnail. */
  leading?: ReactNode;
  onPress?: () => void;
  /** Show the › disclosure (on by default for pressable rows). */
  chevron?: boolean;
  accessibilityLabel?: string;
};

/** One row of a grouped panel: icon tile, title over a sub line, value right, › when it opens something. */
export function GroupRow({
  icon,
  tone,
  title,
  sub,
  subColor = colors.inkMuted,
  wrapText = false,
  right,
  leading,
  onPress,
  chevron = !!onPress,
  accessibilityLabel,
}: RowProps) {
  const { u } = useDesign();
  const body = (
    <View
      style={{
        minHeight: Math.max(52, u(sub ? 60 : 52)),
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(12),
        paddingHorizontal: u(14),
        paddingVertical: u(8),
      }}
    >
      {leading ?? (icon && <IconTile icon={icon} tone={tone} />)}
      <View style={{ flex: 1, minWidth: 0 }}>
        <Text
          numberOfLines={wrapText ? undefined : 1}
          maxFontSizeMultiplier={MAX_SCALE}
          style={[iosText(u, 'body'), { color: colors.ink }]}
        >
          {title}
        </Text>
        {sub ? (
          <Text
            numberOfLines={wrapText ? undefined : 2}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[iosText(u, 'footnote'), { color: subColor, marginTop: u(1) }]}
          >
            {sub}
          </Text>
        ) : null}
      </View>
      {right}
      {chevron && <ChevronRight size={u(18)} strokeWidth={2} color={colors.faint} />}
    </View>
  );
  if (!onPress) return body;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel ?? (sub ? `${title}, ${sub}` : title)}
      android_ripple={{ color: 'rgba(0,0,0,0.06)' }}
      onPress={() => {
        selectionFeedback();
        onPress();
      }}
      // NativeWind wraps every Pressable on native and drops a function style; opt out.
      cssInterop={false}
      style={({ pressed }) => ({ backgroundColor: pressed ? colors.line : 'transparent' })}
    >
      {body}
    </Pressable>
  );
}
