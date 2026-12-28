import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import axios from 'axios';
import apiClient, { API_RETRY_CONFIG, API_TIMEOUT_MS, isRetryableError } from '../services/apiClient';

describe('apiClient timeout and automatic retry', () => {
  const originalAdapter = apiClient.defaults.adapter;

  beforeEach(() => {
    vi.useFakeTimers();
    localStorage.clear();
  });

  afterEach(() => {
    apiClient.defaults.adapter = originalAdapter;
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  const makeHttpError = (config, status, data = {}) => {
    const err = new Error(`Request failed with status code ${status}`);
    err.config = config;
    err.isAxiosError = true;
    err.response = {
      status,
      statusText: String(status),
      headers: {},
      config,
      data,
    };
    return err;
  };

  const makeNetworkError = (config) => {
    const err = new Error('Network Error');
    err.config = config;
    err.code = 'ERR_NETWORK';
    err.isAxiosError = true;
    return err;
  };

  const makeTimeoutError = (config) => {
    const err = new Error(`timeout of ${config.timeout}ms exceeded`);
    err.config = config;
    err.code = 'ECONNABORTED';
    err.isAxiosError = true;
    return err;
  };

  it('configures sensible default timeout and single retry after 1.5s', () => {
    expect(API_TIMEOUT_MS).toBeGreaterThanOrEqual(30000);
    expect(API_RETRY_CONFIG.maxRetries).toBe(1);
    expect(API_RETRY_CONFIG.retryDelayMs).toBe(1500);
    expect([...API_RETRY_CONFIG.retryableStatusCodes]).toEqual([502, 503, 504]);
  });

  it.each([502, 503, 504])('retries once after 1.5s on HTTP %i and succeeds', async (status) => {
    let attempts = 0;
    const retryEvents = [];
    const onRetryEvent = (e) => retryEvents.push(e.detail);
    window.addEventListener('api:retry', onRetryEvent);

    apiClient.defaults.adapter = vi.fn(async (config) => {
      attempts += 1;
      if (attempts === 1) {
        throw makeHttpError(config, status);
      }
      return {
        data: { token: 'jwt-ok' },
        status: 200,
        statusText: 'OK',
        headers: {},
        config,
      };
    });

    const promise = apiClient.post('/api/auth/login', { username: 'demo', password: 'secret' });
    await vi.advanceTimersByTimeAsync(1499);
    expect(attempts).toBe(1);

    await vi.advanceTimersByTimeAsync(1);
    const response = await promise;

    expect(attempts).toBe(2);
    expect(response.data).toEqual({ token: 'jwt-ok' });
    expect(retryEvents).toHaveLength(1);
    expect(retryEvents[0]).toMatchObject({
      url: '/api/auth/login',
      retryCount: 1,
      maxRetries: 1,
      delayMs: 1500,
    });

    window.removeEventListener('api:retry', onRetryEvent);
  });

  it('retries once on timeout for /api/auth/login and succeeds', async () => {
    let attempts = 0;
    apiClient.defaults.adapter = vi.fn(async (config) => {
      attempts += 1;
      if (attempts === 1) {
        throw makeTimeoutError(config);
      }
      return {
        data: { token: 'jwt-after-wakeup' },
        status: 200,
        statusText: 'OK',
        headers: {},
        config,
      };
    });

    const promise = apiClient.post('/api/auth/login', { username: 'demo', password: 'secret' });
    await vi.advanceTimersByTimeAsync(1500);
    const response = await promise;

    expect(attempts).toBe(2);
    expect(response.data.token).toBe('jwt-after-wakeup');
  });

  it('retries once on ERR_NETWORK and succeeds', async () => {
    let attempts = 0;
    apiClient.defaults.adapter = vi.fn(async (config) => {
      attempts += 1;
      if (attempts === 1) {
        throw makeNetworkError(config);
      }
      return {
        data: { status: 'UP' },
        status: 200,
        statusText: 'OK',
        headers: {},
        config,
      };
    });

    const promise = apiClient.get('/api/health');
    await vi.advanceTimersByTimeAsync(1500);
    const response = await promise;

    expect(attempts).toBe(2);
    expect(response.data.status).toBe('UP');
  });

  it('stops after exactly one retry and returns a meaningful error message', async () => {
    let attempts = 0;
    apiClient.defaults.adapter = vi.fn(async (config) => {
      attempts += 1;
      throw makeTimeoutError(config);
    });

    const promise = apiClient
      .post('/api/auth/login', { username: 'demo', password: 'secret' })
      .catch((err) => err);

    await vi.advanceTimersByTimeAsync(5000);
    const error = await promise;

    expect(attempts).toBe(2);
    expect(error.isTimeout).toBe(true);
    expect(error.isColdStart).toBe(true);
    expect(error.userMessage).toMatch(/timed out after retrying/i);
  });

  it.each([400, 401, 403, 404, 500])('does not retry HTTP %i', async (status) => {
    let attempts = 0;
    apiClient.defaults.adapter = vi.fn(async (config) => {
      attempts += 1;
      throw makeHttpError(config, status);
    });

    const error = await apiClient
      .post('/api/auth/login', { username: 'demo', password: 'bad' })
      .catch((err) => err);

    expect(attempts).toBe(1);
    expect(error.response.status).toBe(status);
  });

  it('does not retry when skipRetry is true', async () => {
    let attempts = 0;
    apiClient.defaults.adapter = vi.fn(async (config) => {
      attempts += 1;
      throw makeNetworkError(config);
    });

    await apiClient.get('/api/health', { timeout: 8000, skipRetry: true }).catch(() => {});
    expect(attempts).toBe(1);
  });

  it('does not retry canceled requests', () => {
    const cancelError = new axios.CanceledError('aborted');
    cancelError.config = { url: '/api/dashboard/stats', method: 'get' };
    expect(isRetryableError(cancelError)).toBe(false);
  });

  it('does not retry non-login mutating POST requests on client timeout', async () => {
    let attempts = 0;
    apiClient.defaults.adapter = vi.fn(async (config) => {
      attempts += 1;
      throw makeTimeoutError(config);
    });

    const error = await apiClient
      .post('/api/hl7/convert', { hl7Message: 'MSH|...' })
      .catch((err) => err);

    expect(attempts).toBe(1);
    expect(error.isTimeout).toBe(true);
    expect(error.userMessage).not.toMatch(/after retrying/i);
  });

  it('preserves Authorization header on protected retries and omits it on login', async () => {
    localStorage.setItem('hl7_auth_token', 'test-jwt-token');
    const seenAuthHeaders = [];
    let attempts = 0;

    apiClient.defaults.adapter = vi.fn(async (config) => {
      seenAuthHeaders.push(config.headers.Authorization);
      attempts += 1;
      if (attempts === 1) {
        throw makeHttpError(config, 503);
      }
      return {
        data: { ok: true },
        status: 200,
        statusText: 'OK',
        headers: {},
        config,
      };
    });

    const protectedPromise = apiClient.get('/api/dashboard/stats');
    await vi.advanceTimersByTimeAsync(1500);
    await protectedPromise;

    expect(seenAuthHeaders).toEqual(['Bearer test-jwt-token', 'Bearer test-jwt-token']);

    seenAuthHeaders.length = 0;
    attempts = 0;
    const loginPromise = apiClient.post('/api/auth/login', { username: 'demo', password: 'secret' });
    await vi.advanceTimersByTimeAsync(1500);
    await loginPromise;

    expect(seenAuthHeaders).toEqual([undefined, undefined]);
  });
});

