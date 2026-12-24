import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiRequestError,
  clearCsrfToken,
  getCsrfToken,
  normalizeError,
  requestJson,
  resetAccountInactiveNotification,
  setAccountInactiveHandler,
  setCsrfToken,
  setUnauthorizedHandler,
} from '../../src/api/httpClient';
import type { CsrfResponse } from '../../src/types/auth';

const TEST_BASE_URL = 'http://localhost:8080/api';

const csrf: CsrfResponse = {
  token: 'csrf-token-1',
  headerName: 'X-CSRF-TOKEN',
  parameterName: '_csrf',
};

let fetchMock: ReturnType<typeof vi.fn>;

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function requestInit(index = 0): RequestInit {
  return fetchMock.mock.calls[index]?.[1] as RequestInit;
}

function requestHeaders(index = 0): Headers {
  return new Headers(requestInit(index).headers);
}

beforeEach(() => {
  fetchMock = vi.fn();
  vi.stubGlobal('fetch', fetchMock);
  clearCsrfToken();
  setUnauthorizedHandler(null);
  setAccountInactiveHandler(null);
  resetAccountInactiveNotification();
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  clearCsrfToken();
  setUnauthorizedHandler(null);
  setAccountInactiveHandler(null);
  resetAccountInactiveNotification();
});

describe('httpClient', () => {
  it('builds the URL from /api plus /v1 and includes credentials', async () => {
    fetchMock.mockResolvedValue(jsonResponse({ ok: true }));

    const result = await requestJson<{ ok: boolean }>('/v1/auth/me');

    expect(result).toEqual({ ok: true });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe(
      'http://localhost:8080/api/v1/auth/me',
    );
    expect(requestInit()).toMatchObject({
      method: 'GET',
      credentials: 'include',
    });
  });

  it.each(['POST', 'PUT', 'PATCH', 'DELETE'])('adds the backend-returned CSRF header to %s requests', async (method) => {
    setCsrfToken(csrf);
    fetchMock.mockResolvedValue(jsonResponse({ message: 'Logged out' }));

    await requestJson('/v1/auth/logout', { method });

    expect(requestHeaders().get(csrf.headerName)).toBe(csrf.token);
  });

  it('does not add a CSRF header to safe GET requests', async () => {
    setCsrfToken(csrf);
    fetchMock.mockResolvedValue(jsonResponse(csrf));

    await requestJson('/v1/auth/csrf');

    expect(requestHeaders().get('X-CSRF-TOKEN')).toBeNull();
  });

  it('can omit the CSRF header for login requests', async () => {
    setCsrfToken(csrf);
    fetchMock.mockResolvedValue(jsonResponse({ ok: true }));

    await requestJson('/v1/auth/admin/login', {
      method: 'POST',
      body: { username: 'admin', password: 'secret' },
      csrf: 'omit',
    });

    expect(requestHeaders().get('X-CSRF-TOKEN')).toBeNull();
    expect(requestInit().body).toBe(
      JSON.stringify({ username: 'admin', password: 'secret' }),
    );
  });

  it('notifies the unauthorized handler for protected 401 responses', async () => {
    const handler = vi.fn();
    setUnauthorizedHandler(handler);
    fetchMock.mockResolvedValue(jsonResponse(
      { status: 401, error: 'Unauthorized', message: 'Authentication required' },
      401,
    ));

    await expect(requestJson('/v1/team/protected')).rejects.toMatchObject({
      status: 401,
      code: 'Unauthorized',
      message: 'Authentication required',
      kind: 'http',
    });

    expect(handler).toHaveBeenCalledTimes(1);
  });

  it('does not notify the unauthorized handler for 403 responses', async () => {
    const handler = vi.fn();
    setUnauthorizedHandler(handler);
    fetchMock.mockResolvedValue(jsonResponse(
      { status: 403, error: 'Forbidden', message: 'Access denied' },
      403,
    ));

    await expect(requestJson('/v1/team/protected')).rejects.toMatchObject({
      status: 403,
      code: 'Forbidden',
      message: 'Access denied',
    });

    expect(handler).not.toHaveBeenCalled();
  });

  it('can skip the unauthorized handler for bootstrap and login requests', async () => {
    const handler = vi.fn();
    setUnauthorizedHandler(handler);
    fetchMock.mockResolvedValue(jsonResponse(
      { status: 401, error: 'Unauthorized', message: 'Authentication required' },
      401,
    ));

    await expect(requestJson('/v1/auth/me', {
      skipUnauthorizedHandler: true,
    })).rejects.toMatchObject({ status: 401 });

    expect(handler).not.toHaveBeenCalled();
  });

  it('normalizes controller-style API error bodies', async () => {
    fetchMock.mockResolvedValue(jsonResponse({
      timestamp: '2026-01-01T00:00:00Z',
      status: 401,
      code: 'INVALID_CREDENTIALS',
      message: 'Invalid credentials',
      path: '/api/v1/auth/admin/login',
      details: [],
    }, 401));

    await expect(requestJson('/v1/auth/admin/login', {
      method: 'POST',
      body: { username: 'admin', password: 'wrong' },
      csrf: 'omit',
      skipUnauthorizedHandler: true,
    })).rejects.toMatchObject({
      status: 401,
      code: 'INVALID_CREDENTIALS',
      message: 'Invalid credentials',
      details: [],
      kind: 'http',
    });
  });

  it('normalizes network failures without inventing an HTTP status', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

    await expect(requestJson('/v1/auth/me')).rejects.toMatchObject({
      status: null,
      kind: 'network',
      message: 'Failed to fetch',
    });
  });

  it('exposes a normalized error type', () => {
    expect(normalizeError(new Error('boom'))).toBeInstanceOf(ApiRequestError);
    expect(getCsrfToken()).toBeNull();
  });

  it('notifies the account-inactive handler for 403 ACCOUNT_INACTIVE responses', async () => {
    const unauthorized = vi.fn();
    const inactive = vi.fn();
    setUnauthorizedHandler(unauthorized);
    setAccountInactiveHandler(inactive);
    fetchMock.mockResolvedValue(jsonResponse({
      timestamp: '2026-01-01T00:00:00Z',
      status: 403,
      code: 'ACCOUNT_INACTIVE',
      message: 'Your account has been deactivated. Please contact the administrator.',
      path: '/api/v1/team/protected',
      details: [],
    }, 403));

    await expect(requestJson('/v1/team/protected')).rejects.toMatchObject({
      status: 403,
      code: 'ACCOUNT_INACTIVE',
      kind: 'http',
    });

    expect(inactive).toHaveBeenCalledTimes(1);
    expect(unauthorized).not.toHaveBeenCalled();
  });

  it('calls the account-inactive handler exactly once for concurrent ACCOUNT_INACTIVE responses', async () => {
    const inactive = vi.fn();
    setAccountInactiveHandler(inactive);

    const inactiveBody = {
      timestamp: '2026-01-01T00:00:00Z',
      status: 403,
      code: 'ACCOUNT_INACTIVE',
      message: 'Your account has been deactivated. Please contact the administrator.',
      path: '/api/v1/team/protected',
      details: [],
    };

    fetchMock
      .mockResolvedValueOnce(jsonResponse(inactiveBody, 403))
      .mockResolvedValueOnce(jsonResponse(inactiveBody, 403));

    const [r1, r2] = await Promise.allSettled([
      requestJson('/v1/team/one'),
      requestJson('/v1/team/two'),
    ]);

    expect(r1.status).toBe('rejected');
    expect(r2.status).toBe('rejected');
    if (r1.status === 'rejected') {
      expect(r1.reason).toMatchObject({ status: 403, code: 'ACCOUNT_INACTIVE' });
    }
    if (r2.status === 'rejected') {
      expect(r2.reason).toMatchObject({ status: 403, code: 'ACCOUNT_INACTIVE' });
    }

    expect(inactive).toHaveBeenCalledTimes(1);
  });

  it('does not notify the account-inactive handler for unrelated 403 responses', async () => {
    const inactive = vi.fn();
    setAccountInactiveHandler(inactive);
    fetchMock.mockResolvedValue(jsonResponse(
      { status: 403, error: 'Forbidden', message: 'Access denied' },
      403,
    ));

    await expect(requestJson('/v1/team/protected')).rejects.toMatchObject({
      status: 403,
      code: 'Forbidden',
    });

    expect(inactive).not.toHaveBeenCalled();
  });

  it('does not notify the account-inactive handler when skipUnauthorizedHandler is set', async () => {
    const inactive = vi.fn();
    setAccountInactiveHandler(inactive);
    fetchMock.mockResolvedValue(jsonResponse({
      status: 403,
      code: 'ACCOUNT_INACTIVE',
      message: 'Your account has been deactivated. Please contact the administrator.',
    }, 403));

    await expect(requestJson('/v1/team/protected', { skipUnauthorizedHandler: true }))
      .rejects.toMatchObject({ status: 403, code: 'ACCOUNT_INACTIVE' });

    expect(inactive).not.toHaveBeenCalled();
  });
});
