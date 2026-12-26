import { useMutation, useQuery } from '@tanstack/react-query';
import { FlaskConical, Lock } from 'lucide-react';
import { lazy, Suspense, useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { EventImage } from '@/components/event';
import { EmptyState, ErrorState, InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { api, ApiError } from '@/lib/api';
import type { Reservation } from '@/lib/types';
import { useCountdown } from '@/lib/useCountdown';
import { useTitle } from '@/lib/useTitle';
import { clock, cn, dateLong, money, plural, time } from '@/lib/utils';

const StripeForm = lazy(() => import('@/components/stripe-form'));

const OUTCOMES = [
  { value: 'APPROVE', label: 'Approve', text: 'The bank accepts the payment.' },
  { value: 'DECLINE', label: 'Decline', text: 'The bank refuses it. Your seats stay on hold.' },
  { value: 'DELAY', label: 'Approve late', text: 'Confirmation arrives after about 20 seconds.' },
];

export default function Checkout() {
  const { id = '' } = useParams();
  const navigate = useNavigate();
  useTitle('Checkout');
  const reservation = useQuery({
    queryKey: ['reservation', id],
    queryFn: async () => ({ data: await api.reservation(id), at: performance.now() }),
    refetchInterval: 30_000,
    refetchOnWindowFocus: true,
    staleTime: 0,
  });
  const r = reservation.data?.data;
  const event = useQuery({ queryKey: ['event', r?.eventSlug], queryFn: () => api.event(r!.eventSlug), enabled: !!r });
  const left = useCountdown(r?.status === 'ACTIVE' ? r.remainingMs : undefined, reservation.data?.at ?? 0);
  const over = r && (r.status === 'EXPIRED' || r.status === 'CANCELLED' || (r.status === 'ACTIVE' && left === 0));
  const [leaving, setLeaving] = useState(false);
  const release = useMutation({ mutationFn: () => api.release(id), onSuccess: () => navigate(`/events/${r!.eventSlug}/seats`) });

  if (reservation.error) return <div className="shell py-20"><ErrorState error={reservation.error} retry={() => reservation.refetch()} /></div>;
  if (!r) return <div className="shell grid gap-10 py-12 lg:grid-cols-[1.400fr_1fr]"><Skeleton className="h-96" /><Skeleton className="h-96" /></div>;
  if (r.status === 'CONFIRMED') {
    return <div className="shell py-20"><EmptyState title="These seats are booked" action={<Button asChild><Link to="/account">See my tickets</Link></Button>}>This order has already been paid. You will find it with your tickets.</EmptyState></div>;
  }
  if (over) {
    return (
      <div className="shell py-20">
        <EmptyState title="Your hold ended" action={<Button asChild size="lg"><Link to={`/events/${r.eventSlug}/seats`}>Choose seats again</Link></Button>}>
          The seats went back on sale. If a payment was still on its way, we return it in full automatically.
        </EmptyState>
      </div>
    );
  }

  return (
    <div className="shell pt-8 lg:pt-12">
      <Timer left={left ?? r.remainingMs} />
      <div className="mt-8 grid gap-10 lg:grid-cols-[1.350fr_1fr] lg:gap-16">
        <section aria-labelledby="pay">
          <h1 id="pay" className="text-4xl font-extrabold sm:text-5xl">Pay for your seats</h1>
          <Payment reservation={r} />
        </section>

        <aside aria-label="Order summary" className="lg:order-none">
          <div className="overflow-hidden rounded-lg border border-line bg-surface">
            {event.data ? <EventImage image={event.data.event.imageKey} className="aspect-[5/2] w-full" /> : <Skeleton className="aspect-[5/2] w-full rounded-none" />}
            <div className="p-6">
              <h2 className="text-2xl leading-tight font-bold">{r.eventTitle}</h2>
              {event.data && <p className="mt-1.5 text-soft">{dateLong(event.data.event.startsAt, event.data.event.timeZone)}, {time(event.data.event.startsAt, event.data.event.timeZone)}<br />{event.data.event.venueName}, {event.data.event.city}</p>}
            </div>
            <div className="tear" />
            <div className="p-6">
              <ul className="grid gap-3">
                {r.seats.map((s) => (
                  <li key={s.id} className="flex justify-between gap-4"><span><span className="font-semibold">{s.section}</span><span className="block text-sm text-soft">Row {s.row}, seat {s.number}</span></span><span className="tnum">{money(s.priceCents)}</span></li>
                ))}
              </ul>
              <p className="mt-5 flex items-baseline justify-between border-t border-line pt-4"><span className="font-semibold">Total</span><span className="tnum font-display text-3xl font-bold">{money(r.totalCents)}</span></p>
              <p className="mt-1 text-sm text-soft">No fees are added.</p>
            </div>
          </div>
          <button type="button" onClick={() => setLeaving(true)} className="mt-4 text-sm font-semibold text-soft underline underline-offset-4 hover:text-ink">Release these seats</button>
        </aside>
      </div>
      <Dialog open={leaving} onOpenChange={setLeaving} title="Release your seats?" description={`${plural(r.seats.length, 'seat')} will go straight back on sale and someone else may take them.`}>
        {release.error && <InlineError>{release.error.message}</InlineError>}
        <div className="mt-2 flex justify-end gap-2"><Button variant="ghost" onClick={() => setLeaving(false)}>Keep them</Button><Button variant="danger" busy={release.isPending} onClick={() => release.mutate()}>Release seats</Button></div>
      </Dialog>
    </div>
  );
}

function Timer({ left }: { left: number }) {
  const urgent = left <= 60_000;
  const announced = left <= 30_000 ? '30 seconds left to pay' : urgent ? 'One minute left to pay' : '';
  return (
    <div className={cn('flex items-center justify-between gap-4 rounded-md px-5 py-3.5 transition-colors', urgent ? 'bg-[#fbe4e2] text-bad' : 'bg-violet-wash text-violet-deep')}>
      <p className="font-semibold">{urgent ? 'Almost out of time' : 'Your seats are on hold'}</p>
      <p role="timer" aria-label={`${clock(left)} remaining`} className="tnum font-display text-3xl leading-none font-bold">{clock(left)}</p>
      <span className="sr-only" aria-live="assertive">{announced}</span>
    </div>
  );
}

function Payment({ reservation }: { reservation: Reservation }) {
  const navigate = useNavigate();
  const config = useQuery({ queryKey: ['payment-config'], queryFn: api.paymentConfig, staleTime: Infinity });
  const [outcome, setOutcome] = useState('APPROVE');
  const [declined, setDeclined] = useState<string | null>(null);
  // One key per try: network retries repeat the same payment, and a new try after a decline starts a new one.
  const key = useRef(crypto.randomUUID());
  const mock = config.data?.provider === 'mock';

  const pay = useMutation({
    mutationFn: async () => {
      const started = await api.startPayment(reservation.id, key.current);
      return api.mockPay(started.id, outcome);
    },
    onMutate: () => setDeclined(null),
    onSuccess: (p) => {
      if (p.status === 'FAILED') {
        key.current = crypto.randomUUID();
        setDeclined(p.failureReason ?? 'The payment did not go through.');
      } else navigate(`/payments/${p.id}`, { replace: true });
    },
  });

  const intent = useQuery({
    queryKey: ['stripe-intent', reservation.id],
    queryFn: () => api.startPayment(reservation.id, key.current),
    enabled: config.data?.provider === 'stripe',
    staleTime: Infinity,
  });

  useEffect(() => {
    if (declined) document.getElementById('payment-error')?.focus();
  }, [declined]);

  if (config.error) return <div className="mt-8"><ErrorState error={config.error} retry={() => config.refetch()} /></div>;
  if (!config.data) return <Skeleton className="mt-8 h-64" />;

  if (!mock) {
    return (
      <div className="mt-8">
        {intent.error && <InlineError>{intent.error.message}</InlineError>}
        {intent.data?.clientSecret && config.data.publishableKey ? (
          <Suspense fallback={<Skeleton className="h-64" />}>
            <StripeForm publishableKey={config.data.publishableKey} clientSecret={intent.data.clientSecret} amount={reservation.totalCents} onDone={() => navigate(`/payments/${intent.data.id}`, { replace: true })} />
          </Suspense>
        ) : !intent.error && <Skeleton className="h-64" />}
      </div>
    );
  }

  return (
    <form className="mt-8" onSubmit={(e) => { e.preventDefault(); pay.mutate(); }}>
      <p className="flex gap-3 rounded-md border border-line bg-surface p-4 text-[15px]"><FlaskConical className="mt-0.5 size-5 shrink-0 text-violet" aria-hidden /><span><strong>Test payment.</strong> No card is needed and nothing is charged. Choose what the bank should answer.</span></p>
      <fieldset className="mt-5" disabled={pay.isPending}>
        <legend className="sr-only">Bank response</legend>
        <div className="grid gap-2.5">
          {OUTCOMES.map((o) => (
            <label key={o.value} className={cn('flex items-start gap-3.5 rounded-md border bg-surface p-4 transition-colors has-focus-visible:outline-2 has-focus-visible:outline-offset-2 has-focus-visible:outline-violet', outcome === o.value ? 'border-violet ring-1 ring-violet' : 'border-line hover:border-soft')}>
              <input type="radio" name="outcome" value={o.value} checked={outcome === o.value} onChange={() => setOutcome(o.value)} className="mt-1 size-4 accent-violet outline-none" />
              <span><span className="block font-semibold">{o.label}</span><span className="block text-[15px] text-soft">{o.text}</span></span>
            </label>
          ))}
        </div>
      </fieldset>
      <div id="payment-error" tabIndex={-1} className="mt-5 outline-none">
        {declined && <InlineError>{declined}. Your seats are still on hold, so you can try again.</InlineError>}
        {pay.error && <InlineError>{pay.error instanceof ApiError ? pay.error.message : 'The payment did not go through. You have not been charged.'}</InlineError>}
      </div>
      <Button type="submit" size="lg" className="mt-5 w-full sm:w-auto sm:min-w-64" busy={pay.isPending}>{!pay.isPending && <Lock aria-hidden />}Pay {money(reservation.totalCents)}</Button>
    </form>
  );
}
