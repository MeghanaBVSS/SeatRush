import { useQuery } from '@tanstack/react-query';
import { useParams } from 'react-router-dom';
import { ErrorState, Skeleton } from '@/components/states';
import { BackToTickets, LocalNote, TicketCard } from '@/components/ticket';
import { api } from '@/lib/api';
import { useTitle } from '@/lib/useTitle';
import { dateLong, time } from '@/lib/utils';

export default function ReceivedTicket() {
  const { id = '' } = useParams();
  const { data, error, refetch } = useQuery({ queryKey: ['ticket', id], queryFn: () => api.ticket(id) });
  useTitle(data ? `Ticket for ${data.event.eventTitle}` : 'Ticket');
  if (error) return <div className="shell py-20"><ErrorState error={error} retry={() => refetch()} /></div>;
  if (!data) return <div className="shell max-w-3xl py-12"><Skeleton className="h-12 w-80 max-w-full" /><Skeleton className="mt-8 h-80" /></div>;
  const e = data.event;
  return (
    <div className="shell max-w-3xl pt-8">
      <BackToTickets>My tickets</BackToTickets>
      <h1 className="mt-6 text-4xl leading-none sm:text-6xl">{e.eventTitle}</h1>
      <p className="mt-4 mb-8 text-lg text-soft">{dateLong(e.startsAt, e.timeZone)}, {time(e.startsAt, e.timeZone)}<br />{e.venueName}, {e.venueAddress}</p>
      <div className="grid gap-4"><LocalNote /><TicketCard ticket={data.ticket} event={e} label="Your ticket" /></div>
    </div>
  );
}
