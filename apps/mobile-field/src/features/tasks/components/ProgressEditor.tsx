import { useLingui } from '@lingui/react/macro';
import * as Crypto from 'expo-crypto';
import { useState } from 'react';
import { Text, TextInput, View } from 'react-native';
import { getWorkTask, type WorkTask } from '@/api/tasks.api';
import { PrimaryButton } from '@/components/ui';
import { flushOutbox, outbox, type OutboxItem } from '@/sync';
import { colors } from '@/theme/colors';
import { useDesign } from '@/theme/responsive';

type Progress = { progressPercent: number; progressNote: string };
export function ProgressEditor({
  initial,
  minimum,
  label,
  save,
}: {
  initial: Progress;
  minimum: number;
  label: string;
  save: (values: Progress) => Promise<void>;
}) {
  const { t } = useLingui();
  const { u } = useDesign();
  const [note, setNote] = useState(initial.progressNote);
  const [percent, setPercent] = useState(String(initial.progressPercent));
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const valid = /^\d{1,2}$/.test(percent) && Number(percent) >= minimum;
  const input = {
    color: colors.ink,
    borderColor: colors.inkMuted,
    borderWidth: 1,
    borderRadius: u(10),
    padding: u(12),
    fontSize: u(16),
  };
  const submit = async () => {
    if (!valid || busy) return;
    setBusy(true);
    setError('');
    try {
      await save({ progressPercent: Number(percent), progressNote: note });
    } catch {
      setError(
        outbox.storageFailed
          ? t`Chưa lưu được trên máy. Giữ màn hình này, kiểm tra bộ nhớ rồi thử lại.`
          : t`Chưa cập nhật được. Kiểm tra công việc rồi thử lại.`,
      );
    } finally {
      setBusy(false);
    }
  };
  return (
    <View style={{ gap: u(8) }}>
      <Text style={{ color: colors.ink }}>{t`Tiến độ (%)`}</Text>
      <TextInput
        style={input}
        editable={!busy}
        accessibilityLabel={t`Tiến độ (%)`}
        value={percent}
        onChangeText={setPercent}
        keyboardType="number-pad"
        maxLength={2}
      />
      {!valid && (
        <Text style={{ color: colors.danger }}>{t`Nhập số nguyên từ ${minimum} đến 99.`}</Text>
      )}
      <Text style={{ color: colors.ink }}>{t`Ghi chú tiến độ`}</Text>
      <TextInput
        style={input}
        editable={!busy}
        accessibilityLabel={t`Ghi chú tiến độ`}
        value={note}
        onChangeText={setNote}
        maxLength={2000}
        multiline
      />
      {error ? (
        <Text accessibilityRole="alert" style={{ color: colors.danger }}>
          {error}
        </Text>
      ) : null}
      {busy && (
        <Text
          accessibilityLiveRegion="polite"
          style={{ color: colors.ink }}
        >{t`Đang xử lý. Chưa có xác nhận từ máy chủ.`}</Text>
      )}
      <PrimaryButton label={label} disabled={!valid} loading={busy} onPress={() => void submit()} />
    </View>
  );
}
export function ConflictReview({ item }: { item: OutboxItem }) {
  const { t } = useLingui();
  const { u } = useDesign();
  const [latest, setLatest] = useState<WorkTask>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const body = item.request.body as Progress & { expectedVersion: number };
  const load = async () => {
    if (!item.taskId || busy) return;
    setBusy(true);
    setError('');
    try {
      const row = await getWorkTask(item.farmId, item.taskId);
      if (
        row?.farmId !== item.farmId ||
        row.id !== item.taskId ||
        row.version <= body.expectedVersion ||
        !outbox.items(item.farmId).some((i) => i.id === item.id)
      )
        throw new Error();
      setLatest(row);
    } catch {
      setError(t`Không lấy được bản mới. Kiểm tra kết nối và quyền xem việc.`);
    } finally {
      setBusy(false);
    }
  };
  const replace = async (values?: Progress) => {
    if (!latest) return;
    await outbox.replaceConflict(item.id, Crypto.randomUUID(), latest.version, values);
    void flushOutbox().catch(() => {
      /* The saved replacement remains in the queue. */
    });
  };
  const progress = item.kind === 'task-progress';
  const canSend =
    latest &&
    (progress
      ? latest.status === 'IN_PROGRESS'
      : item.kind === 'task-start' && latest.status === 'PLANNED');
  const label = t`Xác nhận gửi bản sửa`;
  return (
    <View style={{ padding: u(14), gap: u(10) }}>
      <Text selectable style={{ color: colors.ink }}>
        {t`Bản đã nhập`} · v{body.expectedVersion}
        {progress ? ' · ' + body.progressPercent + '%\n' + (body.progressNote ?? '') : ''}
      </Text>
      {error ? (
        <Text accessibilityRole="alert" style={{ color: colors.danger }}>
          {error}
        </Text>
      ) : null}
      {!latest ? (
        <PrimaryButton label={t`Xem và xử lý`} loading={busy} onPress={() => void load()} />
      ) : (
        <>
          <Text selectable style={{ color: colors.ink }}>
            {t`Bản trên máy chủ`} · v{latest.version} · {latest.progressPercent}%{'\n'}
            {latest.progressNote}
          </Text>
          {canSend ? (
            progress ? (
              <ProgressEditor
                initial={body}
                minimum={latest.progressPercent}
                label={label}
                save={replace}
              />
            ) : (
              <PrimaryButton
                label={label}
                loading={busy}
                onPress={() => {
                  setBusy(true);
                  void replace().catch(() => {
                    setBusy(false);
                    setError(t`Chưa cập nhật được. Kiểm tra công việc rồi thử lại.`);
                  });
                }}
              />
            )
          ) : (
            <Text
              style={{ color: colors.danger }}
            >{t`Trạng thái việc đã thay đổi. Không gửi lại thao tác này.`}</Text>
          )}
        </>
      )}
    </View>
  );
}
