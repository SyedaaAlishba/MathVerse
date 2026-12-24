import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Button } from '../../src/components/ui/Button';
import { Card } from '../../src/components/ui/Card';
import { LoadingIndicator } from '../../src/components/ui/LoadingIndicator';
import { TextField } from '../../src/components/ui/TextField';

describe('shared UI foundation', () => {
  it('renders a full-width primary button and supports a loading state', () => {
    const onClick = vi.fn();
    const { rerender } = render(<Button fullWidth onClick={onClick}>Continue</Button>);
    const button = screen.getByRole('button', { name: 'Continue' });
    expect(button).toHaveClass('mv-button--primary', 'mv-button--full');
    fireEvent.click(button);
    expect(onClick).toHaveBeenCalledTimes(1);

    rerender(<Button loading>Signing in</Button>);
    expect(screen.getByRole('button', { name: 'Signing in' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Signing in' })).toHaveAttribute('aria-busy', 'true');
  });

  it('renders a semantic card surface', () => {
    render(<Card aria-label="Panel">Panel content</Card>);
    expect(screen.getByRole('region', { name: 'Panel' })).toHaveClass('mv-card');
  });

  it('renders a visible input label and linked validation feedback', () => {
    render(<TextField id="account" label="Account name" error="Account name is required." />);
    const input = screen.getByRole('textbox', { name: 'Account name' });
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(input.getAttribute('aria-describedby')).toContain('account-error');
    expect(screen.getByText('Account name is required.')).toBeInTheDocument();
  });

  it('announces loading feedback accessibly', () => {
    render(<LoadingIndicator label="Loading account" />);
    expect(screen.getByRole('status')).toHaveTextContent('Loading account');
  });
});
