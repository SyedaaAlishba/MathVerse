import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { SuperOverQuestionForm } from '../../src/components/admin/SuperOverQuestionForm';
import { createAdminQuestion } from '../../src/api/questionApi';
import type { QuestionInput } from '../../src/types/api';

vi.mock('../../src/api/questionApi', () => ({
  createAdminQuestion: vi.fn(),
}));

function submittedInput(): QuestionInput {
  return vi.mocked(createAdminQuestion).mock.calls[0]![0] as QuestionInput;
}

function bodyContains(text: string) {
  return expect(document.body.textContent).toContain(text);
}

describe('SuperOverQuestionForm', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('renders fixed Super Over scope, HARD difficulty, zero points, no round', () => {
    vi.mocked(createAdminQuestion).mockResolvedValue({} as never);
    const { container } = render(
      <SuperOverQuestionForm submitting={false} serverError={null} onCancel={() => {}} onSubmit={() => {}} />,
    );

    expect(container.querySelector('h2')).toHaveTextContent('Create Super Over question');
    expect(screen.getByRole('button', { name: 'Create Super Over question' })).toBeInTheDocument();
    bodyContains('Scope: SUPER_OVER');
    bodyContains('Difficulty: HARD');
    bodyContains('Points: 0');
    bodyContains('no round assigned');
    bodyContains('None (independent Super Over question bank)');
    ['A', 'B', 'C', 'D'].forEach((label) => {
      expect(screen.getByLabelText(`Option ${label} text`)).toBeInTheDocument();
      expect(screen.getByRole('radio', { name: `Mark option ${label} correct` })).toBeInTheDocument();
    });
    expect(screen.getByRole('radio', { name: 'Mark option A correct', checked: true })).toBeInTheDocument();
  });

  it('typesets math in the question preview', async () => {
    vi.mocked(createAdminQuestion).mockResolvedValue({} as never);
    const { container } = render(
      <SuperOverQuestionForm submitting={false} serverError={null} onCancel={() => {}} onSubmit={() => {}} />,
    );
    fireEvent.change(screen.getByLabelText('Question text'), {
      target: { value: 'If $f(x)=x^2$, find $f(3)$.' },
    });
    await waitFor(() => {
      expect(container.querySelectorAll('.katex').length).toBeGreaterThanOrEqual(2);
    });
  });

  it('rejects blank question text while options are filled', () => {
    vi.mocked(createAdminQuestion).mockResolvedValue({} as never);
    render(<SuperOverQuestionForm submitting={false} serverError={null} onCancel={() => {}} onSubmit={() => {}} />);
    ['A', 'B', 'C', 'D'].forEach((label) => {
      fireEvent.change(screen.getByLabelText(`Option ${label} text`), { target: { value: `Option ${label}` } });
    });
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over question' }));

    bodyContains('Question text must not be blank.');
    expect(createAdminQuestion).not.toHaveBeenCalled();
  });

  it('rejects blank option text while the question is filled', () => {
    vi.mocked(createAdminQuestion).mockResolvedValue({} as never);
    render(<SuperOverQuestionForm submitting={false} serverError={null} onCancel={() => {}} onSubmit={() => {}} />);
    fireEvent.change(screen.getByLabelText('Question text'), { target: { value: 'What is 2 + 2?' } });
    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over question' }));

    bodyContains('Option A text must not be blank.');
    expect(createAdminQuestion).not.toHaveBeenCalled();
  });

  it('submits a valid Super Over question with scope SUPER_OVER / HARD / 0 points / no round', async () => {
    vi.mocked(createAdminQuestion).mockResolvedValue({} as never);
    render(
      <SuperOverQuestionForm
        submitting={false}
        serverError={null}
        onCancel={() => {}}
        onSubmit={(input) => void createAdminQuestion(input)}
      />,
    );

    fireEvent.change(screen.getByLabelText('Question text'), { target: { value: 'What is $2 + 2$?' } });
    fireEvent.change(screen.getByLabelText('Option A text'), { target: { value: '3' } });
    fireEvent.change(screen.getByLabelText('Option B text'), { target: { value: '4' } });
    fireEvent.change(screen.getByLabelText('Option C text'), { target: { value: '5' } });
    fireEvent.change(screen.getByLabelText('Option D text'), { target: { value: '6' } });
    fireEvent.click(screen.getByRole('radio', { name: 'Mark option B correct' }));

    fireEvent.click(screen.getByRole('button', { name: 'Create Super Over question' }));

    await waitFor(() => expect(createAdminQuestion).toHaveBeenCalledTimes(1));
    const input = submittedInput();
    expect(input.questionScope).toBe('SUPER_OVER');
    expect(input.difficulty).toBe('HARD');
    expect(input.points).toBe(0);
    expect(input.roundId).toBeNull();
    expect(input.questionText).toBe('What is $2 + 2$?');
    expect(input.options).toHaveLength(4);
    expect(input.options.map((o) => o.optionLabel)).toEqual(['A', 'B', 'C', 'D']);
    expect(input.options.find((o) => o.optionLabel === 'B')?.isCorrect).toBe(true);
    expect(input.options.find((o) => o.optionLabel === 'A')?.isCorrect).toBe(false);
    expect(input.options.every((o) => o.contentFormat === 'PLAIN_TEXT')).toBe(true);
  });

  it('is disabled while the parent reports submitting', () => {
    render(<SuperOverQuestionForm submitting={true} serverError={null} onCancel={() => {}} onSubmit={() => {}} />);
    expect(screen.getByRole('button', { name: 'Create Super Over question' })).toBeDisabled();
  });
});
