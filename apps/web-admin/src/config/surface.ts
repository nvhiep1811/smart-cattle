import { appOrigin } from './hosts';

export type AppSurface = 'platform' | 'tenant' | 'marketing' | 'combined';

/**
 * Which surface this host serves:
 * - `admin.*` → Super Admin console (`platform`)
 * - `app.*` → farm portal only (`tenant`, never renders landing)
 * - apex domain or configured `tenantPortalUrl` → landing only (`marketing`)
 * - unconfigured `localhost` → combined landing + portal (`combined`) for local dev
 * `VITE_APP_SURFACE` overrides detection for local testing.
 */
export const getAppSurface = (hostname: string = window.location.hostname): AppSurface => {
  const override = import.meta.env.VITE_APP_SURFACE;
  if (
    override === 'platform' ||
    override === 'tenant' ||
    override === 'marketing' ||
    override === 'combined'
  ) {
    return override;
  }
  if (hostname.startsWith('admin.')) return 'platform';
  if (hostname.startsWith('app.')) return 'tenant';
  return appOrigin({
    hostname,
    host: window.location.host,
    protocol: window.location.protocol,
  })
    ? 'marketing'
    : 'combined';
};
