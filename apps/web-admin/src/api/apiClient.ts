/**
 * Enterprise SmartCattle API Client with Silent Refresh Interceptor
 * Features:
 * - Automatic Authorization Header injection
 * - Silent Token Auto-Refresh on 401 Unauthorized
 * - Mutex Lock & Queueing to prevent concurrent duplicate refresh calls
 * - Automatic Session Expired redirect trigger
 */

const API_BASE_URL = import.meta.env.VITE_API_URL || '/api/v1';

const TOKEN_KEY = 'sc_token';
const REFRESH_TOKEN_KEY = 'sc_refresh_token';

// Concurrency Control Flags & Queue
let isRefreshing = false;
let failedQueue: Array<{
  resolve: (value?: unknown) => void;
  reject: (reason?: unknown) => void;
}> = [];

const processQueue = (error: Error | null) => {
  failedQueue.forEach((promise) => {
    if (error) {
      promise.reject(error);
    } else {
      promise.resolve();
    }
  });
  failedQueue = [];
};

// A remembered session lives in localStorage; otherwise in sessionStorage (cleared when the tab closes).
const sessionStore = (): Storage =>
  localStorage.getItem(TOKEN_KEY) !== null ? localStorage : sessionStorage;

export const getStoredToken = (): string | null =>
  localStorage.getItem(TOKEN_KEY) ?? sessionStorage.getItem(TOKEN_KEY);
export const getStoredRefreshToken = (): string | null =>
  localStorage.getItem(REFRESH_TOKEN_KEY) ?? sessionStorage.getItem(REFRESH_TOKEN_KEY);

export const setAuthSession = (token: string, refreshToken?: string, remember?: boolean) => {
  const store = remember === undefined ? sessionStore() : remember ? localStorage : sessionStorage;
  clearAuthSession();
  store.setItem(TOKEN_KEY, token);
  if (refreshToken) {
    store.setItem(REFRESH_TOKEN_KEY, refreshToken);
  }
};

export const clearAuthSession = () => {
  [localStorage, sessionStorage].forEach((store) => {
    store.removeItem(TOKEN_KEY);
    store.removeItem(REFRESH_TOKEN_KEY);
  });
};

export const getClientHeaders = (): Record<string, string> => ({
  'X-Client-Host': window.location.hostname,
  'X-Client-Origin': window.location.origin,
});

/**
 * Universal JSON Response Parser
 */
export const parseJsonResponse = async (res: Response) => {
  const text = await res.text();
  if (!text || text.trim() === '') {
    throw new Error(
      `Server returned empty response (HTTP ${res.status} ${res.statusText || 'Error'}). Please check backend services.`,
    );
  }
  try {
    return JSON.parse(text);
  } catch {
    throw new Error(
      `Server response is not valid JSON (HTTP ${res.status}): ${text.substring(0, 100)}`,
    );
  }
};

/**
 * Silent Token Refresh Invoker
 */
const refreshAuthTokens = async (): Promise<string> => {
  const refreshToken = getStoredRefreshToken();
  if (!refreshToken) {
    throw new Error('No refresh token available');
  }

  const response = await fetch(`${API_BASE_URL}/auth/refresh`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...getClientHeaders(),
    },
    body: JSON.stringify({ refreshToken }),
  });

  const data = await parseJsonResponse(response);
  if (!response.ok || !data.success) {
    throw new Error(data.message || 'Refresh token expired');
  }

  const newToken = data.data.token;
  const newRefreshToken = data.data.refreshToken;
  setAuthSession(newToken, newRefreshToken);
  return newToken;
};

/**
 * Core Authenticated Fetch Method with Interceptor & Retry Queue
 */
export const fetchWithAuth = async (
  endpoint: string,
  options: RequestInit = {},
): Promise<Response> => {
  const token = getStoredToken();
  const headers: Record<string, string> = {
    ...getClientHeaders(),
    ...(options.headers as Record<string, string>),
  };

  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  const url = endpoint.startsWith('http') ? endpoint : `${API_BASE_URL}${endpoint}`;
  const response = await fetch(url, { ...options, headers });

  // Handle 401 Unauthorized (AccessToken Expired)
  if (response.status === 401 && getStoredRefreshToken()) {
    if (isRefreshing) {
      // If a refresh request is already in-flight, queue this request until refresh finishes
      return new Promise((resolve, reject) => {
        failedQueue.push({ resolve, reject });
      }).then(() => {
        const updatedToken = getStoredToken();
        headers['Authorization'] = `Bearer ${updatedToken}`;
        return fetch(url, { ...options, headers });
      });
    }

    isRefreshing = true;

    try {
      const newToken = await refreshAuthTokens();
      isRefreshing = false;
      processQueue(null);

      // Retry the original request with new token
      headers['Authorization'] = `Bearer ${newToken}`;
      return await fetch(url, { ...options, headers });
    } catch (refreshErr: unknown) {
      isRefreshing = false;
      const errorObj = refreshErr instanceof Error ? refreshErr : new Error(String(refreshErr));
      processQueue(errorObj);
      clearAuthSession();
      window.dispatchEvent(new Event('auth:session_expired'));
      throw new Error('Session expired. Please log in again.', { cause: refreshErr });
    }
  }

  return response;
};
