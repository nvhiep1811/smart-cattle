/**
 * Runtime application configuration.
 * Note: Do NOT move app.json here; this file is strictly for runtime environment parameters.
 */
export const API_URL = (process.env.EXPO_PUBLIC_API_URL ?? 'http://localhost:8080/api/v1').replace(
  /\/+$/,
  '',
);

/** The push environment this build registers in; must match the server's NOTIFICATION_PUSH_ENVIRONMENT. */
export const PUSH_ENVIRONMENT = process.env.EXPO_PUBLIC_PUSH_ENVIRONMENT ?? 'development';

export const CONFIG = {
  apiUrl: API_URL,
  appName: 'SmartCattle Field',
  appVersion: '1.0.0',
} as const;
