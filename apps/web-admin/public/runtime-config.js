// Deploy-time settings read by the app at startup (see src/config/runtime.ts).
// Edit this file on the server instead of rebuilding; every key is optional.
window.__SMARTCATTLE_CONFIG__ = {
  // Absolute API base; the gateway renders it from GATEWAY_PUBLIC_API_URL. Empty = same-origin /api/v1.
  apiBaseUrl: '',
  // Public farm-portal origin, used for "Cổng trang trại" links from the admin console.
  tenantPortalUrl: '',
  // Support contact shown in the UI.
  supportEmail: '',
  // Turn on features once the backend ships their API (see src/config/features.ts).
  features: {},
};
