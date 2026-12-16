import { Scale, Thermometer } from 'lucide-react-native';
import { useLingui } from '@lingui/react/macro';
import { Platform, Text, TextInput, View } from 'react-native';
import { KEYBOARD_DONE_ID } from '@/components/ui';
import { Group, GroupRow, GroupTitle, type TileTone } from '@/components/ui';
import { useI18n } from '@/i18n';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { weightChange } from '../utils/readings';
import { readKg, readTemp } from '../utils/report';

type Props = {
  tempText: string;
  onTemp: (text: string) => void;
  kgText: string;
  onKg: (text: string) => void;
  /** The cow's last numbers, shown until new ones are typed (none at its intake). */
  lastTemp?: number | null;
  lastKg?: number | null;
  disabled?: boolean;
};

/**
 * SỐ ĐO, the cow's temperature and weight typed on their rows (Cập nhật thông số, Nhập bò): each with what it reads as
 * — fever, out of range, the change since the last weigh-in — under it.
 */
export function MeasureGroup({
  tempText,
  onTemp,
  kgText,
  onKg,
  lastTemp = null,
  lastKg = null,
  disabled = false,
}: Props) {
  const { u } = useDesign();
  const { t } = useLingui();
  const { format } = useI18n();
  const one = (n: number) => format.number(n, { maximumFractionDigits: 1 });
  const temp = readTemp(tempText);
  const kg = readKg(kgText);
  const change = weightChange(kg ?? null, lastKg);
  const tempTone: TileTone =
    temp === undefined
      ? 'danger'
      : temp === null
        ? 'plain'
        : temp >= 40
          ? 'danger'
          : temp >= 39.5
            ? 'warning'
            : 'brand';
  const toneColor = (tone: TileTone) =>
    tone === 'danger' ? colors.danger : tone === 'warning' ? colors.warning : colors.ink;

  const number = (
    value: string,
    onChange: (v: string) => void,
    unit: string,
    a11y: string,
    color: string,
  ) => (
    <View style={{ flexDirection: 'row', alignItems: 'baseline', gap: u(3) }}>
      <TextInput
        value={value}
        onChangeText={onChange}
        editable={!disabled}
        keyboardType="decimal-pad"
        inputAccessoryViewID={Platform.OS === 'ios' ? KEYBOARD_DONE_ID : undefined}
        maxLength={6}
        placeholder="—"
        placeholderTextColor={colors.inkMuted}
        accessibilityLabel={a11y}
        maxFontSizeMultiplier={MAX_SCALE}
        style={{
          width: u(84),
          textAlign: 'right',
          fontVariant: ['tabular-nums'],
          fontSize: u(22),
          fontWeight: '600',
          color,
          padding: 0,
          includeFontPadding: false,
        }}
      />
      <Text
        maxFontSizeMultiplier={MAX_SCALE}
        style={{ fontSize: u(15), fontWeight: '400', color: colors.inkMuted }}
      >
        {unit}
      </Text>
    </View>
  );

  const previousTemp = lastTemp != null ? one(lastTemp) : null;
  const previousKg = lastKg != null ? one(lastKg) : null;
  return (
    <View>
      <GroupTitle>{t`SỐ ĐO`}</GroupTitle>
      <Group>
        <GroupRow
          icon={Thermometer}
          tone={tempTone}
          title={t`Nhiệt`}
          sub={
            temp === undefined
              ? t`Ngoài 35–42 °C`
              : temp != null
                ? temp >= 40
                  ? t`Sốt cao`
                  : temp >= 39.5
                    ? t`Sốt`
                    : t`Bình thường`
                : previousTemp != null
                  ? t`Lần trước ${previousTemp}°`
                  : null
          }
          subColor={
            temp === null
              ? colors.inkMuted
              : tempTone === 'brand'
                ? colors.brandInk
                : toneColor(tempTone)
          }
          right={number(tempText, onTemp, '°C', t`Nhiệt độ, độ C`, toneColor(tempTone))}
        />
        <GroupRow
          icon={Scale}
          title={t`Cân`}
          sub={
            kg === undefined
              ? t`Số cân chưa đúng`
              : change != null
                ? `${change >= 0 ? '+' : '−'}${one(Math.abs(change))} kg`
                : previousKg != null
                  ? t`Lần trước ${previousKg} kg`
                  : null
          }
          subColor={
            kg === undefined
              ? colors.danger
              : change == null
                ? colors.inkMuted
                : change < 0
                  ? colors.danger
                  : colors.brandInk
          }
          right={number(kgText, onKg, 'kg', t`Cân nặng, kilôgam`, colors.ink)}
        />
      </Group>
    </View>
  );
}
