import { describe, expect, it } from 'vitest';
import { hasAnyRole, hasRole } from '../../src/features/auth/roleAccess';
import type { AdminIdentity, TeamIdentity } from '../../src/types/auth';

const admin: AdminIdentity = {
  userId: '11111111-1111-1111-1111-111111111111',
  username: 'admin',
  displayName: 'Administrator',
  role: 'ADMIN',
};

const team: TeamIdentity = {
  teamId: '22222222-2222-2222-2222-222222222222',
  loginId: 'team-one',
  teamName: 'Team One',
  role: 'TEAM',
};

describe('role access', () => {
  it('matches the exact authenticated role', () => {
    expect(hasRole(admin, 'ADMIN')).toBe(true);
    expect(hasRole(admin, 'TEAM')).toBe(false);
    expect(hasRole(team, 'TEAM')).toBe(true);
    expect(hasRole(team, 'ADMIN')).toBe(false);
  });

  it('rejects anonymous users', () => {
    expect(hasRole(null, 'ADMIN')).toBe(false);
    expect(hasAnyRole(null, ['ADMIN', 'TEAM'])).toBe(false);
  });

  it('supports admin and team route allowances', () => {
    expect(hasAnyRole(admin, ['ADMIN'])).toBe(true);
    expect(hasAnyRole(team, ['TEAM'])).toBe(true);
    expect(hasAnyRole(admin, ['TEAM'])).toBe(false);
    expect(hasAnyRole(team, ['ADMIN'])).toBe(false);
    expect(hasAnyRole(team, ['ADMIN', 'TEAM'])).toBe(true);
  });
});
