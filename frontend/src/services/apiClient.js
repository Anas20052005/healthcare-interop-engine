import axios from 'axios';

/**
 * Production and development API URLs.
 * In production builds (import.meta.env.PROD), never fall back to localhost.
 */
const PROD_API_URL = 'https://healthcare-interop-engine.onrender.com';
const DEV_API_URL = 'http://localhost:8080';

const envApiBase = import.meta.env.VITE_API_BASE_URL?.trim();
const isLocalhost = (url) => Boolean(url && (url.includes('localhost') || url.includes('127.0.0.1')));

let resolvedBaseUrl;
if (import.meta.env.PROD) {
  // In production builds, strictly reject accidental localhost / 127.0.0.1 settings
  if (envApiBase && !isLocalhost(envApiBase)) {
    resolvedBaseUrl = envApiBase;
  } else {
    resolvedBaseUrl = PROD_API_URL;
  }
} else {
  resolvedBaseUrl = envApiBase || DEV_API_URL;
}

export const API_BASE_URL = resolvedBaseUrl.replace(/\/+$/, '');

// Configurable client timeout: default to 60s in prod (accommodates Render cold starts), 30s in dev
const parsedTimeout = Number(import.meta.env.VITE_API_TIMEOUT_MS);
export const API_TIMEOUT_MS = !isNaN(parsedTimeout) && parsedTimeout > 0
  ? parsedTimeout
  : (import.meta.env.PROD ? 60000 : 30000);

// Automatic retry configuration for transient cold-start failures
export const API_RETRY_CONFIG = {
  maxRetries: 1,
  retryDelayMs: 1500,
  retryableStatusCodes: new Set([502, 503, 504]),
};

const IDEMPOTENT_METHODS = new Set(['get', 'head', 'options', 'put', 'delete']);

const isLoginRequest = (config) => Boolean(config?.url?.includes('/api/auth/login'));

const isTimeoutError = (error) =>
  error?.code === 'ECONNABORTED' ||
  error?.code === 'ETIMEDOUT' ||
  Boolean(error?.message?.toLowerCase().includes('timeout'));

const isNetworkError = (error) => !error?.response && error?.code === 'ERR_NETWORK';

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * Determines whether a failed Axios request should be retried once automatically.
 * Retries transient 502/503/504 responses, network failures, and timeouts
 * (restricting timeout retries to idempotent methods and /api/auth/login to avoid
 * duplicate side effects on mutating endpoints). Never retries 4xx or 500 errors.
 */
export const isRetryableError = (error) => {
  const config = error?.config;
  if (!config || config.skipRetry) return false;
  if ((config._retryCount || 0) >= API_RETRY_CONFIG.maxRetries) return false;
  if (axios.isCancel(error) || error?.code === 'ERR_CANCELED') return false;

  if (error.response) {
    return API_RETRY_CONFIG.retryableStatusCodes.has(error.response.status);
  }

  if (isNetworkError(error)) {
    return true;
  }

  if (isTimeoutError(error)) {
    const method = (config.method || 'get').toLowerCase();
    return IDEMPOTENT_METHODS.has(method) || isLoginRequest(config);
  }

  return false;
};

const apiClient = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json',
  },
  timeout: API_TIMEOUT_MS,
});

// Request Interceptor: Attach JWT Bearer token automatically
apiClient.interceptors.request.use(
  (config) => {
    // Exclude public endpoints from receiving authorization headers
    const isPublic = config.url?.includes('/api/auth/login') || config.url?.includes('/api/health');

    if (!isPublic) {
      const token = localStorage.getItem('hl7_auth_token');
      if (token) {
        config.headers.Authorization = `Bearer ${token}`;
      }
    }
    return config;
  },
  (error) => {
    return Promise.reject(error);
  }
);

// Response Interceptor: Retry once on transient failures, handle 401, server errors, cold start timeouts & network errors
apiClient.interceptors.response.use(
  (response) => {
    return response;
  },
  async (error) => {
    const config = error?.config;

    if (isRetryableError(error)) {
      config._retryCount = (config._retryCount || 0) + 1;

      if (typeof window !== 'undefined') {
        window.dispatchEvent(
          new CustomEvent('api:retry', {
            detail: {
              url: config.url,
              method: config.method,
              retryCount: config._retryCount,
              maxRetries: API_RETRY_CONFIG.maxRetries,
              delayMs: API_RETRY_CONFIG.retryDelayMs,
            },
          })
        );
      }

      await wait(API_RETRY_CONFIG.retryDelayMs);
      return apiClient.request(config);
    }

    const status = error.response ? error.response.status : null;
    const didRetry = Boolean(config?._retryCount > 0);

    if (status === 401) {
      // Clear expired or invalid credentials
      localStorage.removeItem('hl7_auth_token');
      localStorage.removeItem('hl7_auth_user');

      // Dispatch custom event so React context can sync cleanly without a full page reload if desired
      window.dispatchEvent(new Event('auth:unauthorized'));

      // Redirect to login if not already on the login page
      if (typeof window !== 'undefined' && window.location.pathname !== '/login') {
        window.location.href = '/login';
      }
    }

    // Determine specific, user-friendly error message
    let friendlyMessage = 'An unexpected error occurred while communicating with the server.';

    if (error.response?.data?.message) {
      friendlyMessage = error.response.data.message;
    } else if (status === 401) {
      friendlyMessage = 'Invalid username or password. Please verify your credentials.';
    } else if (status === 403) {
      friendlyMessage = 'Access denied. You do not have permission to access this resource.';
    } else if (status === 404) {
      friendlyMessage = 'The requested resource was not found on the server.';
    } else if (status === 502 || status === 503) {
      friendlyMessage = didRetry
        ? 'The backend service is temporarily unavailable or still waking up after retrying. Please wait a moment and try again.'
        : 'The backend service is temporarily unavailable or initializing. Please retry in a few moments.';
    } else if (status === 504) {
      friendlyMessage = didRetry
        ? 'Gateway timeout after retrying: the server took too long to respond. The backend may still be starting up. Please try again.'
        : 'Gateway timeout: the server took too long to respond. The backend may still be starting up. Please try again.';
    } else if (isTimeoutError(error)) {
      friendlyMessage = didRetry
        ? 'Request timed out after retrying. The backend server is likely still waking up from idle mode (cold start). Please wait a moment and try again.'
        : 'Request timed out. The backend server is likely waking up from idle mode (cold start). Please wait a moment and try again.';
      error.isTimeout = true;
      error.isColdStart = true;
    } else if (isNetworkError(error)) {
      if (import.meta.env.PROD) {
        friendlyMessage = didRetry
          ? 'Cannot connect to backend server after retrying. The service may still be waking up from sleep or experiencing network issues. Please check your connection and try again.'
          : 'Cannot connect to backend server. The service may be waking up from sleep or experiencing network issues. Please check your connection and retry.';
      } else {
        friendlyMessage = didRetry
          ? `Cannot connect to backend server at ${API_BASE_URL} after retrying. Please verify the Spring Boot service is running.`
          : `Cannot connect to backend server at ${API_BASE_URL}. Please verify the Spring Boot service is running.`;
      }
      error.isNetworkError = true;
    } else if (error.message) {
      friendlyMessage = error.message;
    }

    // Enhance error with clean sanitized message
    error.userMessage = friendlyMessage;
    return Promise.reject(error);
  }
);

export default apiClient;
