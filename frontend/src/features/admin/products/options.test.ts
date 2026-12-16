import { describe, expect, it } from 'vitest';
import { fromLocalInput, moveItem, precheckImage, toLocalInput } from './options';

describe('moveItem', () => {
  it('moves one item and leaves the original list alone', () => {
    const list = ['a', 'b', 'c', 'd'];
    expect(moveItem(list, 0, 2)).toEqual(['b', 'c', 'a', 'd']);
    expect(moveItem(list, 3, 0)).toEqual(['d', 'a', 'b', 'c']);
    expect(list).toEqual(['a', 'b', 'c', 'd']);
  });

  it('ignores positions outside the list', () => {
    expect(moveItem(['a', 'b'], 0, 5)).toEqual(['a', 'b']);
    expect(moveItem(['a', 'b'], -1, 0)).toEqual(['a', 'b']);
  });
});

describe('precheckImage', () => {
  const file = (type: string, size: number) => new File([new Uint8Array(size)], 'x', { type });

  it('accepts photos the server takes', () => {
    expect(precheckImage(file('image/jpeg', 10))).toBeNull();
    expect(precheckImage(file('image/webp', 10))).toBeNull();
  });

  it('refuses other types and files over 10 MB', () => {
    expect(precheckImage(file('application/pdf', 10))).toBe('admin.images.wrongType');
    expect(precheckImage(file('image/png', 10 * 1024 * 1024 + 1))).toBe('admin.images.tooLarge');
  });
});

describe('local date inputs', () => {
  it('round-trips an instant through the datetime-local value', () => {
    const iso = '2027-03-01T15:30:00.000Z';
    expect(fromLocalInput(toLocalInput(iso))).toBe(iso);
    expect(toLocalInput(undefined)).toBe('');
    expect(fromLocalInput('')).toBeNull();
  });
});
