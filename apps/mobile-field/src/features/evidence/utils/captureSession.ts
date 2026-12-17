type Shot = { uri: string; width: number; height: number };

export function captureSession() {
  let closed = false;
  let taking = false;
  return {
    close() {
      closed = true;
    },
    async take(
      capture: () => Promise<Shot | undefined>,
      compress: (photo: Shot) => Promise<Shot>,
    ): Promise<Shot | 'failed' | null> {
      if (closed || taking) return null;
      taking = true;
      try {
        const photo = await capture();
        if (closed) return null;
        if (!photo?.uri) return 'failed';
        const result = await compress(photo);
        return closed ? null : result;
      } catch {
        return closed ? null : 'failed';
      } finally {
        taking = false;
      }
    },
  };
}
