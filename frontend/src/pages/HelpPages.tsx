import { useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { CircleAlert } from 'lucide-react';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { toBlocks, useFaq, usePolicyPage } from '@/features/site/content';
import { formatDate } from '@/features/orders/format';
import { ApiError } from '@/lib/api';
import { usePageTitle } from '@/lib/usePageTitle';
import { NotFoundPage } from './ErrorPages';

/** /help/faq: questions grouped by topic, each opening in place (native details, keyboard friendly). */
export function FaqPage() {
  const { t } = useTranslation();
  usePageTitle(t('help.faqTitle'));
  const faq = useFaq();
  return (
    <div className="mx-auto max-w-3xl px-4 py-10 sm:px-8 md:py-14">
      <h1 className="font-wide mb-3 text-4xl md:text-5xl">{t('help.faqTitle')}</h1>
      <p className="mb-8 text-steel">{t('help.faqIntro')}</p>
      {faq.isPending && <Skeleton className="h-96 w-full" />}
      {faq.error && <ErrorState title={t('errors.loadFailed')} onRetry={() => void faq.refetch()} />}
      {faq.data?.topics.length === 0 && <p className="text-steel">{t('help.faqEmpty')}</p>}
      {faq.data && (
        <div className="grid gap-10">
          {faq.data.topics.map((topic) => (
            <section key={topic.topic} aria-labelledby={`faq-${topic.topic}`}>
              <h2 id={`faq-${topic.topic}`} className="mb-3 text-2xl">{t(`help.topics.${topic.topic}` as never, { defaultValue: topic.topic })}</h2>
              <ul className="divide-y divide-line border-y border-line">
                {topic.items.map((item) => (
                  <li key={item.id} lang={item.lang}>
                    <details className="group py-4">
                      <summary className="cursor-pointer list-none font-semibold marker:hidden after:float-right after:content-['+'] group-open:after:content-['−']">
                        {item.question}
                      </summary>
                      <p className="mt-3 whitespace-pre-line text-steel">{item.answer}</p>
                    </details>
                  </li>
                ))}
              </ul>
            </section>
          ))}
        </div>
      )}
    </div>
  );
}

/** /help/shipping, /help/returns, /help/privacy, /help/terms: plain text with simple headings and lists. */
export function PolicyPage() {
  const { t } = useTranslation();
  const { slug = '' } = useParams();
  const valid = /^[a-z]{1,30}$/.test(slug);
  const page = usePolicyPage(slug, valid);
  usePageTitle(page.data?.title ?? t('help.loading'));

  if (!valid || (page.error instanceof ApiError && page.error.status === 404)) return <NotFoundPage />;
  return (
    <div className="mx-auto max-w-3xl px-4 py-10 sm:px-8 md:py-14">
      {page.isPending && <Skeleton className="h-96 w-full" />}
      {page.error && <ErrorState title={t('errors.loadFailed')} onRetry={() => void page.refetch()} />}
      {page.data && (
        <article>
          <h1 lang={page.data.lang} className="font-wide mb-3 text-3xl sm:text-4xl md:text-5xl">{page.data.title}</h1>
          <p className="mb-6 text-sm text-steel">{t('help.updated', { date: formatDate(page.data.updatedAt) })}</p>
          {!page.data.legalReviewed && (
            <p role="note" className="mb-8 flex items-start gap-2 rounded-control border border-brick bg-brick-soft p-4 text-sm font-semibold text-brick">
              <CircleAlert className="mt-0.5 size-4 shrink-0" aria-hidden="true" />
              {t('help.draft')}
            </p>
          )}
          <div lang={page.data.lang} className="grid gap-4">
            {toBlocks(page.data.body).map((block, i) =>
              block.kind === 'heading' ? (
                <h2 key={i} className="mt-4 text-2xl">{block.text}</h2>
              ) : block.kind === 'list' ? (
                <ul key={i} className="list-disc space-y-1 pl-5">
                  {block.items.map((item, j) => <li key={j}>{item}</li>)}
                </ul>
              ) : (
                <p key={i}>{block.text}</p>
              ),
            )}
          </div>
        </article>
      )}
    </div>
  );
}
