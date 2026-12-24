import {
  createContext,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import {
  ApiRequestError,
  clearCsrfToken,
  normalizeError,
  resetAccountInactiveNotification,
  setAccountInactiveHandler,
  setCompetitionUnavailableHandler,
  setUnauthorizedHandler,
} from '../api/httpClient';
import {
  fetchCsrfToken,
  fetchCurrentUser,
  fetchSessionStatus,
  loginAdmin as loginAdminRequest,
  loginTeam as loginTeamRequest,
  logout as logoutRequest,
} from '../api/authApi';
import { hasAnyRole } from '../features/auth/roleAccess';
import type {
  AdminIdentity,
  AdminLoginRequest,
  AuthError,
  AuthState,
  AuthUser,
  Role,
  TeamIdentity,
  TeamLoginRequest,
} from '../types/auth';

export interface AuthContextValue {
  status: AuthState['status'];
  user: AuthUser | null;
  error: AuthError | null;
  sessionExpired: boolean;
  sessionNotice: string | null;
  isAuthenticated: boolean;
  loginAdmin: (credentials: AdminLoginRequest) => Promise<AdminIdentity>;
  loginTeam: (credentials: TeamLoginRequest) => Promise<TeamIdentity>;
  logout: () => Promise<void>;
  refreshSession: () => Promise<void>;
  hasRole: (roles: readonly Role[]) => boolean;
}

export const AuthContext = createContext<AuthContextValue | null>(null);

const INITIAL_STATE: AuthState = {
  status: 'loading',
  user: null,
  error: null,
  sessionExpired: false, sessionNotice: null,
};

export const COMPETITION_UNAVAILABLE_MESSAGE =
  'This competition is no longer available. Please log in again.';

export const ACCOUNT_INACTIVE_MESSAGE =
  'Your account has been deactivated. Please contact the administrator.';

function toAuthError(error: unknown): AuthError {
  return error instanceof ApiRequestError ? error : normalizeError(error);
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>(INITIAL_STATE);
  const bootstrapStartedRef = useRef(false);
  const operationIdRef = useRef(0);

  const runBootstrap = useCallback(async () => {
    const operationId = operationIdRef.current + 1;
    operationIdRef.current = operationId;

    setState({ status: 'loading', user: null, error: null, sessionExpired: false, sessionNotice: null });

    try {
      // Check the public session probe first. Anonymous visitors must not call
      // the protected identity endpoint, which would correctly return 401 and
      // produce a misleading browser-console error before login.
      const session = await fetchSessionStatus();

      if (operationId !== operationIdRef.current) {
        return;
      }

      if (!session.authenticated) {
        // Anonymous user – do NOT call the protected /auth/me endpoint.
        setState({ status: 'anonymous', user: null, error: null, sessionExpired: false, sessionNotice: null });
        return;
      }

      const user = await fetchCurrentUser();

      if (operationId !== operationIdRef.current) {
        return;
      }

      setState({ status: 'authenticated', user, error: null, sessionExpired: false, sessionNotice: null });

      try {
        await fetchCsrfToken();
      } catch {
        // A valid session must not be discarded when only CSRF bootstrap fails.
      }
    } catch (error) {
      if (operationId !== operationIdRef.current) {
        return;
      }

      const normalized = toAuthError(error);

      if (normalized.status === 401) {
        // /auth/me returned 401 – treat as anonymous (session expired / no credentials).
        setState({ status: 'anonymous', user: null, error: null, sessionExpired: false, sessionNotice: null });
      } else {
        setState({ status: 'error', user: null, error: normalized, sessionExpired: false, sessionNotice: null });
      }
    }
  }, []);

  useEffect(() => {
    if (bootstrapStartedRef.current) {
      return;
    }

    bootstrapStartedRef.current = true;
    void runBootstrap();
  }, [runBootstrap]);

  useEffect(() => {
    setUnauthorizedHandler(() => {
      operationIdRef.current += 1;
      clearCsrfToken();

      setState((current) => ({
        status: 'anonymous',
        user: null,
        error: null,
        sessionExpired: current.user !== null || current.status === 'authenticated',
        sessionNotice: null,
      }));
    });

    return () => setUnauthorizedHandler(null);
  }, []);

  useEffect(() => {
    setCompetitionUnavailableHandler(() => {
      operationIdRef.current += 1;
      clearCsrfToken();
      setState((current) => {
        const wasTeam = current.user?.role === 'TEAM' || current.status === 'authenticated';
        return {
          status: 'anonymous',
          user: null,
          error: null,
          sessionExpired: wasTeam,
          sessionNotice: wasTeam ? COMPETITION_UNAVAILABLE_MESSAGE : null,
        };
      });
    });

    return () => setCompetitionUnavailableHandler(null);
  }, []);

  useEffect(() => {
    setAccountInactiveHandler(() => {
      operationIdRef.current += 1;
      clearCsrfToken();
      setState((current) => {
        if (current.status === 'anonymous' && current.user === null && current.sessionNotice === ACCOUNT_INACTIVE_MESSAGE) {
          return current;
        }
        return {
          status: 'anonymous',
          user: null,
          error: null,
          sessionExpired: false,
          sessionNotice: ACCOUNT_INACTIVE_MESSAGE,
        };
      });
    });

    return () => setAccountInactiveHandler(null);
  }, []);

  const loginAdmin = useCallback(async (credentials: AdminLoginRequest) => {
    const operationId = operationIdRef.current + 1;
    operationIdRef.current = operationId;

    setState((current) => ({ ...current, error: null }));

    try {
      const user = await loginAdminRequest(credentials);

      if (operationId !== operationIdRef.current) {
        return user;
      }

      resetAccountInactiveNotification();
      setState({ status: 'authenticated', user, error: null, sessionExpired: false, sessionNotice: null });

      try {
        await fetchCsrfToken();
      } catch {
        // Login succeeded; CSRF refresh can be retried before the next unsafe request.
      }

      return user;
    } catch (error) {
      if (operationId !== operationIdRef.current) {
        throw toAuthError(error);
      }

      const normalized = toAuthError(error);
      setState((current) => ({
        ...current,
        status: current.user === null ? 'anonymous' : current.status,
        error: normalized,
        sessionExpired: false, sessionNotice: null,
      }));
      throw normalized;
    }
  }, []);

  const loginTeam = useCallback(async (credentials: TeamLoginRequest) => {
    const operationId = operationIdRef.current + 1;
    operationIdRef.current = operationId;

    setState((current) => ({ ...current, error: null }));

    try {
      const user = await loginTeamRequest(credentials);

      if (operationId !== operationIdRef.current) {
        return user;
      }

      resetAccountInactiveNotification();
      setState({ status: 'authenticated', user, error: null, sessionExpired: false, sessionNotice: null });

      try {
        await fetchCsrfToken();
      } catch {
        // Login succeeded; CSRF refresh can be retried before the next unsafe request.
      }

      return user;
    } catch (error) {
      if (operationId !== operationIdRef.current) {
        throw toAuthError(error);
      }

      const normalized = toAuthError(error);
      setState((current) => ({
        ...current,
        status: current.user === null ? 'anonymous' : current.status,
        error: normalized,
        sessionExpired: false, sessionNotice: null,
      }));
      throw normalized;
    }
  }, []);

  const logout = useCallback(async () => {
    const operationId = operationIdRef.current + 1;
    operationIdRef.current = operationId;

    setState((current) => ({ ...current, error: null }));

    try {
      await logoutRequest();

      if (operationId !== operationIdRef.current) {
        return;
      }

      clearCsrfToken();
      setState({ status: 'anonymous', user: null, error: null, sessionExpired: false, sessionNotice: null });
    } catch (error) {
      if (operationId !== operationIdRef.current) {
        return;
      }

      const normalized = toAuthError(error);

      if (normalized.status === 401) {
        clearCsrfToken();
        setState({ status: 'anonymous', user: null, error: null, sessionExpired: true, sessionNotice: null });
        return;
      }

      setState((current) => ({ ...current, error: normalized }));
      throw normalized;
    }
  }, []);

  const hasRole = useCallback(
    (roles: readonly Role[]) => hasAnyRole(state.user, roles),
    [state.user],
  );

  const isAuthenticated = state.status === 'authenticated' && state.user !== null;

  const value = useMemo<AuthContextValue>(() => ({
    status: state.status,
    user: state.user,
    error: state.error,
    sessionExpired: state.sessionExpired,
    sessionNotice: state.sessionNotice,
    isAuthenticated,
    loginAdmin,
    loginTeam,
    logout,
    refreshSession: runBootstrap,
    hasRole,
  }), [
    state.status,
    state.user,
    state.error,
    state.sessionExpired,
    state.sessionNotice,
    isAuthenticated,
    loginAdmin,
    loginTeam,
    logout,
    runBootstrap,
    hasRole,
  ]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
