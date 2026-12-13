import { useLingui } from '@lingui/react/macro';
import { CircleHelp, PackageX, SearchX, Wrench, type LucideIcon } from 'lucide-react-native';
import { useState } from 'react';
import { Pressable, Text, TextInput, View } from 'react-native';
import type { BlockedReason } from '@/api/acceptance.api';
import { PrimaryButton, Sheet } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';

export const BLOCKED_TEXT: Record<BlockedReason, string> = {
  MISSING_SUPPLY: 'Thiếu vật tư',
  NO_CATTLE: 'Không thấy bò',
  EQUIPMENT: 'Thiết bị hỏng',
  OTHER: 'Lý do khác',
};
const ICON: Record<BlockedReason, LucideIcon> = {
  MISSING_SUPPLY: PackageX,
  NO_CATTLE: SearchX,
  EQUIPMENT: Wrench,
  OTHER: CircleHelp,
};

/** "Không làm được": pick why, add a line for the owner, send. The owner decides what happens next. */
export function BlockedSheet({
  open,
  sending,
  error,
  onClose,
  onSend,
}: {
  open: boolean;
  sending: boolean;
  error: string | null;
  onClose: () => void;
  onSend: (reason: BlockedReason, note: string) => void;
}) {
  const { u } = useDesign();
  const { t: tr } = useLingui();
  const [reason, setReason] = useState<BlockedReason | null>(null);
  const [note, setNote] = useState('');
  return (
    <Sheet
      open={open}
      onClose={onClose}
      title="Không làm được"
      description="Chủ trại nhận báo ngay và quyết định giao người khác, đổi giờ hoặc huỷ."
    >
      <View style={{ gap: u(12) }}>
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: u(8) }}>
          {(Object.keys(BLOCKED_TEXT) as BlockedReason[]).map((r) => {
            const Icon = ICON[r];
            const on = reason === r;
            return (
              <Pressable
                key={r}
                accessibilityRole="radio"
                accessibilityState={{ checked: on }}
                onPress={() => setReason(r)}
                style={{
                  flexBasis: '48%',
                  flexGrow: 1,
                  flexDirection: 'row',
                  alignItems: 'center',
                  gap: u(10),
                  padding: u(14),
                  borderRadius: u(14),
                  borderWidth: on ? 2 : 1,
                  borderColor: on ? colors.brand : colors.line,
                  backgroundColor: on ? colors.brandSoft : colors.surface,
                }}
              >
                <Icon size={u(20)} color={on ? colors.brandInk : colors.inkMuted} />
                <Text
                  maxFontSizeMultiplier={MAX_SCALE}
                  style={{
                    fontSize: u(15),
                    fontWeight: '600',
                    color: on ? colors.brandInk : colors.ink,
                  }}
                >
                  {BLOCKED_TEXT[r]}
                </Text>
              </Pressable>
            );
          })}
        </View>
        <TextInput
          value={note}
          onChangeText={setNote}
          multiline
          maxLength={500}
          placeholder="Nhập ghi chú"
          placeholderTextColor={colors.faint}
          maxFontSizeMultiplier={MAX_SCALE}
          style={{
            minHeight: u(72),
            padding: u(12),
            borderRadius: u(14),
            backgroundColor: colors.fill,
            fontSize: u(15),
            color: colors.ink,
            textAlignVertical: 'top',
          }}
        />
        {error ? (
          <Text
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ fontSize: u(15), fontWeight: '400', color: colors.danger }}
          >
            {error}
          </Text>
        ) : null}
        <PrimaryButton
          label={tr`Gửi chủ trại`}
          loading={sending}
          disabled={!reason}
          onPress={() => reason && onSend(reason, note.trim())}
        />
      </View>
    </Sheet>
  );
}
