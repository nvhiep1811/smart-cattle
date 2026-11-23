import { ImageManipulator, SaveFormat } from 'expo-image-manipulator';
import type { Photo } from '@/api/scan.api';

/** Long edge sent to the model: plenty for skin texture, and well under the 5 MB upload cap. */
const MAX_EDGE = 1600;

/** Shrinks a camera or library photo to a JPEG the server accepts. */
export async function preparePhoto(photo: Photo): Promise<Photo> {
  const long = Math.max(photo.width, photo.height);
  const context = ImageManipulator.manipulate(photo.uri);
  if (long > MAX_EDGE) {
    context.resize(photo.width >= photo.height ? { width: MAX_EDGE } : { height: MAX_EDGE });
  }
  const image = await context.renderAsync();
  const saved = await image.saveAsync({ compress: 0.85, format: SaveFormat.JPEG });
  return { uri: saved.uri, width: saved.width, height: saved.height };
}
