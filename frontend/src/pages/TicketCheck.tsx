import { useQuery } from '@tanstack/react-query';
import { Ban, Check, CircleHelp, RefreshCw, TicketCheck as Used } from 'lucide-react';
import { Link, useLocation } from 'react-router-dom';
import { EventImage } from '@/components/event';
import { ErrorState, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { api } from '@/lib/api';
import type { TicketCheck as Result } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { cn, dateLong, time } from '@/lib/utils';

const VIEW: Record<Result['state'], { title: string; text: string; tone: string; icon: typeof Check }> = {
  VALID: { title: 'Valid ticket', text: 'Show this QR at the door. Venue staff scan it once and the seat is yours.', tone: 'bg-accent text-on-accent', icon: Check },
  USED: { title: 'Already used', text: 'Somebody was admitted with this ticket. It cannot be used again.', tone: 'bg-warn text-obsidian', icon: Used },
  REPLACED: { title: 'Replaced by a newer ticket', text: 'This ticket was passed on, so this QR no longer opens the door. The new holder has a new one.', tone: 'bg-warn text-obsidian', icon: RefreshCw },
  CANCELLED: { title: 'Cancelled', text: 'The booking was cancelled, so this ticket is not valid.', tone: 'bg-bad text-obsidian', icon: Ban },
  INVALID: { title: 'Not a SeatRush ticket', text: 'The code is incomplete or was not issued by SeatRush. Try scanning it again in better light.', tone: 'bg-bad text-obsidian', icon: CircleHelp },
};

/** Opens when a phone camera reads a ticket. Works without signing in and shows nothing about the buyer. */
export default function TicketCheck() {
  const code = decodeURIComponent(useLocation().hash.slice(1));
  useTitle('Ticket');
  const { data, error, refetch } = useQuery({ queryKey: ['check', code], queryFn: () => api.checkTicket(code), enabled: !!code, refetchInterval: 15_000 });
  if (error) return <div className="shell py-20"><ErrorState error={error} retry={() => refetch()} /></div>;
  const result: Result | undefined = code ? data : { state: 'INVALID' };
  if (!result) return <div className="shell max-w-xl py-10"><Skeleton className="h-28 w-full" /><Skeleton className="mt-4 h-96 w-full" /></div>;
  const view = VIEW[result.state];
  return (
    <div className="shell max-w-xl py-6 sm:py-12" aria-live="polite">
      <div className="overflow-hidden rounded-lg">
        <div className={cn('flex items-center gap-4 p-5 sm:p-6', view.tone)}>
          <view.icon className="size-9 shrink-0" strokeWidth={2.5} aria-hidden />
          <h1 className="text-3xl leading-none sm:text-4xl">{view.title}</h1>
        </div>
        {result.eventTitle && (
          <div data-theme="ivory" className="bg-surface">
            <EventImage image={result.imageKey!} large className={cn('aspect-[2/1] w-full', result.state !== 'VALID' && 'grayscale')} />
            <div className="p-5 sm:p-6">
              <h2 className="text-3xl leading-tight">{result.eventTitle}</h2>
              <p className="mt-3 font-semibold">{dateLong(result.startsAt!, result.timeZone!)}</p>
              <p className="text-soft">Doors {time(result.doorsAt!, result.timeZone!)}, starts {time(result.startsAt!, result.timeZone!)}</p>
              <p className="mt-2 text-soft">{result.venueName}, {result.venueAddress}</p>
            </div>
            <div className="tear" />
            <dl className="grid grid-cols-[1fr_auto_auto] gap-6 p-5 sm:p-6">
              {([['Section', result.section], ['Row', result.row], ['Seat', result.number]] as const).map(([k, v]) => (
                <div key={k}><dt className="text-sm text-soft">{k}</dt><dd className="tnum font-display text-3xl leading-tight">{v}</dd></div>
              ))}
            </dl>
          </div>
        )}
      </div>
      <p className="mt-5 text-soft">{view.text}</p>
      {result.eventSlug && <Button asChild variant="outline" className="mt-5"><Link to={`/events/${result.eventSlug}`}>About this event</Link></Button>}
    </div>
  );
}
