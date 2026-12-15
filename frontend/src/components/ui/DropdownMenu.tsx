import { useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import { ChevronDown } from 'lucide-react';
import { cn } from '@/lib/cn';

export interface MenuItem {
  id: string;
  label: string;
  onSelect: () => void;
  icon?: ReactNode;
  /** Marks the current choice (sort order, size system) with a visible tick and aria-checked. */
  checked?: boolean;
}

interface DropdownMenuProps {
  label: string;
  items: MenuItem[];
  align?: 'start' | 'end';
  /** Custom trigger look (for example an icon in the dark header). Its content must give the button a name. */
  trigger?: { content: ReactNode; className: string };
}

/** WAI-ARIA menu button: arrows, Home/End, Escape returns focus, click outside closes. */
export function DropdownMenu({ label, items, align = 'start', trigger }: DropdownMenuProps) {
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const buttonRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLUListElement>(null);
  const menuId = useId();
  const hasChecked = items.some((i) => i.checked !== undefined);

  useEffect(() => {
    if (!open) return;
    menuRef.current?.querySelectorAll<HTMLElement>('[role^="menuitem"]')[active]?.focus();
  }, [open, active]);

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (event: PointerEvent) => {
      const target = event.target as Node;
      if (!menuRef.current?.contains(target) && !buttonRef.current?.contains(target)) setOpen(false);
    };
    document.addEventListener('pointerdown', onPointerDown);
    return () => document.removeEventListener('pointerdown', onPointerDown);
  }, [open]);

  const openAt = (index: number) => {
    setActive(index);
    setOpen(true);
  };

  const close = (returnFocus: boolean) => {
    setOpen(false);
    if (returnFocus) buttonRef.current?.focus();
  };

  const onButtonKeyDown = (event: KeyboardEvent) => {
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      openAt(0);
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      openAt(items.length - 1);
    }
  };

  const onMenuKeyDown = (event: KeyboardEvent) => {
    const last = items.length - 1;
    const moves: Record<string, number> = {
      ArrowDown: active === last ? 0 : active + 1,
      ArrowUp: active === 0 ? last : active - 1,
      Home: 0,
      End: last,
    };
    if (event.key in moves) {
      event.preventDefault();
      setActive(moves[event.key] ?? 0);
    } else if (event.key === 'Escape') {
      event.preventDefault();
      close(true);
    } else if (event.key === 'Tab') {
      close(false);
    }
  };

  return (
    <div className="relative inline-block">
      <button
        ref={buttonRef}
        type="button"
        aria-haspopup="menu"
        aria-expanded={open}
        aria-controls={open ? menuId : undefined}
        onClick={() => (open ? close(false) : openAt(0))}
        onKeyDown={onButtonKeyDown}
        className={
          trigger?.className ??
          'inline-flex h-11 items-center gap-2 rounded-control border border-line bg-paper px-4 text-sm font-semibold hover:border-ink'
        }
      >
        {trigger ? (
          trigger.content
        ) : (
          <>
            {label}
            <ChevronDown className={cn('size-4 transition-transform', open && 'rotate-180')} aria-hidden="true" />
          </>
        )}
      </button>
      {open && (
        <ul
          ref={menuRef}
          id={menuId}
          role="menu"
          aria-label={label}
          onKeyDown={onMenuKeyDown}
          className={cn(
            'absolute z-50 mt-1 min-w-52 animate-fade-in rounded-card border border-line bg-paper py-1.5 text-ink shadow-pop',
            align === 'end' ? 'right-0' : 'left-0',
          )}
        >
          {items.map((item, index) => (
            <li key={item.id} role="none">
              <button
                type="button"
                role={hasChecked ? 'menuitemradio' : 'menuitem'}
                aria-checked={hasChecked ? Boolean(item.checked) : undefined}
                tabIndex={index === active ? 0 : -1}
                onClick={() => {
                  item.onSelect();
                  close(true);
                }}
                onMouseEnter={() => setActive(index)}
                className="flex w-full items-center gap-2.5 px-4 py-2.5 text-left text-sm hover:bg-offwhite focus-visible:bg-offwhite focus-visible:outline-none"
              >
                {hasChecked && (
                  <span
                    aria-hidden="true"
                    className={cn('size-2.5 shrink-0 border border-ink', item.checked && 'bg-curb')}
                  />
                )}
                {item.icon}
                {item.label}
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
