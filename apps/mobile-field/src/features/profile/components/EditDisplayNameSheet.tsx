import { useLingui } from '@lingui/react/macro';
import { useState } from 'react';
import { Text, TextInput, View } from 'react-native';
import { ApiError } from '@/api/errors';
import { PrimaryButton, Sheet } from '@/components/ui';
import { normalizeDisplayName, useSaveAccountDisplayName } from '@/features/auth';
import { useOnline } from '@/sync';
import { colors, MAX_SCALE, useDesign } from '@/theme';

export function EditDisplayNameSheet({
  userId,
  displayName,
  onClose,
}: {
  userId: string;
  displayName: string;
  onClose: () => void;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const [draft, setDraft] = useState(displayName);
  const [edited, setEdited] = useState(false);
  const mutation = useSaveAccountDisplayName(userId);
  const online = useOnline();
  const name = normalizeDisplayName(draft);
  const valid = name !== null && name !== displayName;
  const label = t`Tên hiển thị`;
  const feedback = !online
    ? t`Cần có mạng để lưu tên hiển thị.`
    : mutation.error
      ? mutation.error instanceof ApiError
        ? mutation.error.message
        : t`Chưa lưu được tên hiển thị. Vui lòng thử lại.`
      : edited && name === null
        ? t`Nhập tên từ 1 đến 150 ký tự, không xuống dòng.`
        : null;

  return (
    <Sheet open onClose={onClose} title={t`Đổi tên hiển thị`}>
      <View style={{ gap: u(10), paddingBottom: u(4) }}>
        <Text maxFontSizeMultiplier={MAX_SCALE} style={{ fontSize: u(14), color: colors.ink }}>
          {label}
        </Text>
        <TextInput
          accessibilityLabel={label}
          value={draft}
          onChangeText={(next) => {
            setDraft(next);
            if (!edited) setEdited(true);
            if (mutation.isError) mutation.reset();
          }}
          editable={!mutation.isPending}
          maxLength={150}
          style={{
            minHeight: 48,
            borderRadius: u(12),
            borderWidth: 1,
            borderColor: colors.lineStrong,
            backgroundColor: colors.field,
            paddingHorizontal: u(12),
            color: colors.ink,
            fontSize: u(16),
          }}
        />
        {feedback ? (
          <Text
            accessibilityLiveRegion="polite"
            maxFontSizeMultiplier={MAX_SCALE}
            style={{ color: colors.danger, fontSize: u(13) }}
          >
            {feedback}
          </Text>
        ) : null}
        <PrimaryButton
          label={t`Lưu tên`}
          disabled={!online || !valid}
          loading={mutation.isPending}
          onPress={() => {
            if (online && valid && !mutation.isPending)
              mutation.mutate(name, { onSuccess: onClose });
          }}
        />
      </View>
    </Sheet>
  );
}
