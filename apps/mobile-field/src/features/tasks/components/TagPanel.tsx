import { useLingui } from '@lingui/react/macro';
import { ScanBarcode, Tag } from 'lucide-react-native';
import { useState } from 'react';
import { Pressable, Text, TextInput, View } from 'react-native';
import { PrimaryButton } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { readTagCode } from '../utils/intakeRun';
import { Panel } from './IntakeParts';

/**
 * The tag of a cow the owner left to arrive with its own: the number read off it (typed, or scanned off the tag), or,
 * for a cow that came without one, the next free tag of the stock. The server checks the number is new to the farm.
 */
export function TagPanel({
  top,
  current,
  freeCode,
  busy,
  error,
  onSave,
  onScan,
  onClose,
}: {
  top: number;
  current: string | null;
  /** The next free tag of the stock, when there is one. */
  freeCode: string | null;
  busy: boolean;
  error: string | null;
  onSave: (source: 'ON_COW' | 'STOCK', code: string) => void;
  onScan: () => void;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const [text, setText] = useState(current ?? '');
  const code = readTagCode(text);
  const wrong = text.trim() !== '' && code == null;
  return (
    <Panel top={top} title={current ? t`Sửa số thẻ` : t`Gắn số thẻ`} onClose={onClose}>
      <View style={{ paddingHorizontal: u(16), paddingBottom: u(20), gap: u(12) }}>
        <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(13), color: colors.inkMuted }}>
          {t`Số in trên thẻ con bò đang đeo`}
        </Text>
        <View style={{ flexDirection: 'row', gap: u(8) }}>
          <TextInput
            value={text}
            onChangeText={setText}
            autoCapitalize="characters"
            autoCorrect={false}
            maxLength={80}
            placeholder={t`Nhập số thẻ`}
            placeholderTextColor={colors.faint}
            accessibilityLabel={t`Số thẻ`}
            style={{
              flex: 1,
              height: u(48),
              paddingHorizontal: u(14),
              borderRadius: u(12),
              borderWidth: wrong ? 2 : 0,
              borderColor: colors.danger,
              backgroundColor: colors.fill,
              fontSize: u(20),
              fontWeight: '600',
              fontVariant: ['tabular-nums'],
              color: colors.ink,
            }}
          />
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t`Quét số trên thẻ`}
            disabled={busy}
            onPress={onScan}
            style={{
              width: u(48),
              height: u(48),
              borderRadius: u(12),
              backgroundColor: colors.fill,
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            <ScanBarcode size={u(22)} color={colors.ink} />
          </Pressable>
        </View>
        {wrong || error ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(13), fontWeight: '600', color: colors.danger }}
          >
            {wrong ? t`Số thẻ chỉ gồm chữ, số và gạch ngang.` : error}
          </Text>
        ) : null}
        <PrimaryButton
          label={t`Lưu số thẻ`}
          disabled={busy || code == null || code === current}
          onPress={() => code && onSave('ON_COW', code)}
        />
        <View style={{ height: 1, backgroundColor: colors.line, marginVertical: u(4) }} />
        <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(13), color: colors.inkMuted }}>
          {t`Con này không có thẻ`}
        </Text>
        <Pressable
          accessibilityRole="button"
          disabled={busy || freeCode == null}
          onPress={() => freeCode && onSave('STOCK', freeCode)}
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: u(10),
            minHeight: Math.max(48, u(48)),
            paddingVertical: u(8),
            paddingHorizontal: u(14),
            borderRadius: u(12),
            backgroundColor: colors.brandSoft,
            opacity: busy || freeCode == null ? 0.5 : 1,
          }}
        >
          <Tag size={u(18)} color={colors.brandInk} />
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ flex: 1, fontSize: u(16), fontWeight: '600', color: colors.brandInk }}
          >
            {freeCode ? t`Gắn thẻ kho ${freeCode}` : t`Kho hết thẻ trống`}
          </Text>
        </Pressable>
      </View>
    </Panel>
  );
}
