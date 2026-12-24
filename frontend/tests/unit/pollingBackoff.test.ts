import { describe, expect, it } from 'vitest';
import { computePollingDelayMs } from '../../src/utils/pollingBackoff';

describe('computePollingDelayMs', () => {
  it('returns the base interval when there are no consecutive failures', () => {
    expect(computePollingDelayMs(5_000, 0)).toBe(5_000);
    expect(computePollingDelayMs(5_000, -1)).toBe(5_000);
  });

  it('applies exponential backoff capped at 32x the base interval', () => {
    expect(computePollingDelayMs(5_000, 1)).toBe(10_000);
    expect(computePollingDelayMs(5_000, 2)).toBe(20_000);
    expect(computePollingDelayMs(5_000, 3)).toBe(40_000);
    expect(computePollingDelayMs(5_000, 4)).toBe(80_000);
    expect(computePollingDelayMs(5_000, 5)).toBe(160_000);
    expect(computePollingDelayMs(5_000, 6)).toBe(160_000);
    expect(computePollingDelayMs(5_000, 10)).toBe(160_000);
  });
});
