/**
 * Fades an image in once it is decoded, instead of letting it paint in strips. Safe when the image was already
 * cached (complete before React attached the ref) and on error (shown either way).
 */
export const fadeInOnLoad = (img: HTMLImageElement | null) => {
  if (!img) return;
  const show = () => {
    img.style.opacity = '1';
  };
  if (img.complete && img.naturalWidth) show();
  else {
    img.addEventListener('load', show, { once: true });
    img.addEventListener('error', show, { once: true });
  }
};
