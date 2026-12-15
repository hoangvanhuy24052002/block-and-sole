import { useEffect, useId, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { useNavigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Search, X } from 'lucide-react';
import { cn } from '@/lib/cn';
import { usePopularSearches, useSuggestions } from '@/features/catalog/queries';
import { Highlighted } from '@/features/catalog/components/ProductCard';
import { ProductImage } from '@/features/catalog/components/ProductImage';
import { formatPrice } from '@/features/catalog/format';
import { clearRecentSearches, rememberSearch, useRecentSearches } from './recentSearches';

interface Option {
  id: string;
  group: string;
  label: string;
  href: string;
  render?: () => React.ReactNode;
}

function useDebounced(value: string, ms: number) {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const t = window.setTimeout(() => setDebounced(value), ms);
    return () => window.clearTimeout(t);
  }, [value, ms]);
  return debounced;
}

/**
 * Search with autocomplete (WAI-ARIA combobox). Empty: recent and popular searches. Typing: matching
 * searches, categories, brands and products. Arrow keys move, Enter opens, Escape closes.
 */
export function SearchBox({ tone = 'dark', autoFocus = false, onDone }: {
  tone?: 'dark' | 'light';
  autoFocus?: boolean;
  onDone?: () => void;
}) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const id = useId();
  const [value, setValue] = useState('');
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(-1);
  const wrapper = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const query = useDebounced(value.trim().toLowerCase().replace(/\s+/g, ' '), 180);
  const suggestions = useSuggestions(query);
  const popular = usePopularSearches();
  const recent = useRecentSearches();

  const options = useMemo<Option[]>(() => {
    const searchHref = (q: string) => `/search?q=${encodeURIComponent(q)}`;
    if (query.length < 2) {
      return [
        ...recent.map((q) => ({ id: `r-${q}`, group: t('search.recent'), label: q, href: searchHref(q) })),
        ...(popular.data?.searches ?? [])
          .filter((q) => !recent.includes(q))
          .map((q) => ({ id: `p-${q}`, group: t('search.popular'), label: q, href: searchHref(q) })),
      ];
    }
    const s = suggestions.data;
    if (!s) return [];
    return [
      ...s.searches.map((q) => ({ id: `s-${q}`, group: t('search.searches'), label: q, href: searchHref(q) })),
      ...s.categories.map((c) => ({ id: `c-${c.href}`, group: t('search.categories'), label: c.label, href: c.href })),
      ...s.brands.map((b) => ({ id: `b-${b.href}`, group: t('search.brands'), label: b.label, href: b.href })),
      ...s.products.map((p) => ({
        id: `x-${p.slug}`,
        group: t('search.products'),
        label: `${p.brand} ${p.name}`,
        href: `/products/${p.slug}?colour=${encodeURIComponent(p.styleCode)}`,
        render: () => (
          <span className="flex items-center gap-3">
            <span className="size-12 shrink-0 bg-offwhite">
              <ProductImage image={p.image} sizes="48px" alt="" />
            </span>
            <span className="flex flex-col">
              <span className="text-sm font-medium"><Highlighted text={`${p.brand} ${p.name}`} query={query} /></span>
              <span className="text-xs text-steel">{formatPrice(p.price)}</span>
            </span>
          </span>
        ),
      })),
    ];
  }, [query, suggestions.data, popular.data, recent, t]);

  // A new query starts with nothing highlighted (reset during render, not in an effect).
  const [activeFor, setActiveFor] = useState(query);
  if (activeFor !== query) {
    setActiveFor(query);
    setActive(-1);
  }

  useEffect(() => {
    if (!open) return;
    const onDown = (e: PointerEvent) => {
      if (!wrapper.current?.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener('pointerdown', onDown);
    return () => document.removeEventListener('pointerdown', onDown);
  }, [open]);

  const go = (href: string, searchText?: string) => {
    if (searchText) rememberSearch(searchText);
    setOpen(false);
    setValue('');
    input.current?.blur();
    onDone?.();
    void navigate(href);
  };

  const submit = () => {
    const q = value.trim();
    if (q.length === 0) return;
    go(`/search?q=${encodeURIComponent(q)}`, q);
  };

  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setOpen(true);
      setActive((i) => Math.min(options.length - 1, i + 1));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setActive((i) => Math.max(-1, i - 1));
    } else if (e.key === 'Enter') {
      e.preventDefault();
      const option = options[active];
      if (open && option) {
        go(option.href, option.href.startsWith('/search') ? option.label : undefined);
      } else {
        submit();
      }
    } else if (e.key === 'Escape') {
      if (open) {
        e.preventDefault();
        setOpen(false);
      } else if (value) {
        setValue('');
      }
    }
  };

  const listId = `${id}-list`;
  const showList = open && (options.length > 0 || (query.length >= 2 && suggestions.isSuccess));
  let lastGroup = '';

  return (
    <div ref={wrapper} className="relative w-full">
      <form
        role="search"
        aria-label={t('search.label')}
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
        className={cn(
          'flex h-10 items-center gap-2 rounded-control px-3',
          tone === 'dark' ? 'bg-ink text-paper ring-1 ring-steel focus-within:ring-paper' : 'bg-offwhite text-ink ring-1 ring-line focus-within:ring-ink',
        )}
      >
        <Search aria-hidden="true" className="size-4 shrink-0 opacity-80" />
        <input
          ref={input}
          type="search"
          role="combobox"
          aria-expanded={showList}
          aria-controls={listId}
          aria-autocomplete="list"
          aria-activedescendant={active >= 0 ? `${id}-o${active}` : undefined}
          aria-label={t('search.label')}
          placeholder={t('search.placeholder')}
          autoComplete="off"
          enterKeyHint="search"
          maxLength={100}
          autoFocus={autoFocus}
          value={value}
          onChange={(e) => {
            setValue(e.target.value);
            setOpen(true);
          }}
          onFocus={() => setOpen(true)}
          onKeyDown={onKeyDown}
          className="h-full min-w-0 flex-1 bg-transparent text-sm outline-none placeholder:text-mist [&::-webkit-search-cancel-button]:hidden"
        />
        {value && (
          <button
            type="button"
            onClick={() => {
              setValue('');
              input.current?.focus();
            }}
            className="rounded-control p-1"
            aria-label={t('search.clear')}
          >
            <X aria-hidden="true" className="size-4" />
          </button>
        )}
      </form>

      {showList && (
        <div className="absolute top-full right-0 left-0 z-50 mt-2 max-h-[70vh] overflow-y-auto rounded-card bg-paper text-ink shadow-pop ring-1 ring-line">
          <ul id={listId} role="listbox" aria-label={t('search.suggestions')} className="py-2">
            {options.map((o, i) => {
              const header = o.group !== lastGroup ? o.group : null;
              lastGroup = o.group;
              return (
                <li key={o.id} role="presentation">
                  {header && (
                    <p role="presentation" className="px-4 pt-3 pb-1 text-[11px] font-bold uppercase tracking-[0.15em] text-steel">
                      {header}
                    </p>
                  )}
                  <div
                    id={`${id}-o${i}`}
                    role="option"
                    aria-selected={i === active}
                    tabIndex={-1}
                    onPointerDown={(e) => e.preventDefault()}
                    onClick={() => go(o.href, o.href.startsWith('/search') ? o.label : undefined)}
                    onPointerMove={() => setActive(i)}
                    className={cn('cursor-pointer px-4 py-2 text-sm', i === active && 'bg-offwhite')}
                  >
                    {o.render ? o.render() : <Highlighted text={o.label} query={query} />}
                  </div>
                </li>
              );
            })}
            {query.length >= 2 && suggestions.isSuccess && options.length === 0 && (
              <li role="presentation" className="px-4 py-3 text-sm text-steel">{t('search.noSuggestions')}</li>
            )}
          </ul>
          {query.length < 2 && recent.length > 0 && (
            <div className="border-t border-line px-4 py-2">
              <button type="button" onClick={clearRecentSearches} className="text-xs font-semibold underline underline-offset-4">
                {t('search.clearRecent')}
              </button>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
