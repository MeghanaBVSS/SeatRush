import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowRight, Check, LoaderCircle, Undo2, X } from 'lucide-react';
import { useEffect } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ErrorState, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { api } from '@/lib/api';
import { useTitle } from '@/lib/useTitle';
import { dateLong, money, plural, time } from '@/lib/utils';

export default function PaymentResult() {
  const { id = '' } = useParams();
  const queries = useQueryClient();
  const payment = useQuery({
    queryKey: ['payment', id],
    queryFn: () => api.payment(id),
    staleTime: 0,
    refetchInterval: (q) => (['PENDING', 'REFUND_PENDING'].includes(q.state.data?.status ?? 'PENDING') ? 1_500 : false),
  });
  const p = payment.data;
  const booking = useQuery({ queryKey: ['booking', p?.bookingId], queryFn: () => api.booking(p!.bookingId!), enabled: !!p?.bookingId });
  useTitle(p?.status === 'SUCCEEDED' ? 'Booking confirmed' : 'Payment');
  useEffect(() => {
    if (p?.status === 'SUCCEEDED') void queries.invalidateQueries({ queryKey: ['bookings'] });
  }, [p?.status, queries]);

  if (payment.error) return <div className="shell py-20"><ErrorState error={payment.error} retry={() => payment.refetch()} /></div>;
  if (!p) return <div className="shell py-20"><Skeleton className="mx-auto h-72 max-w-2xl" /></div>;

  if (p.status === 'SUCCEEDED') {
    const b = booking.data?.booking;
    return (
      <div className="shell grid items-center gap-10 py-12 lg:grid-cols-2 lg:py-20">
        <div className="animate-rise">
          <span className="grid size-12 place-items-center rounded-full bg-accent text-on-accent"><Check className="size-6" strokeWidth={3} aria-hidden /></span>
          <h1 className="mt-6 text-5xl leading-[0.950] font-medium sm:text-7xl">You're going.</h1>
          <p className="mt-5 text-lg text-soft">Payment of {money(p.amountCents)} received. Your booking reference is <strong className="text-ink">{p.bookingReference}</strong>.</p>
          <div className="mt-8 flex flex-wrap gap-3">
            <Button asChild size="lg"><Link to={`/account/bookings/${p.bookingId}`}>View tickets<ArrowRight /></Link></Button>
            <Button asChild size="lg" variant="outline"><Link to="/events">Keep browsing</Link></Button>
          </div>
        </div>
        {b ? (
          <div className="overflow-hidden rounded-lg bg-surface text-ivory">
            <img src={`/images/${b.imageKey}.jpg`} alt="" className="aspect-[16/9] w-full object-cover" />
            <div className="p-6 sm:p-8"><h2 className="text-3xl leading-tight font-medium">{b.eventTitle}</h2><p className="mt-3 text-white/80">{dateLong(b.startsAt, b.timeZone)}, {time(b.startsAt, b.timeZone)}<br />{b.venueName}, {b.city}<br />{plural(b.seatCount, 'ticket')}</p></div>
          </div>
        ) : <Skeleton className="h-80" />}
      </div>
    );
  }

  const view = {
    PENDING: { icon: <LoaderCircle className="size-6 animate-spin" />, tone: 'bg-accent', title: 'Confirming your payment', text: 'This usually takes a few seconds. You can close this page; we will add the tickets to your account and notify you.' },
    FAILED: { icon: <X className="size-6" strokeWidth={3} />, tone: 'bg-bad', title: 'Payment did not go through', text: `${p.failureReason ?? 'The bank refused the payment'}. You have not been charged.` },
    CANCELLED: { icon: <X className="size-6" strokeWidth={3} />, tone: 'bg-bad', title: 'Payment window closed', text: 'The hold on your seats ended before you paid. You have not been charged.' },
    REFUND_PENDING: { icon: <Undo2 className="size-6" />, tone: 'bg-warn', title: 'We are returning your payment', text: `${p.failureReason ?? 'This payment could not be used'}. The full ${money(p.amountCents)} is on its way back to you.` },
    REFUNDED: { icon: <Undo2 className="size-6" />, tone: 'bg-warn', title: 'Payment returned', text: `${p.failureReason ?? 'This payment could not be used'}. We refunded ${money(p.amountCents)} in full.` },
  }[p.status];

  return (
    <div className="shell max-w-3xl py-20" aria-live="polite">
      <span className={`grid size-12 place-items-center rounded-full text-on-accent ${view.tone}`} aria-hidden>{view.icon}</span>
      <h1 className="mt-6 text-4xl font-medium sm:text-6xl">{view.title}</h1>
      <p className="mt-4 max-w-xl text-lg text-soft">{view.text}</p>
      {p.status !== 'PENDING' && (
        <div className="mt-8 flex flex-wrap gap-3">
          {p.status === 'FAILED' && <Button asChild size="lg"><Link to={`/checkout/${p.reservationId}`}>Try again</Link></Button>}
          <Button asChild size="lg" variant={p.status === 'FAILED' ? 'outline' : 'primary'}><Link to="/events">Find other seats</Link></Button>
        </div>
      )}
    </div>
  );
}
