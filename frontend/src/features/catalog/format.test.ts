import { afterEach, describe, expect, it } from 'vitest';
import { setLangForTests } from '@/lib/locale';
import { formatDecimal, formatPercent } from './format';

afterEach(() => setLangForTests('en'));

describe('numbers in the page’s language', () => {
  it('in English', () => {
    expect(formatPercent(0.13)).toBe('13%');
    expect(formatPercent(0.09975)).toBe('9.975%');
    expect(formatDecimal(4)).toBe('4.0');
  });

  it('in French', () => {
    setLangForTests('fr');
    expect(formatPercent(0.09975)).toMatch(/^9,975\s%$/);
    expect(formatDecimal(4.25)).toBe('4,3');
  });
});
