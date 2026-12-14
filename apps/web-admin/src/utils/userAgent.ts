export type DeviceKind = 'phone' | 'desktop' | 'app' | 'unknown';

export interface DeviceLabel {
  kind: DeviceKind;
  /** "Chrome · Mac", "Safari · iPhone"; null when the string says nothing useful. */
  name: string | null;
}

/** A short, readable name for a browser string from the session list. */
export const describeUserAgent = (ua: string | null | undefined): DeviceLabel => {
  if (!ua) return { kind: 'unknown', name: null };
  // The field app's native HTTP stacks, not a browser.
  if (/okhttp|CFNetwork|Expo|SmartCattle/i.test(ua) && !/Mozilla\//.test(ua))
    return { kind: 'app', name: null };
  const os = /iPhone/.test(ua)
    ? 'iPhone'
    : /iPad/.test(ua)
      ? 'iPad'
      : /Android/.test(ua)
        ? 'Android'
        : /Mac OS X|Macintosh/.test(ua)
          ? 'Mac'
          : /Windows/.test(ua)
            ? 'Windows'
            : /Linux/.test(ua)
              ? 'Linux'
              : null;
  const browser = /Edg\//.test(ua)
    ? 'Edge'
    : /OPR\/|Opera/.test(ua)
      ? 'Opera'
      : /Firefox\/|FxiOS/.test(ua)
        ? 'Firefox'
        : /Chrome\/|CriOS/.test(ua)
          ? 'Chrome'
          : /Safari\//.test(ua)
            ? 'Safari'
            : null;
  const name = [browser, os].filter(Boolean).join(' · ') || null;
  const kind: DeviceKind = /iPhone|Android.*Mobile|Mobile Safari/.test(ua)
    ? 'phone'
    : name
      ? 'desktop'
      : 'unknown';
  return { kind, name };
};
