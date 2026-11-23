export type AppSurface = 'platform' | 'tenant';

/**
 * Which portal this build is serving, decided by hostname:
 * `admin.*` (admin.localhost:5173 locally, admin.<domain> in production) is the Super Admin console,
 * everything else is the farm workspace. `VITE_APP_SURFACE` overrides it for local testing.
 */
export const getAppSurface = (hostname: string = window.location.hostname): AppSurface => {
  const override = import.meta.env.VITE_APP_SURFACE;
  if (override === 'platform' || override === 'tenant') return override;
  return hostname.startsWith('admin.') ? 'platform' : 'tenant';
};
