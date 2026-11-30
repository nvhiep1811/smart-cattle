import authCommunityImg from './auth-community-farm.webp';

/**
 * The sign-in / sign-up photo. Shown as a CSS background, a browser paints it in strips as the bytes arrive, so the
 * page fetches and decodes it first and shows it once, whole. The landing page warms it while the visitor reads.
 */
export const authPhotoSrc = authCommunityImg;

let decoded: Promise<void> | null = null;

/** Starts (once) fetching and decoding the photo; resolves when it can be painted in one go. */
export const preloadAuthPhoto = (): Promise<void> => {
  if (!decoded) {
    const img = new Image();
    img.decoding = 'async';
    img.fetchPriority = 'high';
    img.src = authCommunityImg;
    decoded = img.decode().catch(() => undefined);
  }
  return decoded;
};
