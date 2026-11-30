import { getAppSurface, type AppSurface } from '../config/surface';

export const appSurface: AppSurface = getAppSurface();

/** Loads only the router for the active host, so the marketing bundle never pulls tenant or platform code. */
export const loadRouter = async () => {
  if (appSurface === 'platform') {
    const { createPlatformRouter } = await import('./platformRouter');
    return createPlatformRouter();
  }
  if (appSurface === 'marketing') {
    const { createMarketingRouter } = await import('./marketingRouter');
    return createMarketingRouter();
  }
  const { createTenantRouter } = await import('./tenantRouter');
  return createTenantRouter(appSurface);
};

export type AppRouter = Awaited<ReturnType<typeof loadRouter>>;
