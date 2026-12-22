import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { mockApi, problem, sentTo, signedIn } from '@/test/apiMock';
import { useAdminProduct } from '../productQueries';
import type { AdminProduct } from '../types';
import { StockStep } from './StockStep';

function product(onHand: number) {
  return {
    id: 1, name: 'Stock Runner', version: 1,
    colourways: [{ id: 5, name: 'Cloud', styleCode: 'SR-1', images: [], version: 1, variants: [
      { id: 9, sku: 'SR-1-9', sizeLabel: '9', sizeSystem: 'US_M', active: true, version: 1, stock: [{ locationId: 3, onHand, reserved: 0 }] },
    ] }],
  } as unknown as AdminProduct;
}

function Editor() {
  const current = useAdminProduct(1);
  return current.data ? <StockStep product={current.data} onNext={() => undefined} /> : null;
}

describe('the stock step', () => {
  it('sends the number the admin saw, and shows the new one when a pair was sold meanwhile', async () => {
    let onHand = 3;
    mockApi({
      '/auth/session': signedIn({ mfa: 'VERIFIED', permissions: ['product.manage', 'stock.manage'] }),
      '/admin/locations': [{ id: 3, code: 'WH', name: 'Warehouse', type: 'WAREHOUSE', shipsOnline: true }],
      '/admin/products/1': () => product(onHand),
      '/admin/colourways/5/stock': () => {
        onHand = 2;
        return problem(409, 'STALE_VERSION', 'Stock changed.');
      },
    });
    render(<QueryClientProvider client={createQueryClient()}><Editor /></QueryClientProvider>);
    const user = userEvent.setup();
    const box = await screen.findByRole('textbox', { name: '9' });
    expect(box).toHaveValue('3');
    await user.clear(box);
    await user.type(box, '4');
    await user.click(screen.getByRole('button', { name: 'Save 1 change' }));
    expect(await screen.findByText(/Stock changed while you were editing/)).toBeInTheDocument();
    expect(sentTo('/admin/colourways/5/stock').map((call) => call.body)).toEqual([{ locationId: 3, quantities: [{ variantId: 9, onHand: 4, seenOnHand: 3 }] }]);
    await expect.poll(() => box).toHaveValue('2');
  });
});
