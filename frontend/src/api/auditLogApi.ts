import { apiRequest } from './httpClient';
import type { AuditLogPageResponse } from '../types/api';

export interface AuditLogParams {
  page?: number;
  size?: number;
  actorId?: string;
  action?: string;
  entityType?: string;
  entityId?: string;
  from?: string;
  to?: string;
}

export function getAuditLogs(params: AuditLogParams = {}): Promise<AuditLogPageResponse> {
  return apiRequest('/v1/admin/audit-logs', { params });
}
