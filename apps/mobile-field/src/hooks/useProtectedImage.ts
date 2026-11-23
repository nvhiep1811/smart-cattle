import { useEffect, useSyncExternalStore } from 'react';
import { scanImageUrl } from '@/api/cattle.api';
import { imageEntry, loadImage, watchImage, type ImageEntry } from '@/lib/protectedImages';
import { useImageHeaders } from './useImageHeaders';

const NONE: ImageEntry = { state: 'failed', uri: null };

/**
 * A photo the server only gives with the person's token, through the app's one line of reads (lib/protectedImages):
 * loading, ready with where to show it from, or failed (asked again on the next mount). Null asks for nothing.
 */
export function useProtectedImage(url: string | null): ImageEntry {
  const headers = useImageHeaders();
  const key = headers ? JSON.stringify(headers) : null;
  useEffect(() => {
    if (url && key) loadImage(url, JSON.parse(key) as Record<string, string>);
  }, [url, key]);
  return useSyncExternalStore(
    (listener) => (url ? watchImage(url, listener) : () => undefined),
    () => (url ? imageEntry(url) : NONE),
  );
}

/** A skin scan's photo. */
export const useScanImage = (scanId: string | null, edge?: 160 | 480) =>
  useProtectedImage(scanId ? scanImageUrl(scanId, edge) : null);
