export type TransportSurface = 'platform' | 'tenant' | 'marketing' | 'combined';

/**
 * Resolves the Core API base URL for the active surface and auth transport.
 * In cookie mode, portal surfaces (`tenant`, `platform`, `combined`) MUST talk to same-origin
 * `/api/v1` so host-only `SameSite=Strict` cookies are attached, while `marketing` keeps the
 * configured `apiBaseUrl` for public catalog reads (`GET /service-plans`).
 */
export function resolveApiBaseUrl(input: {
  surface: TransportSurface;
  cookieTransport: boolean;
  configuredApiBaseUrl?: string;
}): string {
  if (input.cookieTransport && input.surface !== 'marketing') {
    return '/api/v1';
  }
  const configured = input.configuredApiBaseUrl?.trim();
  return configured || '/api/v1';
}

export function buildAuthTransportHeaders(
  cookieTransport: boolean,
  remember = true,
): Record<string, string> {
  if (!cookieTransport) return {};
  return remember
    ? { 'X-Auth-Transport': 'cookie' }
    : { 'X-Auth-Transport': 'cookie', 'X-Auth-Remember': 'false' };
}

/**
 * Pure anonymous endpoints (reset-password, onboarding, invitations) must omit same-origin cookies
 * so a signed-in tab in cookie mode never sends `sc_at` without `X-Auth-Transport: cookie`.
 */
export function resolveAnonymousCredentials(
  cookieSession: boolean,
  cookieTransport: boolean,
): 'same-origin' | 'omit' {
  return cookieSession && cookieTransport ? 'same-origin' : 'omit';
}

export function wasRecentlyRefreshed(
  lastRefreshAt: number | null,
  now: number,
  windowMs = 3_000,
): boolean {
  return (
    lastRefreshAt !== null &&
    Number.isFinite(lastRefreshAt) &&
    now - lastRefreshAt >= 0 &&
    now - lastRefreshAt < windowMs
  );
}
