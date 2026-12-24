import { render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { QuestionImage } from '../../src/components/common/QuestionImage';
import { apiClient } from '../../src/api/httpClient';

vi.mock('../../src/api/httpClient', () => ({ apiClient: { get: vi.fn() } }));

const createObjectURL = vi.fn(() => 'blob:question-image');
const revokeObjectURL = vi.fn();

beforeEach(() => {
  vi.mocked(apiClient.get).mockReset();
  createObjectURL.mockClear();
  revokeObjectURL.mockClear();
  Object.defineProperty(URL, 'createObjectURL', { value: createObjectURL, configurable: true });
  Object.defineProperty(URL, 'revokeObjectURL', { value: revokeObjectURL, configurable: true });
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe('QuestionImage', () => {
  it('renders permanent external images with alternative text and preserves responsive sizing classes', () => {
    render(<QuestionImage src="https://example.test/graph.png" alt="Quarterly revenue bar graph" className="competition-question-media" />);

    const image = screen.getByRole('img', { name: 'Quarterly revenue bar graph' });
    expect(image).toHaveAttribute('src', 'https://example.test/graph.png');
    expect(image).toHaveClass('question-image', 'competition-question-media');
    expect(apiClient.get).not.toHaveBeenCalled();
  });

  it('fetches backend-hosted images with credentials-enabled apiClient and renders a blob without leaking API auth headers', async () => {
    const blob = new Blob(['png'], { type: 'image/png' });
    vi.mocked(apiClient.get).mockResolvedValueOnce({ data: blob } as never);
    const imageUrl = '/api/v1/question-images/11111111-1111-4111-8111-111111111111';

    render(<QuestionImage src={imageUrl} alt="Uploaded graph" />);

    const image = await screen.findByRole('img', { name: 'Uploaded graph' });
    expect(image).toHaveAttribute('src', 'blob:question-image');
    expect(apiClient.get).toHaveBeenCalledWith(
      '/v1/question-images/11111111-1111-4111-8111-111111111111',
      expect.objectContaining({ responseType: 'blob', headers: { Accept: 'image/png,image/jpeg' } }),
    );
    expect(apiClient.get).not.toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ headers: expect.objectContaining({ Authorization: expect.anything() }) }));
  });

  it('renders nothing for text-only questions and for images that cannot be loaded', async () => {
    const { container, rerender } = render(<QuestionImage src={null} alt="" />);
    expect(container.querySelector('img')).toBeNull();

    vi.mocked(apiClient.get).mockRejectedValueOnce(new Error('not found'));
    rerender(<QuestionImage src="/api/v1/question-images/11111111-1111-4111-8111-111111111111" alt="Missing" />);
    await waitFor(() => expect(apiClient.get).toHaveBeenCalled());
    await waitFor(() => expect(screen.queryByRole('img')).not.toBeInTheDocument());
  });
});
