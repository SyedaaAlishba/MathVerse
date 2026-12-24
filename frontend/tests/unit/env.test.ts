import { afterEach, describe, expect, it, vi } from 'vitest';
import { apiUrl, getApiBaseUrl } from '../../src/config/env';

afterEach(() => {
  vi.unstubAllEnvs();
});

describe('API environment configuration', () => {
  it('composes /v1 paths after the existing /api base without duplication', () => {
    vi.stubEnv('VITE_API_BASE_URL', 'http://localhost:8080/api');

    expect(apiUrl('/v1/auth/me')).toBe('http://localhost:8080/api/v1/auth/me');
  });

  it('normalizes a trailing slash and a missing leading slash', () => {
    vi.stubEnv('VITE_API_BASE_URL', 'http://localhost:8080/api/');

    expect(apiUrl('v1/auth/team/login')).toBe(
      'http://localhost:8080/api/v1/auth/team/login',
    );
  });

  it('fails fast when the API base URL is missing', () => {
    vi.stubEnv('VITE_API_BASE_URL', '');

    expect(() => getApiBaseUrl()).toThrow('VITE_API_BASE_URL');
  });
});
