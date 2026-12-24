import type { AuthUser, Role } from '../../types/auth';

export function hasRole(user: AuthUser | null, role: Role): boolean {
  return user !== null && user.role === role;
}

export function hasAnyRole(user: AuthUser | null, roles: readonly Role[]): boolean {
  return user !== null && roles.includes(user.role);
}
