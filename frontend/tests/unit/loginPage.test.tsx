import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { LoginPage } from '../../src/pages/public/LoginPage';
import { useAuth } from '../../src/hooks/useAuth';
import type { AuthContextValue } from '../../src/context/AuthContext';

vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));

const teamIdentity = {
  teamId: 'team-id',
  loginId: 'team-login',
  teamName: 'Team One',
  role: 'TEAM' as const,
};

const adminIdentity = {
  userId: 'admin-id',
  username: 'event-admin',
  displayName: 'Event Admin',
  role: 'ADMIN' as const,
};

const loginTeam = vi.fn<AuthContextValue['loginTeam']>();
const loginAdmin = vi.fn<AuthContextValue['loginAdmin']>();
const refreshSession = vi.fn<AuthContextValue['refreshSession']>();
const defaultAuth: AuthContextValue = {
  status: 'anonymous',
  user: null,
  error: null,
  sessionExpired: false,
  sessionNotice: null,
  isAuthenticated: false,
  loginAdmin,
  loginTeam,
  logout: vi.fn(),
  refreshSession,
  hasRole: vi.fn(() => false),
};

function renderLogin() {
  return render(
    <MemoryRouter initialEntries={['/']}>
      <Routes>
        <Route path="/" element={<LoginPage />} />
        <Route path="/admin/*" element={<p>Admin destination</p>} />
        <Route path="/team/*" element={<p>Team destination</p>} />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.mocked(useAuth).mockReturnValue(defaultAuth);
  loginTeam.mockReset();
  loginAdmin.mockReset();
  refreshSession.mockReset();
});

describe('LoginPage', () => {
  it('renders the preserved brand asset, account choices, and labeled Team credentials', () => {
    renderLogin();

    expect(screen.getByRole('img', { name: 'ProGenesis' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Team' })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: 'Admin' })).toHaveAttribute('aria-pressed', 'false');
    expect(screen.getByLabelText('Team login ID')).toBeInTheDocument();
    expect(screen.getByLabelText('Password')).toHaveAttribute('type', 'password');
  });

  it('renders the cosmic hero copy beside an unframed logo and hides decoration from AT', () => {
    renderLogin();

    expect(screen.getByRole('heading', { name: 'MathVerse' })).toBeInTheDocument();
    expect(screen.getByText('EXPLORE. CALCULATE. CONQUER.')).toBeInTheDocument();

    const logo = screen.getByRole('img', { name: 'ProGenesis' });
    expect(logo.className).toContain('login-brand__logo');
    expect(document.querySelector('.login-brand__logo-frame')).toBeNull();

    expect(document.querySelector('.login-cosmos')).toHaveAttribute('aria-hidden', 'true');
    expect(document.querySelector('.login-brand__stage')).toHaveAttribute('aria-hidden', 'true');
  });

  it('requires both credentials and associates validation messages with inputs', () => {
    renderLogin();
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(screen.getByText('Team login ID is required.')).toBeInTheDocument();
    expect(screen.getByText('Password is required.')).toBeInTheDocument();
    expect(screen.getByLabelText('Team login ID')).toHaveAttribute('aria-invalid', 'true');
    expect(loginTeam).not.toHaveBeenCalled();
  });

  it('submits Team credentials through the existing session API and navigates to the Team route', async () => {
    loginTeam.mockResolvedValue(teamIdentity);
    renderLogin();
    fireEvent.change(screen.getByLabelText('Team login ID'), { target: { value: 'team-login' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'team-secret' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    await waitFor(() => expect(loginTeam).toHaveBeenCalledWith({
      loginId: 'team-login',
      password: 'team-secret',
    }));
    expect(await screen.findByText('Team destination')).toBeInTheDocument();
  });

  it('submits Admin username credentials through the existing Admin API and navigates to Admin route', async () => {
    loginAdmin.mockResolvedValue(adminIdentity);
    renderLogin();
    fireEvent.click(screen.getByRole('button', { name: 'Admin' }));
    expect(screen.getByLabelText('Admin username')).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Admin username'), { target: { value: 'event-admin' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'admin-secret' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    await waitFor(() => expect(loginAdmin).toHaveBeenCalledWith({
      username: 'event-admin',
      password: 'admin-secret',
    }));
    expect(await screen.findByText('Admin destination')).toBeInTheDocument();
  });

  it('shows a safe authentication error and allows retry after failed login', async () => {
    loginTeam.mockRejectedValue(new ApiRequestError({
      status: 401,
      code: 'INVALID_CREDENTIALS',
      message: 'Invalid credentials',
      kind: 'http',
    }));
    renderLogin();
    fireEvent.change(screen.getByLabelText('Team login ID'), { target: { value: 'team-login' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'wrong-password' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'We could not sign you in. Check your credentials and try again.',
    );
  });

  it('shows a retryable connection message for network failures', async () => {
    loginTeam.mockRejectedValue(new ApiRequestError({
      status: null,
      code: null,
      message: 'Network Error',
      kind: 'network',
    }));
    renderLogin();
    fireEvent.change(screen.getByLabelText('Team login ID'), { target: { value: 'team-login' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'team-secret' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Unable to connect. Check your internet connection and try again.',
    );
  });

  it('redirects an existing authenticated session to its existing role route', async () => {
    vi.mocked(useAuth).mockReturnValue({
      ...defaultAuth,
      status: 'authenticated',
      user: adminIdentity,
      isAuthenticated: true,
    });
    renderLogin();

    expect(await screen.findByText('Admin destination')).toBeInTheDocument();
  });

  it('shows session-check loading and offers retry after a bootstrap failure', async () => {
    vi.mocked(useAuth).mockReturnValue({
      ...defaultAuth,
      status: 'loading',
    });
    const { rerender } = renderLogin();
    expect(screen.getByRole('status')).toHaveTextContent('Checking your session');

    vi.mocked(useAuth).mockReturnValue({
      ...defaultAuth,
      status: 'error',
      error: { status: null, code: null, message: 'Connection failed', details: [], kind: 'network' },
    });
    rerender(
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<LoginPage />} />
          <Route path="/admin/*" element={<p>Admin destination</p>} />
          <Route path="/team/*" element={<p>Team destination</p>} />
        </Routes>
      </MemoryRouter>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(refreshSession).toHaveBeenCalledTimes(1);
  });
});
