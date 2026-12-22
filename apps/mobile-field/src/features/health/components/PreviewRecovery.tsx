import { useLingui } from '@lingui/react/macro';
import { useState } from 'react';
import { Alert } from 'react-native';
import type { ReadingsBody } from '@/api/readings.api';
import { previewDiagnosis, scanKey } from '@/api/scan.api';
import { SecondaryButton } from '@/components/ui';
import { preparePhoto } from '@/features/scan';
import { flushOutbox, outbox, type OutboxItem } from '@/sync';

/** The original two close-ups follow the side photos and precede any separation proof. */
export function PreviewRecovery({ item }: { item: OutboxItem }) {
  const { t } = useLingui();
  const [busy, setBusy] = useState(false);
  const current = () => outbox.items(item.farmId).includes(item);
  const rescan = async () => {
    if (busy || !current()) return;
    setBusy(true);
    try {
      const { cattleId, sidePhotoIds, closeUps } = item.request.body as ReadingsBody;
      const photos = item.cowPhoto?.photos;
      if (
        !photos ||
        closeUps.length !== 2 ||
        photos.length !== sidePhotoIds.length + 2 + Number(item.observation?.readings?.proof)
      )
        throw new Error('Missing readings photos');
      const ids: string[] = [];
      for (const close of closeUps) {
        const { localUri, width, height } = photos[sidePhotoIds.length + ids.length];
        const photo = await preparePhoto({ uri: localUri, width, height });
        if (!current()) return;
        const fresh = await previewDiagnosis(item.farmId, cattleId, photo, scanKey());
        if (!current()) return;
        if (fresh.cattleId !== cattleId || !fresh.canSave || !fresh.id)
          throw new Error('Invalid preview');
        // Never silently move pins or change the worker's triage decision.
        if (fresh.result.predictedLabel !== (close.side ? 'LSD' : 'HEALTHY')) {
          Alert.alert(t`Kết quả quét đã thay đổi. Hãy kiểm tra lại bò. Phiếu cũ vẫn ở Chờ gửi.`);
          return;
        }
        ids.push(fresh.id);
      }
      Alert.alert(item.label, t`Kết quả quét không đổi. Gửi lại phiếu với hai ảnh vừa quét?`, [
        { text: t`Hủy`, style: 'cancel' },
        {
          text: t`Gửi lại`,
          onPress: () => {
            if (!current()) return;
            void outbox
              .replacePreviews(item.id, scanKey(), ids)
              .then(() => flushOutbox())
              .catch(() => Alert.alert(t`Cần kiểm tra trong Chờ gửi`));
          },
        },
      ]);
    } catch {
      if (current()) Alert.alert(t`Chưa quét lại được. Phiếu và ảnh vẫn ở Chờ gửi.`);
    } finally {
      setBusy(false);
    }
  };
  return (
    <SecondaryButton
      grow
      disabled={busy}
      label={busy ? t`Đang quét…` : t`Quét lại 2 ảnh`}
      onPress={() => void rescan()}
    />
  );
}
