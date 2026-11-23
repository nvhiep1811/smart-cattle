import { useEffect, useRef, useState } from 'react';
import { photo, photoNow } from '@/api/imageLine';

/**
 * A protected photo for the view: its URL at once when the session has it, else once read (api/imageLine). Nothing
 * asked while the key is null. The URL is kept for the session, never revoked when the view goes.
 */
export function usePhoto(key: string | null, read: () => Promise<string>) {
  const reader = useRef(read);
  useEffect(() => {
    reader.current = read;
  });
  const [got, setGot] = useState<{ key: string; url: string | null } | null>(null);
  const now = key ? photoNow(key) : null;
  useEffect(() => {
    if (!key || photoNow(key)) return;
    let live = true;
    photo(key, () => reader.current()).then(
      (url) => live && setGot({ key, url }),
      () => live && setGot({ key, url: null }),
    );
    return () => {
      live = false;
    };
  }, [key]);
  const settled = got?.key === key ? got : null;
  return {
    url: now ?? settled?.url ?? null,
    failed: !now && !!settled && settled.url == null,
    loading: !!key && !now && !settled,
  };
}
