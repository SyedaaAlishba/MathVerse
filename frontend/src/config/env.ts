export const API_BASE_URL_ENV_KEY = 'VITE_API_BASE_URL';

export function getApiBaseUrl(): string {
  const value = import.meta.env.VITE_API_BASE_URL;

  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error(`${API_BASE_URL_ENV_KEY} must be configured`);
  }

  return value.trim().replace(/\/+$/, '');
}

export function apiUrl(path: string): string {
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  return `${getApiBaseUrl()}${normalizedPath}`;
}
