/**
 * Core API base, including the /api/v1 prefix. A phone cannot reach "localhost": set
 * EXPO_PUBLIC_API_URL to the dev machine's LAN address, e.g. http://192.168.1.20:8080/api/v1.
 */
export const API_URL = (process.env.EXPO_PUBLIC_API_URL ?? 'http://localhost:8080/api/v1').replace(
  /\/+$/,
  '',
);
