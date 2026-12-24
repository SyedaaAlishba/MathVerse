import { useState, type FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { BrandLogo } from '../../components/common/BrandLogo';
import { CosmicBackdrop } from '../../components/common/CosmicBackdrop';
import { FloatingAstronaut } from '../../components/common/FloatingAstronaut';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { LoadingIndicator } from '../../components/ui/LoadingIndicator';
import { TextField } from '../../components/ui/TextField';
import { useAuth } from '../../hooks/useAuth';
import { ApiRequestError, normalizeError } from '../../api/httpClient';
import type { Role } from '../../types/auth';

function loginErrorMessage(error: unknown): string {
  const normalized = normalizeError(error);
  if (normalized.status === 401 || normalized.code === 'INVALID_CREDENTIALS') {
    return 'We could not sign you in. Check your credentials and try again.';
  }
  if (normalized.status === 429 || normalized.code === 'RATE_LIMIT_EXCEEDED') {
    return 'Sign-in is temporarily rate limited. Please wait and try again.';
  }
  if (normalized.status === 403) {
    return 'This account is not permitted to sign in.';
  }
  if (normalized.kind === 'network') {
    return 'Unable to connect. Check your internet connection and try again.';
  }
  return normalized.message || 'Unable to sign in. Please try again.';
}

export function LoginPage() {
  const auth = useAuth();
  const navigate = useNavigate();
  const [accountType, setAccountType] = useState<Role>('TEAM');
  const [identifier, setIdentifier] = useState('');
  const [password, setPassword] = useState('');
  const [passwordVisible, setPasswordVisible] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<{ identifier?: string; password?: string }>({});
  const [formError, setFormError] = useState('');

  if (auth.isAuthenticated && auth.user && !submitting) {
    return <Navigate to={auth.user.role === 'ADMIN' ? '/admin' : '/team'} replace />;
  }

  if (auth.status === 'loading') {
    return (
      <main className="login-status-view">
        <Card className="login-status-card">
          <BrandLogo />
          <LoadingIndicator label="Checking your session" />
        </Card>
      </main>
    );
  }

  if (auth.status === 'error') {
    const message = auth.error instanceof ApiRequestError && auth.error.kind === 'network'
      ? 'Unable to connect and check your session. Check your connection and retry.'
      : auth.error?.message ?? 'Unable to check your session. Please retry.';
    return (
      <main className="login-status-view">
        <Card className="login-status-card" role="alert">
          <BrandLogo />
          <h1>Connection unavailable</h1>
          <p>{message}</p>
          <Button type="button" variant="secondary" onClick={() => void auth.refreshSession()}>
            Retry
          </Button>
        </Card>
      </main>
    );
  }

  const identifierLabel = accountType === 'TEAM' ? 'Team login ID' : 'Admin username';
  const identifierPlaceholder = accountType === 'TEAM' ? 'Enter your team login ID' : 'Enter your username';

  function chooseAccountType(nextType: Role) {
    setAccountType(nextType);
    setIdentifier('');
    setPassword('');
    setFieldErrors({});
    setFormError('');
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setFormError('');
    const errors = {
      identifier: identifier.trim() ? undefined : `${identifierLabel} is required.`,
      password: password.trim() ? undefined : 'Password is required.',
    };
    setFieldErrors(errors);
    if (errors.identifier || errors.password) return;

    setSubmitting(true);
    try {
      const user = accountType === 'TEAM'
        ? await auth.loginTeam({ loginId: identifier, password })
        : await auth.loginAdmin({ username: identifier, password });
      navigate(user.role === 'ADMIN' ? '/admin' : '/team', { replace: true });
    } catch (error) {
      setFormError(loginErrorMessage(error));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <main className="login-shell">
      <CosmicBackdrop />
      <div className="login-layout">
        <header className="login-brand">
          <BrandLogo className="login-brand__logo" />

          <div className="login-brand__copy">
            <h1 className="login-brand__title">MathVerse</h1>
            <p className="login-brand__tagline">EXPLORE. CALCULATE. CONQUER.</p>
          </div>

          <div className="login-brand__stage" aria-hidden="true">
            <FloatingAstronaut />
            <span className="login-brand__glyph login-brand__glyph--pi">π</span>
            <span className="login-brand__glyph login-brand__glyph--plus">+</span>
            <span className="login-brand__glyph login-brand__glyph--integral">∫</span>
            <span className="login-brand__glyph login-brand__glyph--wave">≈</span>
            <span className="login-brand__glyph login-brand__glyph--percent">%</span>
          </div>
        </header>

        <Card className="login-card" aria-labelledby="login-title">
          <div className="login-card__heading">
            <h2 className="login-card__title" id="login-title">Sign in</h2>
            <p className="login-card__subtitle">Use the account assigned to you.</p>
          </div>

          {(auth.sessionNotice || auth.sessionExpired) && (
            <p className="login-session-note" role="status">
              {auth.sessionNotice ?? 'Your session expired. Sign in again to continue.'}
            </p>
          )}

          <form className="login-form" onSubmit={handleSubmit} noValidate>
            <fieldset className="login-account-type">
              <legend className="login-account-type__legend">Account type</legend>
              <div className="login-account-type__options" role="group" aria-label="Account type">
                <button
                  className="login-choice"
                  type="button"
                  aria-pressed={accountType === 'TEAM'}
                  onClick={() => chooseAccountType('TEAM')}
                  disabled={submitting}
                >
                  Team
                </button>
                <button
                  className="login-choice"
                  type="button"
                  aria-pressed={accountType === 'ADMIN'}
                  onClick={() => chooseAccountType('ADMIN')}
                  disabled={submitting}
                >
                  Admin
                </button>
              </div>
            </fieldset>

            <TextField
              id="login-identifier"
              label={identifierLabel}
              autoComplete="username"
              placeholder={identifierPlaceholder}
              value={identifier}
              onChange={(event) => {
                setIdentifier(event.target.value);
                setFieldErrors((current) => ({ ...current, identifier: undefined }));
                setFormError('');
              }}
              error={fieldErrors.identifier}
              disabled={submitting}
              required
            />

            <TextField
              id="login-password"
              label="Password"
              type={passwordVisible ? 'text' : 'password'}
              autoComplete="current-password"
              placeholder="Enter your password"
              value={password}
              onChange={(event) => {
                setPassword(event.target.value);
                setFieldErrors((current) => ({ ...current, password: undefined }));
                setFormError('');
              }}
              error={fieldErrors.password}
              disabled={submitting}
              required
              trailingAction={(
                <button
                  className="login-password-toggle"
                  type="button"
                  onClick={() => setPasswordVisible((visible) => !visible)}
                  aria-label={passwordVisible ? 'Hide password' : 'Show password'}
                  aria-pressed={passwordVisible}
                  disabled={submitting}
                >
                  {passwordVisible ? 'Hide' : 'Show'}
                </button>
              )}
            />

            {formError && <div className="login-feedback" role="alert">{formError}</div>}

            <Button type="submit" fullWidth loading={submitting}>
              {submitting ? 'Signing in' : 'Sign in'}
            </Button>
          </form>
        </Card>
      </div>
    </main>
  );
}
