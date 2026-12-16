import { useLingui } from '@lingui/react/macro';
import { Check, Plus, Search } from 'lucide-react-native';
import { useState } from 'react';
import { Pressable, ScrollView, Text, TextInput, View } from 'react-native';
import type { HealthSign } from '@/api/health.api';
import { Group, GroupRow, Sheet } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

const plain = (s: string) =>
  s.normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/đ/g, 'd').toLowerCase().trim();

type Props = {
  open: boolean;
  signs: HealthSign[];
  picked: string[];
  extra: string[];
  onToggle: (code: string) => void;
  onAdd: (label: string) => void;
  onClose: () => void;
};

/**
 * Thêm dấu hiệu (canvas PickSign): search the farm's signs and tick them; a sign that is not listed is added as typed
 * (it goes into the report's text, the server's triage only scores listed signs).
 */
export function SignPicker({ open, signs, picked, extra, onToggle, onAdd, onClose }: Props) {
  const { t: tr } = useLingui();
  const { u } = useDesign();
  const [query, setQuery] = useState('');
  const q = plain(query);
  const shown = q ? signs.filter((s) => plain(s.label).includes(q)) : signs;
  const typed = query.trim();
  const canAdd =
    typed.length > 1 &&
    !signs.some((s) => plain(s.label) === q) &&
    !extra.some((e) => plain(e) === q);

  return (
    <Sheet open={open} onClose={onClose} title={tr`Dấu hiệu`}>
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          gap: u(8),
          height: Math.max(44, u(44)),
          paddingHorizontal: u(12),
          borderRadius: u(12),
          backgroundColor: colors.fill,
        }}
      >
        <Search size={u(17)} strokeWidth={2} color={colors.inkMuted} />
        <TextInput
          value={query}
          onChangeText={setQuery}
          placeholder={tr`Tìm hoặc gõ dấu hiệu mới`}
          placeholderTextColor={colors.faint}
          accessibilityLabel={tr`Tìm dấu hiệu`}
          maxLength={80}
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ flex: 1, fontSize: u(17), color: colors.ink, padding: 0 }}
        />
      </View>
      {canAdd && (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={tr`Thêm ${typed}`}
          onPress={() => {
            onAdd(typed);
            setQuery('');
          }}
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(12),
            minHeight: Math.max(48, u(50)),
            paddingVertical: u(8),
            paddingHorizontal: u(14),
            borderRadius: u(14),
            backgroundColor: colors.brandSoft,
          }}
        >
          <Plus size={u(18)} strokeWidth={2.6} color={colors.brandInk} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ flex: 1, fontSize: u(17), fontWeight: '600', color: colors.brandInk }}
          >
            {tr`Thêm “${typed}”`}
          </Text>
        </Pressable>
      )}
      <ScrollView style={{ maxHeight: u(380) }} keyboardShouldPersistTaps="handled">
        <Group>
          {shown.map((s) => (
            <GroupRow
              key={s.code}
              title={s.label}
              sub={s.contagious ? tr`lây` : s.urgent ? tr`khẩn` : null}
              subColor={colors.danger}
              chevron={false}
              onPress={() => onToggle(s.code)}
              right={
                picked.includes(s.code) ? (
                  <Check size={u(20)} strokeWidth={2.6} color={colors.brand} />
                ) : undefined
              }
            />
          ))}
        </Group>
      </ScrollView>
      <Pressable
        accessibilityRole="button"
        onPress={onClose}
        style={{
          height: Math.max(48, u(48)),
          borderRadius: u(14),
          backgroundColor: colors.ink,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <Text
          maxFontSizeMultiplier={MAX_SCALE}
          style={{ fontSize: u(17), fontWeight: '600', color: '#fff' }}
        >
          {tr`Xong`}
        </Text>
      </Pressable>
    </Sheet>
  );
}
