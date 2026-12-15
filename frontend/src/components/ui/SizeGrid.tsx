import { useId } from 'react';
import { cn } from '@/lib/cn';

export interface SizeOption {
  value: string;
  label: string;
  available: boolean;
}

interface SizeGridProps {
  legend: string;
  options: SizeOption[];
  value: string | null;
  onChange: (value: string) => void;
  /** Read out after a sold-out size, e.g. "sold out". */
  soldOutLabel: string;
  name?: string;
}

/**
 * The block-grid size picker, Block & Sole's signature element. Square tiles; the selected size
 * fills with curb yellow; sold-out sizes stay visible, pale and struck through, and remain
 * selectable so the product page can offer "Email me when it's back".
 * Native radios give arrow-key navigation and form semantics for free.
 */
export function SizeGrid({ legend, options, value, onChange, soldOutLabel, name }: SizeGridProps) {
  const autoName = useId();
  return (
    <fieldset>
      <legend className="mb-3 text-sm font-semibold">{legend}</legend>
      <div className="grid grid-cols-4 gap-2 sm:grid-cols-6">
        {options.map((option) => {
          const selected = option.value === value;
          return (
            <label
              key={option.value}
              className={cn(
                'relative flex aspect-square cursor-pointer items-center justify-center border text-sm font-semibold transition-colors duration-150',
                'has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-offset-2 has-[:focus-visible]:outline-ink',
                selected ? 'border-ink bg-curb text-ink' : 'border-line hover:border-ink',
                !option.available && !selected && 'bg-offwhite text-steel',
              )}
            >
              <input
                type="radio"
                name={name ?? autoName}
                value={option.value}
                checked={selected}
                onChange={() => onChange(option.value)}
                className="sr-only"
              />
              {!option.available && (
                <svg aria-hidden="true" className="absolute inset-0 size-full" preserveAspectRatio="none" viewBox="0 0 10 10">
                  <line x1="0" y1="10" x2="10" y2="0" stroke="currentColor" strokeWidth="0.25" vectorEffect="non-scaling-stroke" />
                </svg>
              )}
              <span className={cn(!option.available && 'line-through decoration-1')}>{option.label}</span>
              {!option.available && <span className="sr-only">, {soldOutLabel}</span>}
            </label>
          );
        })}
      </div>
    </fieldset>
  );
}
