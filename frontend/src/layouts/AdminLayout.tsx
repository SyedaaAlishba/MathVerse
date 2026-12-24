import { useMemo, useState } from 'react';
import { Navigate, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { BrandLogo } from '../components/common/BrandLogo';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { LoadingIndicator } from '../components/ui/LoadingIndicator';
import { useAuth } from '../hooks/useAuth';
import type { AdminIdentity } from '../types/auth';
import '../styles/adminLayout.css';

function navLinkClassName({ isActive }: { isActive: boolean }): string {
  return isActive ? 'admin-nav__link admin-nav__link--active' : 'admin-nav__link';
}

export function AdminLayout() {
  const auth = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const [loggingOut, setLoggingOut] = useState(false);

  const admin = auth.user?.role === 'ADMIN' ? (auth.user as AdminIdentity) : null;
  const adminLabel = useMemo(() => {
    if (!admin) return 'Admin';
    return admin.displayName || admin.username || 'Admin';
  }, [admin]);

  async function handleLogout() {
    if (loggingOut) return;
    setLoggingOut(true);
    try {
      await auth.logout();
      navigate('/', { replace: true });
    } catch {
      // Keep user in place; auth state/error handling is managed globally.
    } finally {
      setLoggingOut(false);
    }
  }

  if (auth.status === 'loading') {
    return (
      <div className="admin-shell">
        <main className="admin-shell__status" aria-live="polite">
          <Card className="admin-shell__status-card">
            <BrandLogo />
            <LoadingIndicator label="Checking your admin session" />
          </Card>
        </main>
      </div>
    );
  }

  if (auth.status === 'error') {
    return (
      <div className="admin-shell">
        <main className="admin-shell__status" role="alert">
          <Card className="admin-shell__status-card">
            <BrandLogo />
            <h1 className="admin-shell__status-title">Session unavailable</h1>
            <p className="admin-shell__status-text">{auth.error?.message ?? 'Unable to verify your session.'}</p>
            <Button type="button" variant="secondary" onClick={() => void auth.refreshSession()}>
              Retry
            </Button>
          </Card>
        </main>
      </div>
    );
  }

  if (auth.status === 'anonymous' || !auth.isAuthenticated) {
    return <Navigate to="/" replace />;
  }

  if (auth.user?.role !== 'ADMIN') {
    return (
      <div className="admin-shell">
        <main className="admin-shell__status" role="alert">
          <Card className="admin-shell__status-card">
            <BrandLogo />
            <h1 className="admin-shell__status-title">Forbidden</h1>
            <p className="admin-shell__status-text">
              This area is restricted to authorized ACTIVE Admins. Team accounts cannot access admin screens.
            </p>
            <Button type="button" variant="secondary" onClick={() => navigate('/', { replace: true })}>
              Go to sign in
            </Button>
          </Card>
        </main>
      </div>
    );
  }

  return (
    <div className="admin-shell">
      <a className="admin-skip-link" href="#admin-main-content">
        Skip to main content
      </a>

      <div className="admin-shell__frame">
        <header className="admin-header">
          <div className="admin-header__left">
            <div className="admin-header__brand">
              <BrandLogo className="admin-header__logo" />
              <p className="admin-header__title">Admin Portal</p>
            </div>
          </div>

          <div className="admin-header__right">
            <Button
              type="button"
              variant="ghost"
              className="admin-header__nav-toggle"
              onClick={() => setSidebarOpen((open) => !open)}
              aria-label={sidebarOpen ? 'Close navigation menu' : 'Open navigation menu'}
              aria-expanded={sidebarOpen}
              aria-controls="admin-sidebar-nav"
            >
              <span
                className={sidebarOpen ? 'admin-header__nav-icon admin-header__nav-icon--open' : 'admin-header__nav-icon'}
                aria-hidden="true"
              />
            </Button>
            <div className="admin-header__identity" aria-label="Signed in admin">
              <span className="admin-header__identity-label">Signed in as</span>
              <span className="admin-header__identity-name">{adminLabel}</span>
            </div>
            <Button
              type="button"
              variant="secondary"
              onClick={() => void handleLogout()}
              loading={loggingOut}
              disabled={loggingOut}
            >
              Log out
            </Button>
          </div>
        </header>

        {sidebarOpen && (
          <button
            type="button"
            className="admin-sidebar-overlay"
            aria-label="Close navigation menu"
            onClick={() => setSidebarOpen(false)}
          />
        )}

        <div className="admin-shell__body">
          <aside
            id="admin-sidebar-nav"
            className={sidebarOpen ? 'admin-sidebar admin-sidebar--open' : 'admin-sidebar'}
            aria-label="Admin navigation"
          >
            <div className="admin-sidebar__section">
              <p className="admin-sidebar__section-label">Navigation</p>
              <nav className="admin-nav" aria-label="Primary admin navigation">
                <NavLink
                  to="/admin"
                  end
                  className={navLinkClassName}
                  onClick={() => setSidebarOpen(false)}
                >
                  Dashboard
                </NavLink>
                <NavLink
                  to="/admin/teams"
                  className={navLinkClassName}
                  onClick={() => setSidebarOpen(false)}
                >
                  Teams
                </NavLink>
                <NavLink
                  to="/admin/competitions"
                  className={navLinkClassName}
                  onClick={() => setSidebarOpen(false)}
                >
                  Competitions
                </NavLink>
                <NavLink
                  to="/admin/questions"
                  className={navLinkClassName}
                  onClick={() => setSidebarOpen(false)}
                >
                  Questions
                </NavLink>
                <NavLink
                  to="/admin/results"
                  className={navLinkClassName}
                  onClick={() => setSidebarOpen(false)}
                >
                  Results
                </NavLink>
                <NavLink
                  to="/admin/leaderboard"
                  className={navLinkClassName}
                  onClick={() => setSidebarOpen(false)}
                >
                  Leaderboard
                </NavLink>
                <NavLink
                  to="/admin/monitoring"
                  className={navLinkClassName}
                  onClick={() => setSidebarOpen(false)}
                >
                  Monitoring
                </NavLink>
                <NavLink
                  to="/admin/super-over"
                  className={navLinkClassName}
                  onClick={() => setSidebarOpen(false)}
                >
                  Super Over
                </NavLink>
              </nav>
            </div>

            <div className="admin-sidebar__footer">
              <p className="admin-sidebar__footer-title">Current route</p>
              <p className="admin-sidebar__footer-text">{location.pathname}</p>
            </div>
          </aside>

          <main id="admin-main-content" className="admin-main" tabIndex={-1}>
            <Outlet />
          </main>
        </div>
      </div>
    </div>
  );
}