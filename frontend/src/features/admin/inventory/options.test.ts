import { describe, expect, it } from 'vitest';
import type { TFunction } from 'i18next';
import { ApiError } from '@/lib/api';
import { actionErrorMessage, adjustedOnHand, costTotal, LOCATION_CODE, signed, statusTone } from './options';

describe('adjustedOnHand', () => {
  it('adds, removes and sets', () => {
    expect(adjustedOnHand(10, 0, 'ADD', 4)).toBe(14);
    expect(adjustedOnHand(10, 0, 'REMOVE', 4)).toBe(6);
    expect(adjustedOnHand(10, 0, 'SET', 3)).toBe(3);
  });

  it('refuses to go below what checkouts hold or below zero', () => {
    expect(adjustedOnHand(10, 3, 'REMOVE', 8)).toBeNull();
    expect(adjustedOnHand(10, 3, 'REMOVE', 7)).toBe(3);
    expect(adjustedOnHand(10, 3, 'SET', 2)).toBeNull();
    expect(adjustedOnHand(2, 0, 'REMOVE', 3)).toBeNull();
  });
});

describe('costTotal', () => {
  it('sums priced lines and rounds to cents', () => {
    expect(costTotal([{ quantity: 6, unitCost: 42.5 }, { quantity: 3, unitCost: 0.1 }])).toBe(255.3);
  });

  it('skips lines without a cost and is null when none has one', () => {
    expect(costTotal([{ quantity: 2, unitCost: 10 }, { quantity: 5, unitCost: null }])).toBe(20);
    expect(costTotal([{ quantity: 2 }])).toBeNull();
  });
});

describe('formatting helpers', () => {
  it('signs stock changes', () => {
    expect(signed(4)).toBe('+4');
    expect(signed(-3)).toBe('−3');
    expect(signed(0)).toBe('0');
  });

  it('accepts location codes like the server', () => {
    expect(LOCATION_CODE.test('ST-MTL-01')).toBe(true);
    expect(LOCATION_CODE.test('st-mtl')).toBe(false);
    expect(LOCATION_CODE.test('ST--MTL')).toBe(false);
  });

  it('tones statuses', () => {
    expect(statusTone('RECEIVED')).toBe('success');
    expect(statusTone('IN_TRANSIT')).toBe('accent');
    expect(statusTone('SOMETHING_NEW')).toBe('neutral');
  });
});

describe('actionErrorMessage', () => {
  const t = ((key: string) => key) as unknown as TFunction;

  it('lists every line the server rejected', () => {
    const error = new ApiError({
      status: 409, code: 'OUT_OF_STOCK', detail: 'Some sizes do not have enough stock at the source.',
      errors: [{ field: 'lines.1', code: 'NotEnoughStock', message: 'SKU-1: only 2 available to send.' },
        { field: 'lines.2', code: 'NotEnoughStock', message: 'SKU-2: only 0 available to send.' }],
    });
    expect(actionErrorMessage(t, error)).toBe('SKU-1: only 2 available to send. SKU-2: only 0 available to send.');
  });

  it('shows the server explanation of a conflict', () => {
    const error = new ApiError({ status: 409, code: 'IN_USE', detail: 'This supplier has purchase orders. Switch it off instead.' });
    expect(actionErrorMessage(t, error)).toBe('This supplier has purchase orders. Switch it off instead.');
  });
});
