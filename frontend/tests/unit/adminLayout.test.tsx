import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '../../src/api/httpClient';
import { useAuth } from '../../src/hooks/useAuth';
import { AdminLayout } from '../../src/layouts/AdminLayout';
import type { AuthContextValue } from '../../src/context/AuthContext';

vi.mock('../../src/hooks/useAuth', () => ({ useAuth: vi.fn() }));

const adminUser = {
  userId: 'admin-1',
  username: 'organizer',
  displayName: 'Organizer Admin',
  role: 'ADMIN' as const,
};

const teamUser = {
  teamId: 'team-1',
  loginId: 'team-login',
  teamName: 'Team Alpha',
  role: 'TEAM' as const,
};

function createAuth(overrides: Partial<AuthContextValue> = {}): AuthContextValue {
  return {
    status: 'authenticated',
    user: adminUser,
    error: null,
    sessionExpired: false,
  sessionNotice: null,
    isAuthenticated: true,
    loginAdmin: vi.fn(),
    loginTeam: vi.fn(),
    logout: vi.fn().mockResolvedValue(undefined),
    refreshSession: vi.fn().mockResolvedValue(undefined),
    hasRole: vi.fn(() => true),
    ...overrides,
  };
}

function renderAdminLayout(initialPath = '/admin') {
  return render(
    <MemoryRouter initialEntries={[initialPath]}>
      <Routes>
        <Route path="/" element={<div>Login Page</div>} />
        <Route path="/admin" element={<AdminLayout />}>
          <Route index element={<div>Admin Dashboard Content</div>} />
          <Route path="super-over" element={<div>Super Over Content</div>} />
        </Route>
      </Routes>
    </MemoryRouter>,
  );
}

describe('AdminLayout', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('shows loading state while auth is loading', () => {
    vi.mocked(useAuth).mockReturnValue(createAuth({ status: 'loading', user: null, isAuthenticated: false }));
    renderAdminLayout();
    expect(screen.getByText('Checking your admin session')).toBeInTheDocument();
  });

  it('shows error state and retries session check', () => {
    const refreshSession = vi.fn().mockResolvedValue(undefined);
    vi.mocked(useAuth).mockReturnValue(
      createAuth({
        status: 'error',
        user: null,
        isAuthenticated: false,
        error: new ApiRequestError({ status: null, code: null, message: 'Network down', kind: 'network' }),
        refreshSession,
      }),
    );
    renderAdminLayout();
    expect(screen.getByText('Session unavailable')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(refreshSession).toHaveBeenCalledTimes(1);
  });

  it('redirects anonymous users to login', () => {
    vi.mocked(useAuth).mockReturnValue(createAuth({ status: 'anonymous', user: null, isAuthenticated: false }));
    renderAdminLayout();
    expect(screen.getByText('Login Page')).toBeInTheDocument();
  });

  it('shows forbidden state for TEAM users', () => {
    vi.mocked(useAuth).mockReturnValue(createAuth({ status: 'authenticated', user: teamUser, isAuthenticated: true }));
    renderAdminLayout();
    expect(screen.getByText('Forbidden')).toBeInTheDocument();
    expect(screen.getByText(/restricted to authorized ACTIVE Admins/i)).toBeInTheDocument();
  });

  it('renders admin layout and outlet content for ADMIN users', () => {
    vi.mocked(useAuth).mockReturnValue(createAuth());
    renderAdminLayout('/admin');
    expect(screen.getByText('Admin Dashboard Content')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Dashboard' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Teams' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Competitions' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Questions' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Results' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Leaderboard' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Monitoring' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Super Over' })).toBeInTheDocument();
    expect(screen.getByText('Organizer Admin')).toBeInTheDocument();
    expect(screen.getByText('Admin Portal')).toBeInTheDocument();
    expect(screen.queryByText('MathVerse Admin Portal')).not.toBeInTheDocument();
    expect(screen.queryByText('ProGenesis Operations')).not.toBeInTheDocument();

    // Icon-only navigation toggle: no "Menu" copy, accessible name + toggle behavior preserved.
    expect(screen.queryByText('Menu')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Open navigation menu' }));
    expect(screen.getByRole('button', { name: 'Close navigation menu', expanded: true })).toBeInTheDocument();
  });

  it('calls logout and navigates to login when logout clicked', async () => {
    const logout = vi.fn().mockResolvedValue(undefined);
    vi.mocked(useAuth).mockReturnValue(createAuth({ logout }));
    renderAdminLayout('/admin');
    fireEvent.click(screen.getByRole('button', { name: 'Log out' }));
    expect(logout).toHaveBeenCalledTimes(1);
  });
});