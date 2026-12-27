import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { toast } from 'sonner';
import { EventImage } from '@/components/event';
import { EmptyState, InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { api } from '@/lib/api';
import { useSession } from '@/lib/session';
import { useTitle } from '@/lib/useTitle';
import { dateLong, stamp, time } from '@/lib/utils';

const KEY = 'seatrush.transfer';

/** The secret stays in this tab while the recipient signs in, and never appears in an address the server sees. */
export default function AcceptTransfer() {
  useTitle('Accept a ticket');
  const { account, ready } = useSession();
  const navigate = useNavigate();
  const queries = useQueryClient();
  const [token] = useState(() => window.location.hash.slice(1) || sessionStorage.getItem(KEY) || '');
  useEffect(() => {
    if (token) sessionStorage.setItem(KEY, token);
    if (window.location.hash) navigate('/tickets/accept', { replace: true });
  }, [token, navigate]);

  const offer = useQuery({ queryKey: ['transfer', token, account?.id], queryFn: () => api.previewTransfer(token), enabled: !!token && !!account, retry: false });
  const accept = useMutation({
    mutationFn: () => api.acceptTransfer(token),
    onSuccess: ({ ticketId }) => {
      sessionStorage.removeItem(KEY);
      void queries.invalidateQueries({ queryKey: ['received'] });
      toast.success('The ticket is yours.');
      navigate(`/tickets/${ticketId}`, { replace: true });
    },
  });

  if (!token) return <div className="shell py-20"><EmptyState title="This link is incomplete">Ask the sender to copy the whole link again.</EmptyState></div>;
  if (ready && !account) {
    const next = encodeURIComponent('/tickets/accept');
    return (
      <div className="shell max-w-2xl py-20">
        <h1 className="text-5xl leading-none sm:text-7xl">Someone sent you a ticket.</h1>
        <p className="mt-5 max-w-md text-lg text-soft">Sign in with the email address it was sent to. That is how we know it reached the right person.</p>
        <div className="mt-8 flex flex-wrap gap-3"><Button asChild size="lg"><Link to={`/login?next=${next}`}>Sign in</Link></Button><Button asChild size="lg" variant="outline"><Link to={`/register?next=${next}`}>Create account</Link></Button></div>
      </div>
    );
  }
  if (offer.error) return <div className="shell py-20"><EmptyState title="This ticket cannot be accepted" action={<Button asChild variant="outline"><Link to="/events">Browse events</Link></Button>}>{offer.error.message}</EmptyState></div>;
  if (!offer.data) return <div className="shell max-w-2xl py-16"><Skeleton className="h-14 w-3/4" /><Skeleton className="mt-8 h-80" /></div>;
  const o = offer.data;
  return (
    <div className="shell max-w-2xl py-12">
      <h1 className="text-4xl leading-none sm:text-6xl">{o.fromName} sent you a ticket.</h1>
      <div data-theme="ivory" className="mt-8 overflow-hidden rounded-lg bg-surface">
        <EventImage image={o.imageKey} large className="aspect-[2.2/1] w-full" />
        <div className="p-6">
          <h2 className="text-3xl leading-tight">{o.eventTitle}</h2>
          <p className="mt-3 font-semibold">{dateLong(o.startsAt, o.timeZone)}, {time(o.startsAt, o.timeZone)}</p>
          <p className="text-soft">{o.venueName}, {o.city}</p>
        </div>
        <div className="tear" />
        <p className="p-6 font-display text-2xl">{o.section}, row {o.row}, seat {o.number}</p>
      </div>
      {accept.error && <div className="mt-5"><InlineError>{accept.error.message}</InlineError></div>}
      <div className="mt-6 flex flex-wrap items-center gap-4"><Button size="lg" busy={accept.isPending} onClick={() => accept.mutate()}>Accept ticket</Button><p className="text-sm text-soft">Offer ends {stamp(o.expiresAt)}.</p></div>
    </div>
  );
}
