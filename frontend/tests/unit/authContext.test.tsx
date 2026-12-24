import { StrictMode, useEffect } from 'react';
import { act, render, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider, type AuthContextValue } from '../../src/context/AuthContext';
import { useAuth } from '../../src/hooks/useAuth';
import { MemoryRouter, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import {
  clearCsrfToken,
  getCsrfToken,
  requestJson,
  resetAccountInactiveNotification,
  setAccountInactiveHandler,
  setUnauthorizedHandler,
} from '../../src/api/httpClient';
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

function securityError(status: 401 | 403): Response {
  return jsonResponse({
    status,
    error: status === 401 ? 'Unauthorized' : 'Forbidden',
    message: status === 401 ? 'Authentication required' : 'Access denied',
  }, status);
}

function apiError(status: number, code: string, message: string): Response {
  return jsonResponse({
    timestamp: '2026-01-01T00:00:00Z',
    status,
    code,
    message,
    path: '/api/v1/auth',
    details: [],
  }, status);
}

function urlOf(input: RequestInfo | URL): string {
  if (typeof input === 'string') {
    return input;
  }
  if (input instanceof URL) {
    return input.toString();
  }
  return input.url;
}

function findCall(pathSuffix: string): [RequestInfo | URL, RequestInit?] | undefined {
  return fetchMock.mock.calls.find(
    ([input]) => urlOf(input).endsWith(pathSuffix),
  ) as [RequestInfo | URL, RequestInit?] | undefined;
}

interface AuthProbeProps {
  onChange: (auth: AuthContextValue) => void;
}

function AuthProbe({ onChange }: AuthProbeProps) {
  const auth = useAuth();

  useEffect(() => {
    onChange(auth);
  }, [auth, onChange]);

  return null;
}

function renderAuth(strict = false) {
  let latest: AuthContextValue | undefined;
  const onChange = (value: AuthContextValue) => {
    latest = value;
  };

  const tree = (
    <AuthProvider>
      <AuthProbe onChange={onChange} />
    </AuthProvider>
  );

  const result = render(strict ? <StrictMode>{tree}</StrictMode> : tree);

  return {
    getLatest: () => latest,
    unmount: result.unmount,
  };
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

describe('AuthContext', () => {
  it('restores an existing session and then bootstraps CSRF', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: true });
      }
      if (url.endsWith('/v1/auth/me')) {
        return jsonResponse(admin);
      }
      if (url.endsWith('/v1/auth/csrf')) {
        return jsonResponse(csrf);
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth();

    await waitFor(() => expect(getLatest()?.status).toBe('authenticated'));
    await waitFor(() => expect(getCsrfToken()).toEqual(csrf));

    expect(getLatest()?.user).toEqual(admin);
    expect(getLatest()?.isAuthenticated).toBe(true);
    expect(fetchMock.mock.calls.map(([input]) => urlOf(input))).toEqual([
      'http://localhost:8080/api/v1/auth/session',
      'http://localhost:8080/api/v1/auth/me',
      'http://localhost:8080/api/v1/auth/csrf',
    ]);
  });

  it('treats an unauthenticated session probe as the normal anonymous state', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: false });
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth();

    await waitFor(() => expect(getLatest()?.status).toBe('anonymous'));

    expect(getLatest()?.user).toBeNull();
    expect(getLatest()?.error).toBeNull();
    expect(getLatest()?.sessionExpired).toBe(false);
    expect(findCall('/v1/auth/me')).toBeUndefined();
    expect(findCall('/v1/auth/csrf')).toBeUndefined();
  });

  it('keeps bootstrap server failures in an error state', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ status: 500, error: 'Internal Server Error', message: 'Server error' }, 500);
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth();

    await waitFor(() => expect(getLatest()?.status).toBe('error'));

    expect(getLatest()?.user).toBeNull();
    expect(getLatest()?.error?.status).toBe(500);
    expect(findCall('/v1/auth/csrf')).toBeUndefined();
  });

  it('performs only one bootstrap under React StrictMode', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: false });
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth(true);

    await waitFor(() => expect(getLatest()?.status).toBe('anonymous'));

    const sessionCalls = fetchMock.mock.calls.filter(
      ([input]) => urlOf(input).endsWith('/v1/auth/session'),
    );
    expect(sessionCalls).toHaveLength(1);
  });

  it('logs in an admin, then refreshes CSRF without sending it on login', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: false });
      }
      if (url.endsWith('/v1/auth/me')) {
        return securityError(401);
      }
      if (url.endsWith('/v1/auth/admin/login')) {
        return jsonResponse(admin);
      }
      if (url.endsWith('/v1/auth/csrf')) {
        return jsonResponse(csrf);
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth();

    await waitFor(() => expect(getLatest()?.status).toBe('anonymous'));

    await act(async () => {
      await getLatest()!.loginAdmin({ username: 'admin', password: 'secret' });
    });

    await waitFor(() => expect(getLatest()?.status).toBe('authenticated'));
    await waitFor(() => expect(getCsrfToken()).toEqual(csrf));

    expect(getLatest()?.user).toEqual(admin);
    expect(getLatest()?.hasRole(['ADMIN'])).toBe(true);
    expect(getLatest()?.hasRole(['TEAM'])).toBe(false);

    const loginCall = findCall('/v1/auth/admin/login');
    expect(loginCall).toBeDefined();
    expect((loginCall![1] as RequestInit).body).toBe(
      JSON.stringify({ username: 'admin', password: 'secret' }),
    );
    expect(new Headers((loginCall![1] as RequestInit).headers).get('X-CSRF-TOKEN'))
      .toBeNull();
  });

  it('restores an admin session on a fresh page render after successful login', async () => {
    let sessionEstablished = false;
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: sessionEstablished });
      }
      if (url.endsWith('/v1/auth/me')) {
        return sessionEstablished ? jsonResponse(admin) : securityError(401);
      }
      if (url.endsWith('/v1/auth/admin/login')) {
        sessionEstablished = true;
        return jsonResponse(admin);
      }
      if (url.endsWith('/v1/auth/csrf')) {
        return jsonResponse(csrf);
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const firstRender = renderAuth();
    await waitFor(() => expect(firstRender.getLatest()?.status).toBe('anonymous'));

    await act(async () => {
      await firstRender.getLatest()!.loginAdmin({ username: 'admin', password: 'secret' });
    });
    await waitFor(() => expect(firstRender.getLatest()?.status).toBe('authenticated'));

    // A page refresh creates a fresh in-memory app; only the server-side
    // session persisted by MV_SESSION can restore identity.
    firstRender.unmount();
    clearCsrfToken();
    const refreshedRender = renderAuth();
    await waitFor(() => expect(refreshedRender.getLatest()?.status).toBe('authenticated'));

    expect(refreshedRender.getLatest()?.user).toEqual(admin);
    expect(refreshedRender.getLatest()?.user?.role).toBe('ADMIN');
    expect(refreshedRender.getLatest()?.hasRole(['ADMIN'])).toBe(true);
    expect(refreshedRender.getLatest()?.sessionExpired).toBe(false);
  });

  it('logs in a team and exposes the team role', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: false });
      }
      if (url.endsWith('/v1/auth/me')) {
        return securityError(401);
      }
      if (url.endsWith('/v1/auth/team/login')) {
        return jsonResponse(team);
      }
      if (url.endsWith('/v1/auth/csrf')) {
        return jsonResponse(csrf);
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth();

    await waitFor(() => expect(getLatest()?.status).toBe('anonymous'));

    await act(async () => {
      await getLatest()!.loginTeam({ loginId: 'team-one', password: 'secret' });
    });

    await waitFor(() => expect(getLatest()?.status).toBe('authenticated'));
    await waitFor(() => expect(getCsrfToken()).toEqual(csrf));

    expect(getLatest()?.user).toEqual(team);
    expect(getLatest()?.hasRole(['TEAM'])).toBe(true);
    expect(getLatest()?.hasRole(['ADMIN'])).toBe(false);

    const loginCall = findCall('/v1/auth/team/login');
    expect(loginCall).toBeDefined();
    expect((loginCall![1] as RequestInit).body).toBe(
      JSON.stringify({ loginId: 'team-one', password: 'secret' }),
    );
  });

  it('keeps a failed login as an anonymous login error, not session expiry', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: false });
      }
      if (url.endsWith('/v1/auth/me')) {
        return securityError(401);
      }
      if (url.endsWith('/v1/auth/admin/login')) {
        return apiError(401, 'INVALID_CREDENTIALS', 'Invalid credentials');
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth();

    await waitFor(() => expect(getLatest()?.status).toBe('anonymous'));

    let thrown: unknown;
    await act(async () => {
      try {
        await getLatest()!.loginAdmin({ username: 'admin', password: 'wrong' });
      } catch (error) {
        thrown = error;
      }
    });

    expect(thrown).toMatchObject({
      status: 401,
      code: 'INVALID_CREDENTIALS',
    });
    await waitFor(() => {
      expect(getLatest()?.error?.code).toBe('INVALID_CREDENTIALS');
    });

    expect(getLatest()?.status).toBe('anonymous');
    expect(getLatest()?.sessionExpired).toBe(false);
    expect(findCall('/v1/auth/csrf')).toBeUndefined();
  });

  it('logs out successfully, clears memory CSRF, and clears auth state', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: true });
      }
      if (url.endsWith('/v1/auth/me')) {
        return jsonResponse(admin);
      }
      if (url.endsWith('/v1/auth/csrf')) {
        return jsonResponse(csrf);
      }
      if (url.endsWith('/v1/auth/logout')) {
        return jsonResponse({ message: 'Logged out' });
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth();

    await waitFor(() => expect(getLatest()?.status).toBe('authenticated'));
    await waitFor(() => expect(getCsrfToken()).toEqual(csrf));

    await act(async () => {
      await getLatest()!.logout();
    });

    await waitFor(() => expect(getLatest()?.status).toBe('anonymous'));

    expect(getLatest()?.user).toBeNull();
    expect(getLatest()?.sessionExpired).toBe(false);
    expect(getCsrfToken()).toBeNull();

    const logoutCall = findCall('/v1/auth/logout');
    expect(logoutCall).toBeDefined();
    expect(new Headers((logoutCall![1] as RequestInit).headers).get('X-CSRF-TOKEN'))
      .toBe(csrf.token);
  });

  it('preserves authenticated state when logout fails with a server error', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: true });
      }
      if (url.endsWith('/v1/auth/me')) {
        return jsonResponse(admin);
      }
      if (url.endsWith('/v1/auth/csrf')) {
        return jsonResponse(csrf);
      }
      if (url.endsWith('/v1/auth/logout')) {
        return jsonResponse({
          status: 500,
          error: 'Internal Server Error',
          message: 'Server error',
        }, 500);
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth();

    await waitFor(() => expect(getLatest()?.status).toBe('authenticated'));
    await waitFor(() => expect(getCsrfToken()).toEqual(csrf));

    let thrown: unknown;
    await act(async () => {
      try {
        await getLatest()!.logout();
      } catch (error) {
        thrown = error;
      }
    });

    expect(thrown).toMatchObject({ status: 500 });
    await waitFor(() => expect(getLatest()?.error?.status).toBe(500));

    expect(getLatest()?.status).toBe('authenticated');
    expect(getLatest()?.user).toEqual(admin);
    expect(getCsrfToken()).toEqual(csrf);
  });

  it('clears auth on a protected 401 while preserving state on 403', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: true });
      }
      if (url.endsWith('/v1/auth/me')) {
        return jsonResponse(admin);
      }
      if (url.endsWith('/v1/auth/csrf')) {
        return jsonResponse(csrf);
      }
      if (url.endsWith('/v1/team/protected-401')) {
        return securityError(401);
      }
      if (url.endsWith('/v1/team/protected-403')) {
        return securityError(403);
      }
      throw new Error(`Unexpected request: ${url}`);
    });

    const { getLatest } = renderAuth();

    await waitFor(() => expect(getLatest()?.status).toBe('authenticated'));
    await waitFor(() => expect(getCsrfToken()).toEqual(csrf));

    await expect(requestJson('/v1/team/protected-403')).rejects.toMatchObject({
      status: 403,
    });

    expect(getLatest()?.status).toBe('authenticated');
    expect(getLatest()?.user).toEqual(admin);
    expect(getLatest()?.sessionExpired).toBe(false);
    expect(getCsrfToken()).toEqual(csrf);

    await expect(requestJson('/v1/team/protected-401')).rejects.toMatchObject({
      status: 401,
    });

    await waitFor(() => expect(getLatest()?.status).toBe('anonymous'));

    expect(getLatest()?.user).toBeNull();
    expect(getLatest()?.sessionExpired).toBe(true);
    expect(getCsrfToken()).toBeNull();
  });
});


  it('clears auth and redirects to login once for concurrent ACCOUNT_INACTIVE responses', async () => {
    fetchMock.mockImplementation(async (input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.endsWith('/v1/auth/session')) {
        return jsonResponse({ authenticated: true });
      }
      if (url.endsWith('/v1/auth/me')) {
        return jsonResponse(team);
      }
      if (url.endsWith('/v1/auth/csrf')) {
        return jsonResponse(csrf);
      }
      if (url.endsWith('/v1/team/protected-a') || url.endsWith('/v1/team/protected-b')) {
        return apiError(403, 'ACCOUNT_INACTIVE', 'Your account has been deactivated. Please contact the administrator.');
      }
      throw new Error('Unexpected request: ' + url);
    });

    const locations: string[] = [];
    function LocationTracker() {
      const location = useLocation();
      useEffect(() => {
        locations.push(location.pathname);
      }, [location.pathname]);
      return null;
    }

    function LoginRoute() {
      const auth = useAuth();
      return <div>{auth.sessionNotice ?? (auth.sessionExpired ? 'SESSION_EXPIRED' : 'LOGIN')}</div>;
    }

    function TeamRoute() {
      const auth = useAuth();
      if (auth.status === 'loading') return <div>loading</div>;
      if (!auth.isAuthenticated || auth.user?.role !== 'TEAM') {
        return <Navigate to="/" replace />;
      }
      return <div>TEAM_PROTECTED</div>;
    }

    let latest: AuthContextValue | null = null;
    function Probe() {
      latest = useAuth();
      return null;
    }

    const { unmount } = render(
      <MemoryRouter initialEntries={['/team']}>
        <AuthProvider>
          <LocationTracker />
          <Probe />
          <Routes>
            <Route path="/" element={<LoginRoute />} />
            <Route path="/team" element={<TeamRoute />} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>,
    );

    await waitFor(() => expect(latest?.status).toBe('authenticated'));
    expect((latest as unknown as AuthContextValue).user).toEqual(team);

    const [r1, r2] = await Promise.allSettled([
      requestJson('/v1/team/protected-a'),
      requestJson('/v1/team/protected-b'),
    ]);

    expect(r1.status).toBe('rejected');
    expect(r2.status).toBe('rejected');

    await waitFor(() => expect(latest?.status).toBe('anonymous'));
    const anon = latest as unknown as AuthContextValue;
    expect(anon.user).toBeNull();
    expect(anon.sessionExpired).toBe(false);
    expect(anon.sessionNotice).toBe('Your account has been deactivated. Please contact the administrator.');
    expect(getCsrfToken()).toBeNull();

    await waitFor(() => {
      expect(locations[locations.length - 1]).toBe('/');
    });

    const redirectsToLogin = locations.filter((p) => p === '/').length;
    expect(redirectsToLogin).toBe(1);

    unmount();
  });
