import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, CalendarPlus, Download, Printer } from 'lucide-react';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { toast } from 'sonner';
import { BookingStatus } from '@/components/booking-status';
import { ErrorState, InlineError, Skeleton } from '@/components/states';
import { LocalNote, TicketCard } from '@/components/ticket';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { api } from '@/lib/api';
import { addToCalendar } from '@/lib/calendar';
import { useTitle } from '@/lib/useTitle';
import { dateLong, money, plural, stamp, time } from '@/lib/utils';

export default function Booking() {
  const { id = '' } = useParams();
  const queries = useQueryClient();
  const [asking, setAsking] = useState(false);
  const query = useQuery({ queryKey: ['booking', id], queryFn: () => api.booking(id), refetchInterval: (q) => (q.state.data?.booking.status === 'CANCELLED' ? 2_000 : false) });
  const cancel = useMutation({
    mutationFn: () => api.cancelBooking(id),
    onSuccess: (detail) => {
      queries.setQueryData(['booking', id], detail);
      void queries.invalidateQueries({ queryKey: ['bookings'] });
      setAsking(false);
      toast.success('Booking cancelled. Your refund has started.');
    },
  });
  const pdf = useMutation({ mutationFn: () => api.downloadBooking(id, query.data!.booking.reference), onError: (e) => toast.error(e.message) });
  useTitle(query.data ? `Tickets for ${query.data.booking.eventTitle}` : 'Tickets');

  if (query.error) return <div className="shell py-20"><ErrorState error={query.error} retry={() => query.refetch()} /></div>;
  if (!query.data) return <div className="shell py-12"><Skeleton className="h-12 w-96 max-w-full" /><Skeleton className="mt-8 h-80 max-w-3xl" /></div>;
  const { booking: b, tickets, cancellable, cancellableUntil } = query.data;
  const live = b.status === 'CONFIRMED';

  return (
    <div className="shell pt-8">
      <Link to="/account" className="no-print inline-flex items-center gap-1.5 text-[15px] font-semibold text-soft hover:text-ink"><ArrowLeft className="size-4" aria-hidden />My tickets</Link>
      <div className="mt-6 flex flex-wrap items-end justify-between gap-6">
        <div>
          <h1 className="max-w-3xl text-4xl leading-none font-medium sm:text-6xl">{b.eventTitle}</h1>
          <p className="mt-4 text-lg text-soft">{dateLong(b.startsAt, b.timeZone)}, {time(b.startsAt, b.timeZone)}<br />{b.venueName}, {b.venueAddress}</p>
        </div>
        {live && (
          <div className="no-print flex flex-wrap gap-2">
            {tickets.some((t) => t.code) && <Button variant="outline" busy={pdf.isPending} onClick={() => pdf.mutate()}><Download aria-hidden />Download PDF</Button>}
            <Button variant="outline" onClick={() => addToCalendar({ title: b.eventTitle, startsAt: b.startsAt, minutes: 150, place: `${b.venueName}, ${b.venueAddress}`, url: `${window.location.origin}/events/${b.eventSlug}` })}><CalendarPlus aria-hidden />Add to calendar</Button>
            <Button variant="outline" onClick={() => window.print()}><Printer aria-hidden />Print</Button>
          </div>
        )}
      </div>

      {!live && (
        <div role="status" className="mt-8 rounded-md border border-line bg-surface p-5">
          <p className="font-semibold">{b.status === 'REFUNDED' ? `${money(b.totalCents)} has been refunded` : `Your ${money(b.totalCents)} refund is being processed`}</p>
          <p className="mt-1 text-soft">Cancelled {b.cancelledAt && stamp(b.cancelledAt)}. These tickets are no longer valid.</p>
        </div>
      )}

      <div className="mt-10 grid gap-10 lg:grid-cols-[1.600fr_1fr] lg:gap-14">
        <section aria-label="Tickets" className="grid content-start gap-5">
          <LocalNote />
          {tickets.map((t, i) => <TicketCard key={t.id} ticket={t} event={b} label={`Ticket ${i + 1} of ${tickets.length}`} />)}
        </section>

        <aside className="no-print lg:sticky lg:top-24 lg:self-start">
          <h2 className="border-t border-ink pt-4 text-xl font-medium">Booking</h2>
          <dl className="mt-3">
            {([['Status', <BookingStatus key="s" status={b.status} />], ['Reference', b.reference], ['Booked', stamp(b.createdAt)], ['Tickets', plural(b.seatCount, 'ticket')], ['Paid', money(b.totalCents)]] as const).map(([k, v]) => (
              <div key={k} className="flex items-center justify-between border-b border-line py-3"><dt className="text-soft">{k}</dt><dd className="font-semibold">{v}</dd></div>
            ))}
          </dl>
          {live && (cancellable ? (
            <><Button variant="danger" className="mt-6 w-full" onClick={() => setAsking(true)}>Cancel booking</Button><p className="mt-3 text-sm text-soft">Free until {stamp(cancellableUntil)}.</p></>
          ) : <p className="mt-6 text-sm text-soft">{tickets.some((t) => t.state === 'TRANSFERRED' || t.state === 'USED') ? 'A ticket was passed on or used, so this booking can no longer be cancelled.' : 'This booking can no longer be cancelled.'}</p>)}
        </aside>
      </div>

      <Dialog open={asking} onOpenChange={setAsking} title="Cancel this booking?" description={`All ${plural(b.seatCount, 'ticket')} will stop working and the seats go back on sale. We refund ${money(b.totalCents)} in full.`}>
        {cancel.error && <InlineError>{cancel.error.message}</InlineError>}
        <div className="mt-2 flex justify-end gap-2"><Button variant="ghost" onClick={() => setAsking(false)}>Keep booking</Button><Button variant="danger" busy={cancel.isPending} onClick={() => cancel.mutate()}>Cancel and refund</Button></div>
      </Dialog>
    </div>
  );
}
