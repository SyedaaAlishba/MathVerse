import axios, {
  AxiosError,
  type AxiosRequestConfig,
  type InternalAxiosRequestConfig,
} from 'axios';
import { getApiBaseUrl } from '../config/env';
import type {
  AuthError,
  AuthErrorKind,
  CsrfResponse,
  ValidationErrorDetail,
} from '../types/auth';

const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS', 'TRACE']);

declare module 'axios' {
  export interface AxiosRequestConfig {
    skipCsrf?: boolean;
    skipUnauthorizedHandler?: boolean;
  }
}

let csrfToken: CsrfResponse | null = null;
let csrfRequest: Promise<CsrfResponse> | null = null;
let unauthorizedHandler: (() => void) | null = null;
let competitionUnavailableHandler: (() => void) | null = null;
let accountInactiveHandler: (() => void) | null = null;
let accountInactiveNotified = false;

export interface RequestOptions {
  method?: string;
  body?: unknown;
  headers?: HeadersInit;
  params?: AxiosRequestConfig['params'];
  signal?: AbortSignal;
  csrf?: 'auto' | 'omit';
  skipUnauthorizedHandler?: boolean;
}

interface ApiRequestErrorOptions {
  status: number | null;
  code: string | null;
  message: string;
  details?: ValidationErrorDetail[];
  kind: AuthErrorKind;
  timestamp?: string | null;
  path?: string | null;
}

export class ApiRequestError extends Error implements AuthError {
  readonly status: number | null;
  readonly code: string | null;
  readonly details: ValidationErrorDetail[];
  readonly kind: AuthErrorKind;
  readonly timestamp: string | null;
  readonly path: string | null;

  constructor(options: ApiRequestErrorOptions) {
    super(options.message);
    this.name = 'ApiRequestError';
    this.status = options.status;
    this.code = options.code;
    this.details = options.details ?? [];
    this.kind = options.kind;
    this.timestamp = options.timestamp ?? null;
    this.path = options.path ?? null;
  }
}

export type ApiErrorCategory =
  | 'unauthorized'
  | 'forbidden'
  | 'not-found'
  | 'conflict'
  | 'service-unavailable'
  | 'http'
  | 'network';

export const apiClient = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL?.trim().replace(/\/+$/, ''),
  withCredentials: true,
  headers: { Accept: 'application/json' },
});

async function retrieveCsrfToken(): Promise<CsrfResponse> {
  if (csrfToken) return csrfToken;
  if (!csrfRequest) {
    csrfRequest = apiClient.get<CsrfResponse>('/v1/auth/csrf', { skipCsrf: true, skipUnauthorizedHandler: true })
      .then(({ data }) => {
        setCsrfToken(data);
        return data;
      })
      .finally(() => {
        csrfRequest = null;
      });
  }
  return csrfRequest;
}

apiClient.interceptors.request.use(async (config: InternalAxiosRequestConfig) => {
  config.baseURL = getApiBaseUrl();
  const method = (config.method ?? 'GET').toUpperCase();
  if (!SAFE_METHODS.has(method) && !config.skipCsrf) {
    const token = await retrieveCsrfToken();
    config.headers.set(token.headerName, token.token);
  }
  return config;
});

apiClient.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    const normalized = normalizeError(error);
    const config = axios.isAxiosError(error)
      ? error.config as AxiosRequestConfig | undefined
      : undefined;
    if (normalized.code === 'COMPETITION_NOT_AVAILABLE' && !config?.skipUnauthorizedHandler) {
      competitionUnavailableHandler?.();
      return Promise.reject(normalized);
    }
    if (normalized.status === 403 && normalized.code === 'ACCOUNT_INACTIVE' && !config?.skipUnauthorizedHandler) {
      if (!accountInactiveNotified) {
        accountInactiveNotified = true;
        accountInactiveHandler?.();
      }
      return Promise.reject(normalized);
    }
    if (normalized.status === 401 && !config?.skipUnauthorizedHandler) {
      unauthorizedHandler?.();
    }
    return Promise.reject(normalized);
  },
);

export function setCsrfToken(token: CsrfResponse): void {
  csrfToken = token;
}

export function getCsrfToken(): CsrfResponse | null {
  return csrfToken;
}

export function clearCsrfToken(): void {
  csrfToken = null;
}

export function setUnauthorizedHandler(handler: (() => void) | null): void {
  unauthorizedHandler = handler;
}

export function setCompetitionUnavailableHandler(handler: (() => void) | null): void {
  competitionUnavailableHandler = handler;
}

export function setAccountInactiveHandler(handler: (() => void) | null): void {
  accountInactiveHandler = handler;
  accountInactiveNotified = false;
}

export function resetAccountInactiveNotification(): void {
  accountInactiveNotified = false;
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  try {
    const response = await apiClient.request<T>({
      url: path,
      method: options.method ?? 'GET',
      data: options.body,
      params: options.params,
      headers: options.headers as AxiosRequestConfig['headers'],
      signal: options.signal,
      skipCsrf: options.csrf === 'omit',
      skipUnauthorizedHandler: options.skipUnauthorizedHandler,
    });
    return response.data;
  } catch (error) {
    throw normalizeError(error);
  }
}

/** Backwards-compatible JSON-named wrapper used by the existing auth module. */
export function requestJson<T>(path: string, options: RequestOptions = {}): Promise<T> {
  return apiRequest<T>(path, options);
}

export function getApiErrorCategory(error: unknown): ApiErrorCategory | null {
  const normalized = normalizeError(error);
  if (normalized.status === 401) return 'unauthorized';
  if (normalized.status === 403) return 'forbidden';
  if (normalized.status === 404) return 'not-found';
  if (normalized.status === 409) return 'conflict';
  if (normalized.status === 503) return 'service-unavailable';
  if (normalized.status !== null) return 'http';
  return normalized.kind === 'network' ? 'network' : null;
}

function parseErrorBody(body: unknown): {
  code: string | null;
  message: string;
  details: ValidationErrorDetail[];
  timestamp: string | null;
  path: string | null;
} {
  if (body === null || typeof body !== 'object') {
    return { code: null, message: '', details: [], timestamp: null, path: null };
  }

  const candidate = body as Record<string, unknown>;
  const code = typeof candidate.code === 'string'
    ? candidate.code
    : typeof candidate.error === 'string'
      ? candidate.error
      : null;
  const message = typeof candidate.message === 'string' ? candidate.message : '';
  const details = Array.isArray(candidate.details)
    ? candidate.details.filter(isValidationDetail)
    : [];
  return {
    code,
    message,
    details,
    timestamp: typeof candidate.timestamp === 'string' ? candidate.timestamp : null,
    path: typeof candidate.path === 'string' ? candidate.path : null,
  };
}

function isValidationDetail(value: unknown): value is ValidationErrorDetail {
  if (value === null || typeof value !== 'object') return false;
  const candidate = value as Record<string, unknown>;
  return typeof candidate.field === 'string' && typeof candidate.message === 'string';
}

export function normalizeError(error: unknown): ApiRequestError {
  if (error instanceof ApiRequestError) return error;

  if (axios.isAxiosError(error)) {
    const axiosError = error as AxiosError<unknown>;
    if (axiosError.response) {
      const parsed = parseErrorBody(axiosError.response.data);
      return new ApiRequestError({
        status: axiosError.response.status,
        code: parsed.code,
        message: parsed.message || axiosError.message || 'Request failed',
        details: parsed.details,
        kind: 'http',
        timestamp: parsed.timestamp,
        path: parsed.path,
      });
    }
    return new ApiRequestError({
      status: null,
      code: null,
      message: axiosError.message || 'Network request failed',
      kind: 'network',
    });
  }

  if (error instanceof Error) {
    return new ApiRequestError({
      status: null,
      code: null,
      message: error.message || 'Network request failed',
      kind: 'network',
    });
  }
  return new ApiRequestError({
    status: null,
    code: null,
    message: 'Network request failed',
    kind: 'network',
  });
}
