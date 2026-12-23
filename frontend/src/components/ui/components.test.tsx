import { useState } from 'react';
import { act, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { Button } from './Button';
import { Dialog } from './Dialog';
import { DropdownMenu } from './DropdownMenu';
import { TextField } from './Field';
import { SizeGrid } from './SizeGrid';
import { Toaster } from './Toaster';
import { toast, useToasts } from './toast-store';

describe('Button', () => {
  it('blocks clicks and announces busy while loading', async () => {
    const onClick = vi.fn();
    render(
      <Button loading onClick={onClick}>
        Place order
      </Button>,
    );
    const button = screen.getByRole('button', { name: /place order/i });
    expect(button).toBeDisabled();
    expect(button).toHaveAttribute('aria-busy', 'true');
    await userEvent.click(button);
    expect(onClick).not.toHaveBeenCalled();
  });
});

describe('TextField', () => {
  it('links the error to the input and marks it invalid', () => {
    render(<TextField label="Postal code" error="Enter a postal code like M5V 2T6." />);
    const input = screen.getByLabelText('Postal code');
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(input).toHaveAccessibleDescription('Enter a postal code like M5V 2T6.');
    expect(screen.getByRole('alert')).toHaveTextContent('Enter a postal code');
  });
});

describe('SizeGrid', () => {
  function Harness() {
    const [value, setValue] = useState<string | null>(null);
    return (
      <SizeGrid
        legend="Size"
        soldOutLabel="sold out"
        value={value}
        onChange={setValue}
        options={[
          { value: '9', label: '9', available: true },
          { value: '10', label: '10', available: false },
        ]}
      />
    );
  }

  it('selects a size and names sold-out sizes for screen readers', async () => {
    render(<Harness />);
    const nine = screen.getByRole('radio', { name: '9' });
    await userEvent.click(nine);
    expect(nine).toBeChecked();
    expect(screen.getByRole('radio', { name: '10, sold out' })).toBeInTheDocument();
  });
});

describe('Dialog', () => {
  it('opens as a labelled modal and closes on Escape', async () => {
    const onClose = vi.fn();
    render(
      <Dialog open onClose={onClose} title="Remove this item?">
        <p>Body</p>
      </Dialog>,
    );
    const dialog = screen.getByRole('dialog', { name: 'Remove this item?', hidden: true });
    expect(dialog).toHaveAttribute('open');
    act(() => {
      dialog.dispatchEvent(new Event('cancel', { cancelable: true }));
    });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('closes from its close button', async () => {
    const onClose = vi.fn();
    render(
      <Dialog open onClose={onClose} title="Filters">
        <p>Body</p>
      </Dialog>,
    );
    await userEvent.click(screen.getByRole('button', { name: 'Close', hidden: true }));
    expect(onClose).toHaveBeenCalled();
  });
});

describe('DropdownMenu', () => {
  it('supports arrow keys, selection and returns focus on Escape', async () => {
    const onNewest = vi.fn();
    render(
      <DropdownMenu
        label="Sort"
        items={[
          { id: 'rec', label: 'Recommended', onSelect: vi.fn() },
          { id: 'new', label: 'Newest', onSelect: onNewest },
        ]}
      />,
    );
    const trigger = screen.getByRole('button', { name: 'Sort' });
    trigger.focus();
    await userEvent.keyboard('{ArrowDown}');
    const menu = screen.getByRole('menu');
    expect(within(menu).getByRole('menuitem', { name: 'Recommended' })).toHaveFocus();
    await userEvent.keyboard('{ArrowDown}');
    expect(within(menu).getByRole('menuitem', { name: 'Newest' })).toHaveFocus();
    await userEvent.keyboard('{Escape}');
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(trigger).toHaveFocus();

    await userEvent.click(trigger);
    await userEvent.click(screen.getByRole('menuitem', { name: 'Newest' }));
    expect(onNewest).toHaveBeenCalled();
  });
});

describe('Toaster', () => {
  it('announces errors assertively and other messages politely', () => {
    useToasts.setState({ toasts: [] });
    render(<Toaster />);
    act(() => {
      toast.error('That coupon has expired.');
      toast.success('Added to bag.');
    });
    expect(screen.getByRole('alert')).toHaveTextContent('That coupon has expired.');
    expect(screen.getByRole('status')).toHaveTextContent('Added to bag.');
  });
});

describe('Dialog focus', () => {
  it('goes back to what opened it, also when the dialog is taken off the page', async () => {
    function Harness() {
      const [open, setOpen] = useState(false);
      return (
        <>
          <button type="button" onClick={() => setOpen(true)}>Open it</button>
          {open && <Dialog open onClose={() => setOpen(false)} title="Edit"><button type="button" onClick={() => setOpen(false)}>Done</button></Dialog>}
        </>
      );
    }
    render(<Harness />);
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Open it' }));
    await user.click(screen.getByRole('button', { name: 'Done' }));
    expect(screen.getByRole('button', { name: 'Open it' })).toHaveFocus();
  });
});
