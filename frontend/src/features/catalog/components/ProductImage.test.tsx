import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { card } from '@/test/apiMock';
import { ProductImage } from './ProductImage';

describe('a product photo that does not load', () => {
  it('keeps its description on the tile that replaces it', () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    render(<ProductImage image={card().image} sizes="100vw" alt="Black shoe, side view" />);
    fireEvent.error(screen.getByRole('img', { name: 'Black shoe, side view' }));
    expect(screen.getByRole('img', { name: 'Black shoe, side view' }).tagName).toBe('DIV');
  });

  it('is left out for screen readers when the photo is decoration', () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    const { container } = render(<ProductImage image={card().image} sizes="100vw" alt="" />);
    fireEvent.error(container.querySelector('img') as HTMLImageElement);
    expect(screen.queryByRole('img')).toBeNull();
    expect(container.firstElementChild?.getAttribute('aria-hidden')).toBe('true');
  });
});
