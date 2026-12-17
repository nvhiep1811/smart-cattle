import { useLingui } from '@lingui/react/macro';
import { ChevronRight, ImageIcon, type LucideIcon } from 'lucide-react-native';
import { Children, Fragment, isValidElement, type ReactNode } from 'react';
import { Image, Pressable, Text, View } from 'react-native';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';
import { IconTile, type TileTone } from './Grouped';

// One row kind for every task screen (design: App hiện trường · Nộp việc): a label on the left, ONE thing on the right —
// a value or a pile of photos — flush against the chevron column, every row the same height, so a panel reads as
// straight columns. No second lines: what needs words opens on a tap.

export type ValueTone = 'ink' | 'muted' | 'brand' | 'warning' | 'danger';

const TONE: Record<ValueTone, string> = {
  ink: colors.ink,
  muted: colors.inkMuted,
  brand: colors.brandInk,
  warning: colors.warning,
  danger: colors.danger,
};

/** A grouped panel of rows split by edge-to-edge hairlines; `white` when it sits inside another panel. */
export function Rows({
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
        borderRadius: u(16),
        backgroundColor: tone === 'white' ? colors.surface : colors.fill,
        overflow: 'hidden',
      }}
    >
      {rows.map((row, i) => (
        <Fragment key={row.key ?? i}>
          {i > 0 && <View style={{ height: 1, backgroundColor: colors.line }} />}
          {row}
        </Fragment>
      ))}
    </View>
  );
}

/** Photos as one straight pile: the top one in front, up to two edges behind it, the count on its corner. */
export function PhotoPile({
  uris,
  cover,
  count,
  badgeTone = 'ink',
}: {
  /** The photos to show, newest last; an empty uri draws a grey card unless `cover` is supplied. */
  uris: readonly string[];
  /** Custom front thumbnail (e.g. an authenticated ServerPhoto) when no local uri is on this phone. */
  cover?: ReactNode;
  /** How many there are, when more than the uris given. */
  count?: number;
  badgeTone?: 'ink' | 'warning';
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const n = count ?? uris.length;
  if (n === 0) return null;
  const top = uris.at(-1);
  const card = { position: 'absolute' as const, width: u(32), height: u(32), borderRadius: u(8) };
  return (
    <View style={{ width: u(40), height: u(40) }} accessible accessibilityLabel={t`${n} ảnh`}>
      {n > 2 && <View style={{ ...card, right: u(8), top: 0, backgroundColor: '#c9cfcb' }} />}
      {n > 1 && <View style={{ ...card, right: u(4), top: u(3), backgroundColor: '#d4d9d6' }} />}
      <View
        style={{
          ...card,
          right: 0,
          top: u(6),
          overflow: 'hidden',
          backgroundColor: '#dfe3e1',
          alignItems: 'center',
          justifyContent: 'center',
          borderWidth: 1.5,
          borderColor: colors.fill,
        }}
      >
        {top ? (
          <Image
            source={{ uri: top }}
            style={{ width: '100%', height: '100%' }}
            resizeMode="cover"
          />
        ) : cover ? (
          cover
        ) : (
          <ImageIcon size={u(15)} strokeWidth={1.8} color={colors.inkMuted} />
        )}
      </View>
      {(n > 1 || badgeTone === 'warning') && (
        <View
          style={{
            position: 'absolute',
            right: -u(5),
            bottom: -u(3),
            minWidth: u(16),
            height: u(16),
            paddingHorizontal: u(3),
            borderRadius: u(8),
            alignItems: 'center',
            justifyContent: 'center',
            backgroundColor: badgeTone === 'warning' ? colors.warning : colors.ink,
            borderWidth: 2,
            borderColor: colors.fill,
          }}
        >
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(10), fontWeight: '700', color: '#fff' }}
          >
            {n}
          </Text>
        </View>
      )}
    </View>
  );
}

type RowProps = {
  label: string;
  /** The one thing on the right: a value… */
  value?: string | null;
  tone?: ValueTone;
  /** …or a pile of photos (in place of the value). */
  photos?: ReactNode;
  /** The label in ink and bold, for a row that names a thing (a cow's tag) rather than a field. */
  strong?: boolean;
  /** A tile before the label, for a row that leads somewhere (Các bước, Các con). */
  icon?: LucideIcon;
  iconTone?: TileTone;
  onPress?: () => void;
  /** Keep the chevron's column though this row opens nothing, so its value lines up with rows that do. */
  slot?: boolean;
  accessibilityLabel?: string;
};

/** The row: label · one value or photo pile · chevron column; 56 high however it is filled. */
export function ValueRow({
  label,
  value,
  tone = 'ink',
  photos,
  strong,
  icon,
  iconTone = 'brand',
  onPress,
  slot,
  accessibilityLabel,
}: RowProps) {
  const { u } = useDesign();
  const chevron = !!onPress || !!slot;
  const body = (
    <View
      style={{
        minHeight: Math.max(52, u(56)),
        flexDirection: 'row',
        alignItems: 'center',
        gap: u(12),
        paddingLeft: u(icon ? 14 : 16),
        paddingRight: u(chevron ? 12 : 16),
        paddingVertical: u(6),
      }}
    >
      {icon && <IconTile icon={icon} tone={iconTone} size={28} />}
      <Text
        numberOfLines={1}
        maxFontSizeMultiplier={MAX_SCALE}
        style={[
          iosText(u, icon ? 'body' : 'subheadline', strong ? '600' : '400'),
          { flexShrink: 0, color: icon || strong ? colors.ink : colors.inkMuted },
        ]}
      >
        {label}
      </Text>
      <View style={{ flex: 1, minWidth: 0, alignItems: 'flex-end' }}>
        {photos ?? (
          <Text
            numberOfLines={2}
            maxFontSizeMultiplier={MAX_SCALE}
            style={[
              iosText(u, 'subheadline', '600'),
              { color: TONE[tone], textAlign: 'right', fontVariant: ['tabular-nums'] },
            ]}
          >
            {value ?? '—'}
          </Text>
        )}
      </View>
      {chevron && (
        <View style={{ width: u(16), alignItems: 'center' }}>
          {onPress ? <ChevronRight size={u(16)} strokeWidth={2} color={colors.faint} /> : null}
        </View>
      )}
    </View>
  );
  if (!onPress) return body;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel ?? (value ? `${label}, ${value}` : label)}
      onPress={() => {
        selectionFeedback();
        onPress();
      }}
      cssInterop={false}
      style={({ pressed }) => ({ backgroundColor: pressed ? colors.line : 'transparent' })}
    >
      {body}
    </Pressable>
  );
}
