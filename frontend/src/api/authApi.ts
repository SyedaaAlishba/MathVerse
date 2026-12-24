import {
  clearCsrfToken,
  getCsrfToken,
  requestJson,
  setCsrfToken,
} from './httpClient';
import type {
  AdminIdentity,
  AdminLoginRequest,
  AuthSessionResponse,
  CsrfResponse,
  LogoutResponse,
  TeamIdentity,
  TeamLoginRequest,
} from '../types/auth';

const AUTH_PATH = '/v1/auth';

export async function fetchCsrfToken(): Promise<CsrfResponse> {
  const csrf = await requestJson<CsrfResponse>(`${AUTH_PATH}/csrf`, {
    method: 'GET',
    skipUnauthorizedHandler: true,
  });

  setCsrfToken(csrf);
  return csrf;
}

export async function ensureCsrfToken(): Promise<CsrfResponse> {
  return getCsrfToken() ?? fetchCsrfToken();
}

/** Public, non-sensitive probe used before requesting the protected identity endpoint. */
export async function fetchSessionStatus(): Promise<AuthSessionResponse> {
  return requestJson<AuthSessionResponse>(`${AUTH_PATH}/session`, {
    method: 'GET',
    skipUnauthorizedHandler: true,
  });
}

export async function fetchCurrentUser(): Promise<AdminIdentity | TeamIdentity> {
  return requestJson<AdminIdentity | TeamIdentity>(`${AUTH_PATH}/me`, {
    method: 'GET',
    skipUnauthorizedHandler: true,
  });
}

export async function loginAdmin(credentials: AdminLoginRequest): Promise<AdminIdentity> {
  const user = await requestJson<AdminIdentity>(`${AUTH_PATH}/admin/login`, {
    method: 'POST',
    body: credentials,
    csrf: 'omit',
    skipUnauthorizedHandler: true,
  });

  clearCsrfToken();
  return user;
}

export async function loginTeam(credentials: TeamLoginRequest): Promise<TeamIdentity> {
  const user = await requestJson<TeamIdentity>(`${AUTH_PATH}/team/login`, {
    method: 'POST',
    body: credentials,
    csrf: 'omit',
    skipUnauthorizedHandler: true,
  });

  clearCsrfToken();
  return user;
}

export async function logout(): Promise<LogoutResponse> {
  await ensureCsrfToken();

  const response = await requestJson<LogoutResponse>(`${AUTH_PATH}/logout`, {
    method: 'POST',
    skipUnauthorizedHandler: true,
  });

  clearCsrfToken();
  return response;
}
