import { describe, it, expect } from 'vitest';

describe('JSDOM environment', () => {
  it('document should be defined', () => {
    expect(document).toBeDefined();
  });

  it('window should be defined', () => {
    expect(window).toBeDefined();
  });
});