/**
 * Living design system reference. Development builds only: it is developer documentation, so its
 * English text is not in the locale files (see docs/DECISIONS.md). docs/design-system.md describes the rules.
 */
import { useState, type ReactNode } from 'react';
import { ArrowUpDown, Heart, PackageOpen, Search, ServerCrash, ShoppingBag } from 'lucide-react';
import { LogoMark, Wordmark } from '@/components/brand/Logo';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Dialog } from '@/components/ui/Dialog';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { Checkbox, SelectField, TextField } from '@/components/ui/Field';
import { SizeGrid } from '@/components/ui/SizeGrid';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { usePageTitle } from '@/lib/usePageTitle';

const COLOURS = [
  ['ink', '#111214', 'Headings, text, primary buttons', 'bg-ink'],
  ['charcoal', '#24272B', 'Header, navigation, footer', 'bg-charcoal'],
  ['paper', '#FFFFFF', 'Main background', 'bg-paper'],
  ['offwhite', '#F4F4F1', 'Product image background, alternate sections', 'bg-offwhite'],
  ['line', '#D9DAD5', 'Borders and dividers', 'bg-line'],
  ['curb', '#FFC400', 'Accent: selected states, highlights; always with ink text', 'bg-curb'],
  ['brick', '#B3391F', 'Sale prices, errors', 'bg-brick'],
  ['moss', '#2F6B4F', 'In stock, success', 'bg-moss'],
  ['steel', '#5C6066', 'Secondary text (6.3:1 on paper)', 'bg-steel'],
] as const;

const TYPE_SCALE = [
  ['display', 'text-display font-wide', 'STEP INTO'],
  ['3xl / h1', 'text-3xl font-display font-extrabold', 'Men’s running shoes'],
  ['2xl / h2', 'text-2xl font-display font-extrabold', 'New arrivals'],
  ['xl / h3', 'text-xl font-display font-extrabold', 'Order summary'],
  ['lg', 'text-lg', 'Lead paragraph for category introductions.'],
  ['base', 'text-base', 'Body text and form values. Public Sans, 16px.'],
  ['sm', 'text-sm', 'Labels, secondary lines, helper text.'],
  ['xs', 'text-xs uppercase tracking-wider font-bold', 'Badges and eyebrows'],
] as const;

const SPACING = [1, 2, 3, 4, 6, 8, 12, 16, 24];

const SIZES = ['7', '7.5', '8', '8.5', '9', '9.5', '10', '10.5', '11', '11.5', '12', '13'].map((label, i) => ({
  value: label,
  label,
  available: ![2, 7, 11].includes(i),
}));

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="border-t border-line py-12">
      <h2 className="mb-6 text-2xl">{title}</h2>
      {children}
    </section>
  );
}

export function DesignSystemPage() {
  usePageTitle('Design system');
  const [size, setSize] = useState<string | null>('9');
  const [sort, setSort] = useState('recommended');
  const [modalOpen, setModalOpen] = useState(false);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [loading, setLoading] = useState(false);

  return (
    <div className="mx-auto max-w-[90rem] px-4 py-12 sm:px-8">
      <p className="text-xs font-bold uppercase tracking-wider text-steel">Development reference</p>
      <h1 className="mt-2 text-3xl">Block &amp; Sole design system</h1>
      <p className="mt-3 max-w-2xl text-lg text-steel">
        One type family, one palette, one spacing scale. Shopping pages stay quiet, campaign pages are loud, admin is
        practical.
      </p>

      <Section title="Logo">
        <div className="grid gap-4 md:grid-cols-2">
          <Card className="flex items-center gap-8">
            <Wordmark label="Block & Sole wordmark, dark" className="h-6" />
            <LogoMark label="Block & Sole mark, dark" className="size-12" />
          </Card>
          <Card className="on-dark flex items-center gap-8 border-charcoal bg-charcoal">
            <Wordmark tone="light" label="Block & Sole wordmark, light" className="h-6" />
            <LogoMark tone="light" label="Block & Sole mark, light" className="size-12" />
          </Card>
        </div>
      </Section>

      <Section title="Colour">
        <ul className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-5">
          {COLOURS.map(([name, hex, use, swatch]) => (
            <li key={name} className="overflow-hidden rounded-card border border-line">
              <div className={`h-20 ${swatch}`} />
              <div className="p-3">
                <p className="font-semibold">{name}</p>
                <p className="font-mono text-xs text-steel">{hex}</p>
                <p className="mt-1 text-sm text-steel">{use}</p>
              </div>
            </li>
          ))}
        </ul>
      </Section>

      <Section title="Type">
        <p className="mb-6 text-steel">Archivo (variable width and weight) for headings; Public Sans for body and UI. Both self-hosted.</p>
        <dl className="flex flex-col gap-5">
          {TYPE_SCALE.map(([name, classes, sample]) => (
            <div key={name} className="grid items-baseline gap-2 md:grid-cols-[10rem_1fr]">
              <dt className="font-mono text-xs text-steel">{name}</dt>
              <dd className={`${classes} overflow-hidden`}>{sample}</dd>
            </div>
          ))}
        </dl>
      </Section>

      <Section title="Spacing (4px base)">
        <div className="flex flex-wrap items-end gap-4">
          {SPACING.map((step) => (
            <div key={step} className="flex flex-col items-center gap-2">
              <div className="bg-curb" style={{ width: step * 4, height: step * 4 }} />
              <span className="font-mono text-xs text-steel">{step * 4}px</span>
            </div>
          ))}
        </div>
      </Section>

      <Section title="Buttons">
        <div className="flex flex-wrap items-center gap-3">
          <Button>Add to bag</Button>
          <Button variant="secondary">Save for later</Button>
          <Button variant="accent">Notify me</Button>
          <Button variant="ghost">Clear all</Button>
          <Button variant="danger">Cancel order</Button>
          <Button disabled>Select size</Button>
          <Button
            loading={loading}
            onClick={() => {
              setLoading(true);
              setTimeout(() => setLoading(false), 1500);
            }}
          >
            Place order
          </Button>
          <IconButton label="Search">
            <Search className="size-5" aria-hidden="true" />
          </IconButton>
          <IconButton label="Wishlist">
            <Heart className="size-5" aria-hidden="true" />
          </IconButton>
          <IconButton label="Bag">
            <ShoppingBag className="size-5" aria-hidden="true" />
          </IconButton>
        </div>
        <div className="mt-4 flex flex-wrap items-center gap-3">
          <Button size="sm">Small</Button>
          <Button size="md">Medium</Button>
          <Button size="lg">Large</Button>
        </div>
        <div className="mt-4 max-w-md">
          <Button size="lg" fullWidth>
            Select size
          </Button>
        </div>
      </Section>

      <Section title="Inputs">
        <div className="grid max-w-3xl gap-6 md:grid-cols-2">
          <TextField label="Email" type="email" autoComplete="email" hint="We'll send your order confirmation here." required />
          <TextField label="Postal code" defaultValue="M5V 2T" error="Enter a postal code like M5V 2T6." />
          <SelectField
            label="Province"
            defaultValue="ON"
            options={[
              { value: 'AB', label: 'Alberta' },
              { value: 'BC', label: 'British Columbia' },
              { value: 'ON', label: 'Ontario' },
              { value: 'QC', label: 'Quebec' },
            ]}
          />
          <TextField label="Disabled" defaultValue="Canada" disabled />
          <Checkbox label="Email me about new releases and offers" className="md:col-span-2" />
        </div>
      </Section>

      <Section title="Block-grid size picker">
        <div className="max-w-md">
          <SizeGrid legend="Size (US men's)" options={SIZES} value={size} onChange={setSize} soldOutLabel="sold out" />
          <p className="mt-3 text-sm text-steel" aria-live="polite">
            Selected: {size ?? 'none'}
            {size && !SIZES.find((s) => s.value === size)?.available && ' (sold out: offer "Email me when it’s back")'}
          </p>
        </div>
      </Section>

      <Section title="Badges">
        <div className="flex flex-wrap gap-2">
          <Badge>New</Badge>
          <Badge tone="dark">Members</Badge>
          <Badge tone="accent">Release</Badge>
          <Badge tone="sale">Sale −30%</Badge>
          <Badge tone="success">In stock</Badge>
        </div>
      </Section>

      <Section title="Cards">
        <div className="grid gap-4 md:grid-cols-3">
          <Card>
            <h3 className="text-xl">Order summary</h3>
            <p className="mt-2 text-steel">Cards use a thin line border and 8px radius. No heavy shadows.</p>
          </Card>
          <Card className="bg-offwhite">
            <h3 className="text-xl">Alternate</h3>
            <p className="mt-2 text-steel">Off-white for alternate sections.</p>
          </Card>
          <Card className="bg-curb-soft">
            <h3 className="text-xl">Soft tint</h3>
            <p className="mt-2 text-steel">Admin KPI tints are soft and always paired with a label.</p>
          </Card>
        </div>
      </Section>

      <Section title="Dropdown, dialog, drawer, toasts">
        <div className="flex flex-wrap items-center gap-3">
          <DropdownMenu
            label={`Sort: ${sort}`}
            align="start"
            items={['recommended', 'newest', 'price low to high', 'price high to low'].map((option) => ({
              id: option,
              label: option[0]?.toUpperCase() + option.slice(1),
              checked: sort === option,
              onSelect: () => setSort(option),
              icon: undefined,
            }))}
          />
          <Button variant="secondary" onClick={() => setModalOpen(true)}>
            Open dialog
          </Button>
          <Button variant="secondary" onClick={() => setDrawerOpen(true)} icon={<ArrowUpDown className="size-4" aria-hidden="true" />}>
            Open drawer
          </Button>
          <Button variant="ghost" onClick={() => toast.success('Added to bag: size 9.')}>
            Success toast
          </Button>
          <Button variant="ghost" onClick={() => toast.info('Price updated since you added this item.')}>
            Info toast
          </Button>
          <Button variant="ghost" onClick={() => toast.error('That coupon has expired.')}>
            Error toast
          </Button>
        </div>
        <Dialog
          open={modalOpen}
          onClose={() => setModalOpen(false)}
          title="Remove this item?"
          description="You can add it back from your wishlist."
          footer={
            <>
              <Button variant="ghost" onClick={() => setModalOpen(false)}>
                Keep it
              </Button>
              <Button variant="danger" onClick={() => setModalOpen(false)}>
                Remove
              </Button>
            </>
          }
        >
          <p>Focus stays inside this dialog until it closes. Escape or the backdrop closes it.</p>
        </Dialog>
        <Dialog open={drawerOpen} onClose={() => setDrawerOpen(false)} title="Filters" variant="drawer">
          <p className="text-steel">The full-height drawer is used for filters on phones and for the bag.</p>
        </Dialog>
      </Section>

      <Section title="Loading, empty and error states">
        <div className="grid gap-4 md:grid-cols-3">
          <Card aria-busy="true" aria-label="Loading example">
            <Skeleton className="aspect-square w-full" />
            <Skeleton className="mt-4 h-4 w-3/4" />
            <Skeleton className="mt-2 h-4 w-1/2" />
          </Card>
          <Card>
            <EmptyState
              icon={<PackageOpen className="size-10" aria-hidden="true" />}
              title="Your bag is empty"
              body="Find your next pair and it will show up here."
              className="py-6"
            />
          </Card>
          <Card>
            <ErrorState
              icon={<ServerCrash className="size-10" aria-hidden="true" />}
              title="We couldn't load this"
              body="Please try again in a moment."
              onRetry={() => toast.info('Retrying…')}
              requestId="3f1c9e7a-example"
              className="py-6"
            />
          </Card>
        </div>
      </Section>
    </div>
  );
}
