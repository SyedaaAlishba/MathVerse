export type Role = 'ADMIN' | 'TEAM';

export interface AdminLoginRequest {
  username: string;
  password: string;
}

export interface TeamLoginRequest {
  loginId: string;
  password: string;
}

export interface AdminIdentity {
  userId: string;
  username: string;
  displayName: string;
  role: 'ADMIN';
}

export interface TeamIdentity {
  teamId: string;
  loginId: string;
  teamName: string;
  role: 'TEAM';
}

export type AdminLoginResponse = AdminIdentity;
export type TeamLoginResponse = TeamIdentity;
export type AuthUser = AdminIdentity | TeamIdentity;

export interface AuthSessionResponse {
  authenticated: boolean;
}

export interface CsrfResponse {
  token: string;
  headerName: string;
  parameterName: string;
}

export interface LogoutResponse {
  message: string;
}

export interface SecurityErrorBody {
  status: number;
  error: string;
  message: string;
}

export interface ValidationErrorDetail {
  field: string;
  message: string;
  rowNumber?: number | null;
}

export interface ApiErrorBody {
  timestamp: string;
  status: number;
  code: string;
  message: string;
  path: string;
  details: ValidationErrorDetail[];
}

export type BackendErrorBody = SecurityErrorBody | ApiErrorBody;

export type AuthErrorKind = 'http' | 'network';

export interface AuthError {
  status: number | null;
  code: string | null;
  message: string;
  details: ValidationErrorDetail[];
  kind: AuthErrorKind;
  timestamp?: string | null;
  path?: string | null;
}

export type AuthStatus = 'loading' | 'authenticated' | 'anonymous' | 'error';

export interface AuthState {
  status: AuthStatus;
  user: AuthUser | null;
  error: AuthError | null;
  sessionExpired: boolean;
  sessionNotice: string | null;
}
