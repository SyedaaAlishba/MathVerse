import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  clearCsrfToken,
  getCsrfToken,
  setCsrfToken,
  setUnauthorizedHandler,
} from '../../src/api/httpClient';
import {
  ensureCsrfToken,
  fetchCsrfToken,
  fetchCurrentUser,
  loginAdmin,
  loginTeam,
  logout,
} from '../../src/api/authApi';
import type {
  AdminIdentity,
  CsrfResponse,
  TeamIdentity,
} from '../../src/types/auth';

const TEST_BASE_URL = 'http://localhost:8080/api';

const csrf: CsrfResponse = {
  token: 'csrf-token-1',
  headerName: 'X-CSRF-TOKEN',
  parameterName: '_csrf',
};

const admin: AdminIdentity = {
  userId: '11111111-1111-1111-1111-111111111111',
  username: 'admin',
  displayName: 'Administrator',
  role: 'ADMIN',
};

const team: TeamIdentity = {
  teamId: '22222222-2222-2222-2222-222222222222',
  loginId: 'team-one',
  teamName: 'Team One',
  role: 'TEAM',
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
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  clearCsrfToken();
  setUnauthorizedHandler(null);
});

describe('authApi', () => {
  it('bootstraps CSRF from the public endpoint and stores it in memory', async () => {
    fetchMock.mockResolvedValue(jsonResponse(csrf));

    await expect(fetchCsrfToken()).resolves.toEqual(csrf);

    expect(fetchMock.mock.calls[0][0]).toBe(
      'http://localhost:8080/api/v1/auth/csrf',
    );
    expect(requestInit()).toMatchObject({
      method: 'GET',
      credentials: 'include',
    });
    expect(getCsrfToken()).toEqual(csrf);
  });

  it('reuses a cached CSRF token', async () => {
    setCsrfToken(csrf);

    await expect(ensureCsrfToken()).resolves.toEqual(csrf);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('logs in an admin with the exact DTO and no CSRF header', async () => {
    setCsrfToken(csrf);
    fetchMock.mockResolvedValue(jsonResponse(admin));

    await expect(loginAdmin({
      username: 'admin',
      password: 'secret',
    })).resolves.toEqual(admin);

    expect(fetchMock.mock.calls[0][0]).toBe(
      'http://localhost:8080/api/v1/auth/admin/login',
    );
    expect(requestInit()).toMatchObject({
      method: 'POST',
      credentials: 'include',
    });
    expect(requestInit().body).toBe(
      JSON.stringify({ username: 'admin', password: 'secret' }),
    );
    expect(requestHeaders().get('X-CSRF-TOKEN')).toBeNull();
    expect(getCsrfToken()).toBeNull();
  });

  it('logs in a team with the exact DTO and no CSRF header', async () => {
    setCsrfToken(csrf);
    fetchMock.mockResolvedValue(jsonResponse(team));

    await expect(loginTeam({
      loginId: 'team-one',
      password: 'secret',
    })).resolves.toEqual(team);

    expect(fetchMock.mock.calls[0][0]).toBe(
      'http://localhost:8080/api/v1/auth/team/login',
    );
    expect(requestInit().body).toBe(
      JSON.stringify({ loginId: 'team-one', password: 'secret' }),
    );
    expect(requestHeaders().get('X-CSRF-TOKEN')).toBeNull();
    expect(getCsrfToken()).toBeNull();
  });

  it('keeps a failed login distinct from session expiry', async () => {
    const handler = vi.fn();
    setUnauthorizedHandler(handler);
    fetchMock.mockResolvedValue(jsonResponse({
      timestamp: '2026-01-01T00:00:00Z',
      status: 401,
      code: 'INVALID_CREDENTIALS',
      message: 'Invalid credentials',
      path: '/api/v1/auth/admin/login',
      details: [],
    }, 401));

    await expect(loginAdmin({
      username: 'admin',
      password: 'wrong',
    })).rejects.toMatchObject({
      status: 401,
      code: 'INVALID_CREDENTIALS',
    });

    expect(handler).not.toHaveBeenCalled();
  });

  it('verifies the current session through /me', async () => {
    fetchMock.mockResolvedValue(jsonResponse(team));

    await expect(fetchCurrentUser()).resolves.toEqual(team);

    expect(fetchMock.mock.calls[0][0]).toBe(
      'http://localhost:8080/api/v1/auth/me',
    );
    expect(requestInit()).toMatchObject({ method: 'GET' });
  });

  it('logs out with a CSRF header and clears the token on success', async () => {
    setCsrfToken(csrf);
    fetchMock.mockResolvedValue(jsonResponse({ message: 'Logged out' }));

    await expect(logout()).resolves.toEqual({ message: 'Logged out' });

    expect(fetchMock.mock.calls[0][0]).toBe(
      'http://localhost:8080/api/v1/auth/logout',
    );
    expect(requestInit()).toMatchObject({ method: 'POST' });
    expect(requestHeaders().get('X-CSRF-TOKEN')).toBe(csrf.token);
    expect(getCsrfToken()).toBeNull();
  });

  it('fetches CSRF before logout when no token is cached', async () => {
    fetchMock
      .mockResolvedValueOnce(jsonResponse(csrf))
      .mockResolvedValueOnce(jsonResponse({ message: 'Logged out' }));

    await logout();

    expect(fetchMock.mock.calls[0][0]).toBe(
      'http://localhost:8080/api/v1/auth/csrf',
    );
    expect(fetchMock.mock.calls[1][0]).toBe(
      'http://localhost:8080/api/v1/auth/logout',
    );
    expect(requestHeaders(1).get('X-CSRF-TOKEN')).toBe(csrf.token);
  });

  it('keeps the CSRF token when logout fails with 403', async () => {
    setCsrfToken(csrf);
    fetchMock.mockResolvedValue(jsonResponse(
      { status: 403, error: 'Forbidden', message: 'Access denied' },
      403,
    ));

    await expect(logout()).rejects.toMatchObject({ status: 403 });

    expect(getCsrfToken()).toEqual(csrf);
  });
});
