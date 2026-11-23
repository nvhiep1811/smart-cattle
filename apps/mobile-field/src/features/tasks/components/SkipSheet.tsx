import { useLingui } from '@lingui/react/macro';
import { Check } from 'lucide-react-native';
import { useState } from 'react';
import { Text, View } from 'react-native';
import { Group, GroupRow, PrimaryButton, Sheet, TextField } from '@/components/ui';
import { colors } from '@/theme/colors';
import { MAX_SCALE, useDesign } from '@/theme/responsive';
import { skipNote } from '../utils/checkRun';

export type SkipReason = { key: 'NOT_FOUND' | 'SICK' | 'OTHER'; title: string };

/**
 * A cow not done on work of some cows or a lot (design: Kiểm tra đàn · Không thấy): why, picked from a short list,
 * and a note for the owner, which the owner always gets, so it is always asked for.
 */
export function SkipSheet({
  open,
  title,
  code,
  reasons,
  saving,
  error,
  onSave,
  onClose,
  hint,
}: {
  /** The note's example, fitting the work (a herd check's by default). */
  hint?: string;
  open: boolean;
  title: string;
  code: string;
  reasons: SkipReason[];
  saving: boolean;
  error: string | null;
  onSave: (skipped: SkipReason['key'], note: string) => void;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const [picked, setPicked] = useState(0);
  const [text, setText] = useState('');
  const reason = reasons[picked] ?? reasons[0];
  const ready = !!reason && text.trim().length > 0;
  return (
    <Sheet open={open} onClose={onClose} title={title} description={code}>
      <Group>
        {reasons.map((r, i) => (
          <GroupRow
            key={r.title}
            title={r.title}
            onPress={() => setPicked(i)}
            chevron={false}
            right={
              i === picked ? (
                <Check size={u(20)} strokeWidth={2.6} color={colors.brand} />
              ) : undefined
            }
          />
        ))}
      </Group>
      <TextField
        label={t`Ghi chú cho chủ trại`}
        value={text}
        onChangeText={setText}
        maxLength={200}
        multiline
        placeholder={hint ?? t`Ví dụ: đếm 2 lần vẫn thiếu, cửa sau mở`}
      />
      {error ? (
        <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(13), color: colors.danger }}>
          {error}
        </Text>
      ) : null}
      <View>
        <PrimaryButton
          label={t`Lưu`}
          loading={saving}
          disabled={!ready}
          onPress={() => reason && onSave(reason.key, skipNote(reason.title, text))}
        />
      </View>
    </Sheet>
  );
}
