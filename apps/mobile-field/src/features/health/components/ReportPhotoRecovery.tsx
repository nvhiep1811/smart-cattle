import { useLingui } from '@lingui/react/macro';
import { useState } from 'react';
import { Alert } from 'react-native';
import type { Photo } from '@/api/scan.api';
import { SecondaryButton } from '@/components/ui';
import { EvidenceCamera } from '@/features/evidence';
import { flushOutbox, outbox, type OutboxItem } from '@/sync';
import { keepObservationPhotos, releaseObservationPhotos } from '../utils/reportPhotos';

export function ReportPhotoRecovery({ item }: { item: OutboxItem }) {
  const { t } = useLingui();
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const previous = outbox.healthPhotoToRetake(item);
  const group = item.cowPhoto;
  if (!previous || !group) return null;
  const title = t`Chụp lại`;
  const save = async (shot: Photo) => {
    setSaving(true);
    try {
      const copy = await keepObservationPhotos(group.cattleId, [shot]);
      try {
        await outbox.replaceHealthPhoto(item, copy.photos[0]);
      } catch (error) {
        releaseObservationPhotos(copy);
        throw error;
      }
      // Only retire the failed file after the new queue snapshot is durable.
      releaseObservationPhotos({ cattleId: group.cattleId, photos: [previous] });
      void flushOutbox().catch(() => undefined);
    } catch {
      if (outbox.healthPhotoToRetake(item))
        Alert.alert(t`Chưa lưu được thay đổi trên máy. Kiểm tra bộ nhớ rồi thử lại.`);
    } finally {
      setSaving(false);
    }
  };
  return (
    <>
      <SecondaryButton grow disabled={saving} label={title} onPress={() => setOpen(true)} />
      <EvidenceCamera
        open={open}
        title={title}
        place={item.label}
        onClose={() => setOpen(false)}
        onShot={(shot) => void save(shot)}
      />
    </>
  );
}
