import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { CheckCircle2, LifeBuoy } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { useSession } from '@/features/auth/queries';
import { useFragmentToken } from '@/features/auth/useFragmentToken';
import { ReplyBox, TicketStatusBadge, TicketThread } from '@/features/support/components';
import { TicketForm } from '@/features/support/TicketForm';
import {
  useContact, useContactOptions, useGuestReply, useGuestTicket, useOpenTicket, useReply, useTicket, useTickets,
} from '@/features/support/queries';
import type { ContactOptions, ContactResult, Ticket } from '@/features/support/types';
import { intlLocale } from '@/lib/locale';

function formatDate(iso: string) {
  return new Date(iso).toLocaleDateString(intlLocale(), { year: 'numeric', month: 'short', day: 'numeric' });
}

function TicketHeader({ ticket }: { ticket: Ticket }) {
  const { t } = useTranslation();
  return (
    <header className="flex flex-col gap-2">
      <p className="text-sm text-steel">{t('support.ticketNumber', { number: ticket.number })}</p>
      <h1 className="font-wide text-2xl md:text-3xl">{ticket.subject}</h1>
      <div className="flex flex-wrap items-center gap-3 text-sm text-steel">
        <TicketStatusBadge status={ticket.status} />
        <span>{t(`support.categories.${ticket.category}`)}</span>
        {ticket.orderNumber && <span>{t('orders.order', { number: ticket.orderNumber })}</span>}
        {ticket.store && <span>{ticket.store.name}, {ticket.store.city}</span>}
        <span>{t('support.opened', { date: formatDate(ticket.createdAt) })}</span>
      </div>
    </header>
  );
}

/** Under a ticket: reply box while it can be answered, otherwise why not. */
function ReplyArea({ ticket, options, onSend, pending, error }: {
  ticket: Ticket;
  options?: ContactOptions;
  onSend: (message: string, files: File[], done: () => void) => void;
  pending: boolean;
  error: string | null;
}) {
  const { t } = useTranslation();
  if (!ticket.canReply) {
    return <p role="status" className="rounded-card border border-line p-4 text-sm">{t('support.closedNote')}</p>;
  }
  return (
    <section aria-labelledby="reply-heading" className="flex flex-col gap-3 border-t border-line pt-6">
      <h2 id="reply-heading" className="text-lg font-bold">{t('support.replyTitle')}</h2>
      {ticket.status === 'RESOLVED' && <p className="text-sm text-steel">{t('support.reopenNote')}</p>}
      <ReplyBox onSend={onSend} pending={pending} error={error} max={options?.maxFiles ?? 3} maxMb={options?.maxFileMegabytes ?? 5} />
    </section>
  );
}

function SentPanel({ result, email }: { result: ContactResult; email: string }) {
  const { t } = useTranslation();
  return (
    <div role="status" className="flex flex-col items-start gap-4 rounded-card border border-line p-6">
      <CheckCircle2 aria-hidden="true" className="size-8 text-moss" />
      <h2 className="text-xl font-bold">{t('support.sentTitle', { number: result.number })}</h2>
      <p className="text-sm">{result.account ? t('support.sentAccount') : t('support.sentGuest', { email })}</p>
      {result.account && (
        <Link to={`/account/support/${result.number}`} className={buttonClasses('primary')}>{t('support.viewTicket')}</Link>
      )}
    </div>
  );
}

/** /help/contact: the contact form for everyone. Signed-in customers' messages land in their account (D94). */
export function ContactPage() {
  const { t } = useTranslation();
  usePageTitle(t('support.contactTitle'));
  const session = useSession();
  const options = useContactOptions();
  const contact = useContact();
  const [params] = useSearchParams();
  const [sent, setSent] = useState<{ result: ContactResult; email: string } | null>(null);
  const user = session.data?.user;
  const signedIn = user?.permissions.includes('support.use') ?? false;

  return (
    <div className="mx-auto max-w-3xl px-4 py-10 sm:px-8 md:py-14">
      <h1 className="font-wide text-3xl md:text-4xl">{t('support.contactTitle')}</h1>
      <p className="mt-2 text-steel">{t('support.contactIntro')}</p>
      <ul className="mt-4 flex flex-wrap gap-x-5 gap-y-2 text-sm font-semibold">
        <li><Link to="/help/faq" className="underline underline-offset-4">{t('support.readFaq')}</Link></li>
        <li><Link to="/track-order" className="underline underline-offset-4">{t('support.trackOrder')}</Link></li>
        {signedIn && <li><Link to="/account/support" className="underline underline-offset-4">{t('support.myTickets')}</Link></li>}
      </ul>
      <div className="mt-8">
        {sent ? (
          <SentPanel result={sent.result} email={sent.email} />
        ) : options.isPending || session.isPending ? (
          <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-11" /><Skeleton className="h-40" /></div>
        ) : options.isError ? (
          <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, options.error)} onRetry={() => void options.refetch()} />
        ) : (
          <>
            {signedIn && user && <p className="mb-4 text-sm text-steel">{t('support.signedInAs', { email: user.email })}</p>}
            <TicketForm options={options.data} guest={!signedIn} submitLabel={t('support.sendMessage')}
              defaultOrderNumber={params.get('order') ?? undefined}
              onSubmit={async (data, files) => {
                const result = await contact.mutateAsync({ data, files });
                setSent({ result, email: data.email ?? user?.email ?? '' });
                window.scrollTo({ top: 0 });
              }} />
            <p className="mt-6 text-xs text-steel">{t('support.privacyNote')}</p>
          </>
        )}
      </div>
    </div>
  );
}

/** /help/contact/ticket#token=…: a guest's ticket from the emailed link. The token is never sent in a URL. */
export function GuestTicketPage() {
  const { t } = useTranslation();
  usePageTitle(t('support.ticketTitle'));
  const token = useFragmentToken();
  const ticket = useGuestTicket(token);
  const reply = useGuestReply(token ?? '');
  const options = useContactOptions();

  let body;
  if (token === null) {
    body = <ErrorState title={t('support.linkInvalid')} body={t('support.linkInvalidBody')} />;
  } else if (ticket.isPending) {
    body = <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-10 w-72" /><Skeleton className="h-48" /></div>;
  } else if (ticket.isError) {
    body = <ErrorState title={t('support.linkInvalid')} body={t('support.linkInvalidBody')} />;
  } else {
    const data = ticket.data;
    body = (
      <div className="flex flex-col gap-6">
        <TicketHeader ticket={data} />
        <TicketThread messages={data.messages} token={token}
          attachmentPath={(a) => `/support/guest/attachments/${a.id}`} />
        <ReplyArea ticket={data} options={options.data} pending={reply.isPending}
          error={reply.error ? errorMessage(t, reply.error) : null}
          onSend={(message, files, done) => reply.mutate({ message, files }, {
            onSuccess: () => { done(); toast.success(t('support.replySent')); },
          })} />
      </div>
    );
  }
  return (
    <div className="mx-auto max-w-3xl px-4 py-10 sm:px-8 md:py-14">
      {body}
      <p className="mt-8 text-sm">
        <Link to="/help/contact" className="font-semibold underline underline-offset-4">{t('support.newMessage')}</Link>
      </p>
    </div>
  );
}

/** /account/support: the customer's tickets, newest activity first. */
export function SupportTicketsPage() {
  const { t } = useTranslation();
  usePageTitle(t('support.myTickets'));
  const [page, setPage] = useState(1);
  const tickets = useTickets(page);

  if (tickets.isPending) {
    return <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-8 w-48" /><Skeleton className="h-24" /></div>;
  }
  if (tickets.isError) {
    return <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, tickets.error)} onRetry={() => void tickets.refetch()} />;
  }
  const data = tickets.data;
  const pages = Math.max(1, Math.ceil(data.total / data.pageSize));
  const newLink = <Link to="/account/support/new" className={buttonClasses('primary')}>{t('support.newTicket')}</Link>;
  return (
    <section aria-labelledby="tickets-heading" className="flex flex-col gap-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 id="tickets-heading" className="text-2xl">{t('support.myTickets')}</h1>
          <p className="mt-1 text-sm text-steel">{t('support.ticketsIntro')}</p>
        </div>
        {data.items.length > 0 && newLink}
      </div>
      {data.items.length === 0 ? (
        <EmptyState icon={<LifeBuoy aria-hidden="true" className="size-8" />} title={t('support.emptyTitle')} body={t('support.emptyBody')} action={newLink} />
      ) : (
        <>
          <ul className="divide-y divide-line rounded-card border border-line">
            {data.items.map((s) => (
              <li key={s.number}>
                <Link to={`/account/support/${s.number}`} className="flex flex-col gap-1 p-4 hover:bg-offwhite sm:flex-row sm:items-center sm:justify-between">
                  <span className="flex flex-col">
                    <span className="font-semibold">{s.subject}</span>
                    <span className="text-sm text-steel">
                      {s.number} · {t(`support.categories.${s.category}`)} · {t('support.updated', { date: formatDate(s.lastMessageAt) })}
                    </span>
                  </span>
                  <TicketStatusBadge status={s.status} />
                </Link>
              </li>
            ))}
          </ul>
          {pages > 1 && (
            <nav aria-label={t('support.pagination')} className="flex items-center justify-between gap-3">
              <Button variant="secondary" disabled={page <= 1} onClick={() => setPage(page - 1)}>{t('orders.previous')}</Button>
              <span className="text-sm text-steel">{t('orders.pageOf', { page, pages })}</span>
              <Button variant="secondary" disabled={page >= pages} onClick={() => setPage(page + 1)}>{t('orders.next')}</Button>
            </nav>
          )}
        </>
      )}
    </section>
  );
}

/** /account/support/new */
export function NewTicketPage() {
  const { t } = useTranslation();
  usePageTitle(t('support.newTicket'));
  const options = useContactOptions();
  const open = useOpenTicket();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  return (
    <div className="flex flex-col gap-6">
      <Link to="/account/support" className="text-sm font-semibold underline underline-offset-4">{t('support.back')}</Link>
      <div>
        <h1 className="text-2xl">{t('support.newTicket')}</h1>
        <p className="mt-1 text-sm text-steel">{t('support.newTicketIntro')}</p>
      </div>
      {options.isPending ? (
        <Skeleton className="h-64" />
      ) : options.isError ? (
        <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, options.error)} onRetry={() => void options.refetch()} />
      ) : (
        <TicketForm options={options.data} guest={false} submitLabel={t('support.sendMessage')}
          defaultOrderNumber={params.get('order') ?? undefined}
          onSubmit={async (data, files) => {
            const ticket = await open.mutateAsync({ data, files });
            toast.success(t('support.sentTitle', { number: ticket.number }));
            void navigate(`/account/support/${ticket.number}`);
          }} />
      )}
    </div>
  );
}

/** /account/support/:number */
export function SupportTicketPage() {
  const { t } = useTranslation();
  const { number = '' } = useParams();
  usePageTitle(number);
  const ticket = useTicket(number);
  const reply = useReply(number);
  const options = useContactOptions();
  if (ticket.isPending) {
    return <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-10 w-64" /><Skeleton className="h-48" /></div>;
  }
  if (ticket.isError) {
    return <ErrorState title={t('support.notFound')} body={errorMessage(t, ticket.error)} onRetry={() => void ticket.refetch()} />;
  }
  const data = ticket.data;
  return (
    <div className="flex flex-col gap-6">
      <Link to="/account/support" className="text-sm font-semibold underline underline-offset-4">{t('support.back')}</Link>
      <TicketHeader ticket={data} />
      <TicketThread messages={data.messages}
        attachmentPath={(a) => `/account/support/tickets/${encodeURIComponent(data.number)}/attachments/${a.id}`} />
      <ReplyArea ticket={data} options={options.data} pending={reply.isPending}
        error={reply.error ? errorMessage(t, reply.error) : null}
        onSend={(message, files, done) => reply.mutate({ message, files }, {
          onSuccess: () => { done(); toast.success(t('support.replySent')); },
        })} />
    </div>
  );
}
