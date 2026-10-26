import { getAppSurface } from '../config/surface';
import { createPlatformRouter } from './platformRouter';
import { createTenantRouter } from './tenantRouter';

export const appSurface = getAppSurface();

export const router = appSurface === 'platform' ? createPlatformRouter() : createTenantRouter();
