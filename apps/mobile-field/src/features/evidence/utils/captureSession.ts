type Shot = { uri: string; width: number; height: number };

export function captureSession(discard?: (uri: string) => void) {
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
      let photo: Shot | undefined;
      let result: Shot | undefined;
      try {
        photo = await capture();
        if (closed) return null;
        if (!photo?.uri) return 'failed';
        result = await compress(photo);
        return closed ? null : result;
      } catch {
        return closed ? null : 'failed';
      } finally {
        taking = false;
        if (closed && photo?.uri) {
          discard?.(photo.uri);
          if (result?.uri && result.uri !== photo.uri) discard?.(result.uri);
        }
      }
    },
  };
}
