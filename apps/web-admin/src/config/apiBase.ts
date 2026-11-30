import { resolveApiBaseUrl } from './cookieTransport';
import { API_BASE_URL, isCookieTransport } from './runtime';
import { getAppSurface } from './surface';

/** Active Core API base for the current host surface and auth transport mode. */
export const getApiBaseUrl = (): string =>
  resolveApiBaseUrl({
    surface: getAppSurface(),
    cookieTransport: isCookieTransport(),
    configuredApiBaseUrl: API_BASE_URL,
  });
