import { useEffect, useState } from 'react';
import { apiClient } from '../../api/httpClient';
import { getApiBaseUrl } from '../../config/env';

const BACKEND_IMAGE_PREFIX = '/api/v1/question-images/';
const API_IMAGE_PREFIX = '/v1/question-images/';

function getBackendImageApiPath(source: string): string | null {
  if (source.startsWith(BACKEND_IMAGE_PREFIX)) {
    return source.slice('/api'.length);
  }

  try {
    const apiBase = new URL(getApiBaseUrl());
    const apiRoot = apiBase.pathname.replace(/\/+$/, '');
    const backendPrefix = `${apiRoot}${API_IMAGE_PREFIX}`;
    const parsed = new URL(source);
    if (parsed.origin === apiBase.origin && parsed.pathname.startsWith(backendPrefix)) {
      return parsed.pathname.slice(apiRoot.length);
    }
  } catch {
    // Not a backend-hosted image URL; render it as a regular external image.
  }
  return null;
}

function classNames(...values: Array<string | undefined>): string {
  return values.filter(Boolean).join(' ');
}

export function QuestionImage({
  src,
  alt,
  className,
}: {
  src: string | null | undefined;
  alt: string;
  className?: string;
}) {
  const source = typeof src === 'string' ? src.trim() : '';
  const backendApiPath = source ? getBackendImageApiPath(source) : null;
  const [objectUrl, setObjectUrl] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    setFailed(false);
    setObjectUrl(null);
    if (!source || !backendApiPath) return undefined;

    let active = true;
    let createdUrl: string | null = null;

    apiClient
      .get<Blob>(backendApiPath, {
        responseType: 'blob',
        headers: { Accept: 'image/png,image/jpeg' },
      })
      .then(({ data }) => {
        if (!active) return;
        createdUrl = URL.createObjectURL(data);
        setObjectUrl(createdUrl);
      })
      .catch(() => {
        if (active) setFailed(true);
      });

    return () => {
      active = false;
      if (createdUrl) URL.revokeObjectURL(createdUrl);
    };
  }, [source, backendApiPath]);

  if (!source || failed) return null;

  if (!backendApiPath) {
    return (
      <img
        className={classNames('question-image', className)}
        src={source}
        alt={alt}
        loading="lazy"
        decoding="async"
        onError={() => setFailed(true)}
      />
    );
  }

  if (!objectUrl) return null;
  return (
    <img
      className={classNames('question-image', className)}
      src={objectUrl}
      alt={alt}
      decoding="async"
    />
  );
}
