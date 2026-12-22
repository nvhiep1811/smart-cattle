import { Directory, File, Paths } from 'expo-file-system';
import { Platform } from 'react-native';
import { randomUUID } from 'expo-crypto';
import type { Photo } from '@/api/scan.api';
import type { OutboxCowPhotoPayload } from '@/sync';

const directory = () => new Directory(Paths.document, 'health-outbox');

export function releaseObservationPhotos(photos?: OutboxCowPhotoPayload) {
  for (const { localUri } of photos?.photos ?? []) {
    try {
      if (Platform.OS === 'web') continue;
      const file = new File(localUri);
      if (file.parentDirectory.uri === directory().uri && file.exists) file.delete();
    } catch {
      // Cleanup must never turn a delivered report into another send.
    }
  }
}

export async function keepObservationPhotos(cattleId: string, shots: Photo[]) {
  const stored: OutboxCowPhotoPayload = { cattleId, photos: [] };
  try {
    for (const shot of shots) {
      let localUri: string;
      if (Platform.OS === 'web') {
        const blob = await (await fetch(shot.uri)).blob();
        if (!blob.size) throw new Error('PHOTO_COPY_FAILED');
        localUri = await new Promise<string>((resolve, reject) => {
          const reader = new FileReader();
          reader.onload = () => resolve(String(reader.result));
          reader.onerror = () => reject(reader.error);
          reader.readAsDataURL(blob);
        });
        stored.photos.push({ localUri, width: shot.width, height: shot.height });
      } else {
        const dir = directory();
        dir.create({ intermediates: true, idempotent: true });
        const target = new File(dir, randomUUID() + '.jpg');
        new File(shot.uri).copySync(target);
        localUri = target.uri;
        stored.photos.push({ localUri, width: shot.width, height: shot.height });
        if (!target.exists || !target.size) throw new Error('PHOTO_COPY_FAILED');
      }
    }
    return stored;
  } catch (error) {
    releaseObservationPhotos(stored);
    throw error;
  }
}
