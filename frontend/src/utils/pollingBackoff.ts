/**
 * Computes the next polling delay in milliseconds using exponential backoff on
 * consecutive failures (2x, 4x, 8x, 16x, capped at 32x of `baseIntervalMs`).
 * When `consecutiveFailures <= 0`, returns `baseIntervalMs`.
 */
export function computePollingDelayMs(
  baseIntervalMs: number,
  consecutiveFailures: number,
): number {
  if (consecutiveFailures <= 0) {
    return baseIntervalMs;
  }
  const exponent = Math.min(consecutiveFailures, 5);
  return baseIntervalMs * (2 ** exponent);
}
