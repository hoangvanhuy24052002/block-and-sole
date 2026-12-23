import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { describe, expect, it, vi } from 'vitest';
import { PaymentForm } from './PaymentForm';

// Stripe's script comes from Stripe: blocked by an ad blocker or a bad connection, it never arrives.
const loadStripe = vi.hoisted(() => vi.fn());
vi.mock('@stripe/stripe-js', () => ({ loadStripe }));

const START = { orderNumber: 'BS-7K2M9QXA', clientSecret: 'pi_1_secret_2', publishableKey: 'pk_test_x', total: 135.6, currency: 'CAD',
  expiresAt: '2026-12-15T17:15:00Z', status: 'AWAITING_PAYMENT', amountDue: 135.6 };

describe('when Stripe cannot be reached', () => {
  it('says so and loads it again on request', async () => {
    loadStripe.mockRejectedValue(new Error('Failed to load Stripe.js'));
    render(<MemoryRouter><PaymentForm started={START} onPaid={() => undefined} /></MemoryRouter>);
    expect(await screen.findByRole('alert')).toHaveTextContent(/card form didn’t load/);
    expect(loadStripe).toHaveBeenCalledTimes(1);
    await userEvent.setup().click(screen.getByRole('button', { name: 'Try again' }));
    await vi.waitFor(() => expect(loadStripe).toHaveBeenCalledTimes(2));
  });
});
