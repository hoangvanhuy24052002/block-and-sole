import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';

/**
 * A 3 x 3 block grid with one block "lit", the same idea as the logo mark and the size picker.
 * `lit` is the index (0–8) of the highlighted block.
 */
function BlockMark({ lit, className, blockClass, litClass }: { lit: number; className?: string; blockClass: string; litClass: string }) {
  return (
    <div aria-hidden="true" className={cn('grid grid-cols-3 grid-rows-3', className)}>
      {Array.from({ length: 9 }, (_, i) => (
        <div key={i} className={i === lit ? litClass : blockClass} />
      ))}
    </div>
  );
}

const PILLARS = ['culture', 'comfort', 'sole'] as const;

/**
 * Phase 1 homepage. Composition follows the campaign reference (two equal panels edge to edge,
 * vertical type up the left edge, a short title top right) without photography, which arrives with
 * the catalogue in Phase 2. Admin-managed sections replace the brand section from Phase 10.
 */
export function HomePage() {
  const { t } = useTranslation();
  usePageTitle(t('home.title'));

  return (
    <>
      <section
        aria-labelledby="hero-title"
        className="grid md:min-h-[clamp(34rem,calc(100dvh-7.25rem),54rem)] md:grid-cols-2"
      >
        {/* Left panel: headline */}
        <div className="relative flex flex-col justify-end gap-5 bg-offwhite px-6 pt-16 pb-10 sm:px-10 md:pt-24 md:pb-14 md:pl-28 lg:pl-32">
          <p
            aria-hidden="true"
            className="font-wide hidden text-lg text-ink md:absolute md:top-10 md:bottom-10 md:left-9 md:block md:text-vertical md:whitespace-nowrap lg:text-xl"
          >
            {t('home.heroKicker')}
          </p>
          <p className="text-xs font-bold uppercase tracking-[0.2em] text-steel">{t('home.heroEyebrow')}</p>
          <h1 id="hero-title" className="font-wide max-w-[12ch] text-display text-ink">
            {t('home.heroHeadline')}
          </h1>
          <p className="max-w-md text-lg text-steel">{t('home.heroBody')}</p>
        </div>

        {/* Right panel: the colour comes from one bold brand block, not from decoration everywhere. */}
        <div className="relative flex aspect-[4/3] flex-col justify-between bg-curb p-6 sm:p-10 md:aspect-auto">
          <p aria-hidden="true" className="font-wide self-end text-right text-3xl leading-none text-ink lg:text-5xl">
            {t('home.heroPanelTitle')}
          </p>
          <BlockMark
            lit={2}
            className="aspect-square w-[46%] max-w-[19rem] gap-[7%] self-start"
            blockClass="bg-ink"
            litClass="bg-paper"
          />
        </div>
      </section>

      <section aria-labelledby="pillars-title" className="mx-auto max-w-[90rem] px-4 py-16 sm:px-8 md:py-24">
        <div className="mb-10 flex flex-col gap-3 md:mb-14 md:flex-row md:items-end md:justify-between">
          <h2 id="pillars-title" className="text-3xl md:text-[2.75rem] md:leading-[1.05]">
            {t('home.pillarsTitle')}
          </h2>
          <p className="max-w-sm text-steel">{t('home.pillarsIntro')}</p>
        </div>
        <ul className="grid gap-4 md:grid-cols-3 md:gap-6">
          {PILLARS.map((key, index) => (
            <li key={key} className="flex flex-col gap-6 rounded-card bg-offwhite p-6 md:p-8">
              <BlockMark lit={[0, 4, 8][index] ?? 0} className="size-12 gap-1" blockClass="bg-line" litClass="bg-curb" />
              <div className="flex flex-col gap-2">
                <h3 className="text-xl">{t(`home.pillars.${key}.title`)}</h3>
                <p className="text-steel">{t(`home.pillars.${key}.body`)}</p>
              </div>
            </li>
          ))}
        </ul>
      </section>
    </>
  );
}
