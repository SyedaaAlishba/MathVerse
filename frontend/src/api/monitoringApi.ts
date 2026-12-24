import { apiRequest } from './httpClient';
import type { AdminMonitoringResponse } from '../types/api';

let inFlightMonitoringRequest: Promise<AdminMonitoringResponse> | null = null;

/**
 * Read the current monitoring snapshot. React StrictMode deliberately runs
 * mount effects twice in development; sharing one in-flight GET prevents that
 * from issuing duplicate monitoring calls (and duplicate error noise).
 */
export function getAdminMonitoring(): Promise<AdminMonitoringResponse> {
  if (!inFlightMonitoringRequest) {
    inFlightMonitoringRequest = apiRequest<AdminMonitoringResponse>('/v1/admin/monitoring')
      .finally(() => {
        inFlightMonitoringRequest = null;
      });
  }
  return inFlightMonitoringRequest;
}
