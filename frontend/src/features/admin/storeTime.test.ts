import { describe, expect, it } from 'vitest';
import { fromLocalInput, toLocalInput } from './products/options';

// Staff can work anywhere (this passes in any time zone); dates in the admin are store time, like the lists that show them (I23).

describe('date fields', () => {
  it('are read and shown in store time, whatever the computer says', () => {
    expect(toLocalInput('2027-01-15T14:30:00Z')).toBe('2027-01-15T09:30');
    expect(toLocalInput('2027-07-15T04:00:00Z')).toBe('2027-07-15T00:00');
    expect(fromLocalInput('2027-01-15T09:30')).toBe('2027-01-15T14:30:00.000Z');
    expect(fromLocalInput(toLocalInput('2027-11-07T17:05:00.000Z'))).toBe('2027-11-07T17:05:00.000Z');
    expect(toLocalInput(null)).toBe('');
    expect(fromLocalInput('')).toBeNull();
  });
});
