import { runtimeConfig } from './runtime';

interface HostLocation {
  protocol: string;
  hostname: string;
  host: string;
}

const trimSlash = (url: string) => url.trim().replace(/\/+$/, '');

const isIpAddress = (hostname: string) => /^\d+(?:\.\d+){3}$/.test(hostname);

const currentLocation = (): HostLocation => ({
  protocol: window.location.protocol,
  hostname: window.location.hostname,
  host: window.location.host,
});

/**
 * Origin of the farm portal (`https://app.<domain>`), or `null` in combined single-host mode
 * (local `localhost` or single-host staging via `GATEWAY_EXTRA_DOMAINS` where `apiBaseUrl` is empty).
 * Configured `runtimeConfig.tenantPortalUrl` always wins; otherwise an apex domain derives `app.<domain>`
 * only when `runtimeConfig.apiBaseUrl` is set (the split-domain gateway signal).
 */
export const appOrigin = (loc: HostLocation = currentLocation()): string | null => {
  const configured = runtimeConfig.tenantPortalUrl ? trimSlash(runtimeConfig.tenantPortalUrl) : '';
  if (configured) return configured;

  const { hostname, host, protocol } = loc;
  if (hostname.startsWith('app.') || hostname.startsWith('admin.')) return null;

  if (hostname === 'localhost') {
    return import.meta.env.VITE_APP_SURFACE === 'marketing' ? `${protocol}//app.${host}` : null;
  }
  if (hostname.endsWith('.localhost') || isIpAddress(hostname) || !hostname.includes('.')) {
    return null;
  }

  // Single-host deployments leave `apiBaseUrl` empty so web calls same-origin `/api/v1` (see production-cd-runbook.md).
  // Never guess `app.<host>` there: staging domains like `staging.example.test` have no `app.*` subdomain.
  const hasSplitApi = Boolean(runtimeConfig.apiBaseUrl?.trim());
  if (!hasSplitApi) return null;

  const apexHost = host.replace(/^www\./, '');
  return `${protocol}//app.${apexHost}`;
};

/**
 * Origin of the public landing website (`https://<apex>` or `http://localhost:<port>` from `app.localhost`),
 * or `null` when already on the landing/combined host.
 */
export const websiteOrigin = (loc: HostLocation = currentLocation()): string | null => {
  const configured = runtimeConfig.websiteUrl ? trimSlash(runtimeConfig.websiteUrl) : '';
  if (configured) return configured;

  const { hostname, host, protocol } = loc;
  if (hostname.startsWith('app.') || hostname.startsWith('admin.')) {
    return `${protocol}//${host.replace(/^(?:app|admin)\./, '')}`;
  }
  return null;
};

/** Builds a link to a farm-portal path: cross-origin URL when split by domain, relative path in combined mode. */
export const appLink = (path: string, loc?: HostLocation): string => {
  const origin = appOrigin(loc);
  return origin ? `${origin}${path}` : path;
};
