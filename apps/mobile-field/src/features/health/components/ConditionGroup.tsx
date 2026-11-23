import { useLingui } from '@lingui/react/macro';
import { Check, CircleCheck, Plus, X } from 'lucide-react-native';
import { useState } from 'react';
import { Pressable, Text, View } from 'react-native';
import type { HealthSign } from '@/api/health.api';
import { Group, GroupRow, GroupTitle, IconTile } from '@/components/ui';
import { colors } from '@/theme/colors';
import { iosText, MAX_SCALE, useDesign } from '@/theme/responsive';
import { selectionFeedback } from '@/utils/motion';
import {
  addExtra,
  canTickWell,
  removeExtra,
  toggleSign,
  toggleWell,
  type Condition,
} from '../utils/condition';
import { SignPicker } from './SignPicker';

type Props = {
  /** The farm's signs (GET /health-signs). */
  signs: HealthSign[];
  value: Condition;
  onChange: (next: Condition) => void;
  /** How many signs may be typed that the list lacks (the server's cap for this work). */
  maxExtra: number;
  disabled?: boolean;
  /** The server saw signs of illness (fever or warm, the AI, weight lost): Khoẻ cannot be pressed (V198). */
  flagged?: boolean;
};

/**
 * TÌNH TRẠNG, the one way a cow's condition is given (Cập nhật thông số, Nhập bò): Khoẻ on top with its tick, the signs
 * ticked under it, then "Thêm dấu hiệu" opening the farm's list. Khoẻ never goes with a sign (utils/condition).
 */
export function ConditionGroup({
  signs,
  value,
  onChange,
  maxExtra,
  disabled = false,
  flagged = false,
}: Props) {
  const { t } = useLingui();
  const { u } = useDesign();
  const [picking, setPicking] = useState(false);
  const wellOpen = !disabled && !flagged && canTickWell(value);
  const ticked = [
    ...signs
      .filter((s) => value.signs.includes(s.code))
      .map((s) => ({ key: s.code, label: s.label, own: false })),
    ...value.extra.map((e) => ({ key: `x:${e}`, label: e, own: true })),
  ];

  return (
    <View>
      <GroupTitle>{t`TÌNH TRẠNG`}</GroupTitle>
      <Group>
        <Pressable
          accessibilityRole="checkbox"
          accessibilityLabel={t`Khoẻ`}
          aria-checked={value.well}
          aria-disabled={!wellOpen}
          disabled={!wellOpen}
          onPress={() => {
            selectionFeedback();
            onChange(toggleWell(value));
          }}
          cssInterop={false}
          style={({ pressed }) => ({
            minHeight: Math.max(52, u(52)),
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(12),
            paddingHorizontal: u(14),
            paddingVertical: u(8),
            opacity: wellOpen || value.well ? 1 : 0.4,
            backgroundColor: pressed ? colors.line : 'transparent',
          })}
        >
          <IconTile icon={CircleCheck} tone="brand" />
          <View style={{ flex: 1 }}>
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'body'), { color: colors.ink }]}
            >
              {t`Khoẻ`}
            </Text>
            {flagged ? (
              <Text
                maxFontSizeMultiplier={MAX_SCALE}
                style={[iosText(u, 'footnote'), { color: colors.danger, marginTop: u(1) }]}
              >
                {t`Có tín hiệu bệnh`}
              </Text>
            ) : null}
          </View>
          <View
            style={{
              width: u(22),
              height: u(22),
              borderRadius: u(11),
              borderWidth: value.well ? 0 : 1.5,
              borderColor: colors.lineStrong,
              backgroundColor: value.well ? colors.brand : 'transparent',
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            {value.well ? <Check size={u(13)} color="#fff" strokeWidth={3.2} /> : null}
          </View>
        </Pressable>
        {ticked.map((s) => (
          <GroupRow
            key={s.key}
            title={s.label}
            chevron={false}
            right={
              disabled ? undefined : (
                <Pressable
                  accessibilityRole="button"
                  accessibilityLabel={t`Bỏ ${s.label}`}
                  hitSlop={10}
                  onPress={() =>
                    onChange(s.own ? removeExtra(value, s.label) : toggleSign(value, s.key))
                  }
                >
                  <X size={u(18)} strokeWidth={2} color={colors.inkMuted} />
                </Pressable>
              )
            }
          />
        ))}
        {!disabled && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Thêm dấu hiệu`}
            onPress={() => setPicking(true)}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              gap: u(10),
              height: Math.max(52, u(52)),
              paddingHorizontal: u(14),
            }}
          >
            <Plus size={u(18)} strokeWidth={2.4} color={colors.brandInk} />
            <Text
              maxFontSizeMultiplier={MAX_SCALE}
              style={[iosText(u, 'body'), { color: colors.brandInk }]}
            >
              {t`Thêm dấu hiệu`}
            </Text>
          </Pressable>
        )}
      </Group>
      <SignPicker
        open={picking}
        signs={signs}
        picked={value.signs}
        extra={value.extra}
        onToggle={(code) => onChange(toggleSign(value, code))}
        onAdd={(label) => onChange(addExtra(value, label, maxExtra))}
        onClose={() => setPicking(false)}
      />
    </View>
  );
}
