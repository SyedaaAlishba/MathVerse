import '@testing-library/jest-dom/vitest';
import { AxiosError, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { cleanup } from '@testing-library/react';
import { afterEach } from 'vitest';
import { apiClient } from '../../src/api/httpClient';

// Keep the established fetch-based API test mocks while exercising the Axios client.
apiClient.defaults.adapter = async (config: InternalAxiosRequestConfig) => {
  const baseUrl = (config.baseURL ?? '').replace(/\/+$/, '');
  const path = (config.url ?? '').replace(/^\/+/, '');
  const requestUrl = new URL(`${baseUrl}/${path}`);
  if (config.params && typeof config.params === 'object') {
    for (const [key, value] of Object.entries(config.params)) {
      if (value !== undefined && value !== null) requestUrl.searchParams.set(key, String(value));
    }
  }
  const headers = new Headers(config.headers as HeadersInit);
  const method = (config.method ?? 'GET').toUpperCase();
  const response = await fetch(requestUrl.toString(), {
    method,
    headers,
    credentials: 'include',
    body: ['GET', 'HEAD'].includes(method) ? undefined : config.data,
    signal: config.signal as AbortSignal | undefined,
  });
  const text = await response.text();
  let data: unknown = text;
  try {
    data = text === '' ? null : JSON.parse(text) as unknown;
  } catch {
    // Preserve non-JSON response content as text.
  }

  const axiosResponse: AxiosResponse = {
    data,
    status: response.status,
    statusText: response.statusText,
    headers: Object.fromEntries(response.headers.entries()),
    config,
    request: null,
  };
  const validateStatus = config.validateStatus ?? ((status: number) => status >= 200 && status < 300);
  if (!validateStatus(response.status)) {
    throw new AxiosError(
      `Request failed with status code ${response.status}`,
      response.status >= 500 ? AxiosError.ERR_BAD_RESPONSE : AxiosError.ERR_BAD_REQUEST,
      config,
      null,
      axiosResponse,
    );
  }
  return axiosResponse;
};

afterEach(() => {
  cleanup();
});
