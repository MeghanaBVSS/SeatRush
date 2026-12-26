import { useQuery } from '@tanstack/react-query';
import { ArrowRight, Users } from 'lucide-react';
import { Link, useParams } from 'react-router-dom';
import { EventImage } from '@/components/event';
import { ErrorState, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { api } from '@/lib/api';
import { useTitle } from '@/lib/useTitle';
import { count, dateLong, money, time } from '@/lib/utils';

export default function EventDetail() {
  const { slug = '' } = useParams();
  const { data, error, refetch } = useQuery({ queryKey: ['event', slug], queryFn: () => api.event(slug) });
  useTitle(data?.event.title);
  if (error) return <div className="shell py-20"><ErrorState error={error} retry={() => refetch()} /></div>;
  if (!data) {
    return (
      <div className="shell grid gap-10 pt-10 lg:grid-cols-[1.600fr_1fr]">
        <div><Skeleton className="aspect-[16/10] w-full" /><Skeleton className="mt-8 h-14 w-3/4" /></div>
        <Skeleton className="h-96" />
      </div>
    );
  }
  const { event: e, tiers } = data;
  const hours = Math.floor(data.durationMinutes / 60);
  const past = new Date(e.startsAt) <= new Date();
  const closed = past ? 'This event has taken place' : e.status === 'CANCELLED' ? 'This event was cancelled' : e.status === 'PAUSED' ? 'Sales are paused' : e.seatsAvailable === 0 ? 'Sold out' : null;

  return (
    <article className="shell pt-6 lg:pt-10">
      <div className="grid gap-x-12 gap-y-8 lg:grid-cols-[1.600fr_1fr]">
        <div className="min-w-0">
          <EventImage image={e.imageKey} large className="aspect-[4/3] w-full rounded-lg sm:aspect-[16/10]" />
          <h1 className="mt-8 text-[clamp(2.500rem,6vw,4.500rem)] leading-[0.95] font-extrabold">{e.title}</h1>
          <p className="mt-4 text-xl text-soft sm:text-2xl">{e.tagline}</p>
          <p className="mt-8 max-w-[62ch] text-lg leading-relaxed">{data.description}</p>

          <dl className="mt-10 grid grid-cols-2 gap-x-8 gap-y-6 border-t border-line pt-6 sm:grid-cols-4">
            {[
              ['Doors', time(data.doorsAt, e.timeZone)], ['Starts', time(e.startsAt, e.timeZone)],
              ['Runs', `${hours ? `${hours}h ` : ''}${data.durationMinutes % 60 ? `${data.durationMinutes % 60}m` : ''}`], ['Ages', data.ageLimit],
            ].map(([k, v]) => <div key={k}><dt className="text-sm text-soft">{k}</dt><dd className="mt-0.5 font-semibold">{v}</dd></div>)}
          </dl>
        </div>

        <aside className="lg:sticky lg:top-24 lg:self-start">
          <div className="rounded-lg border border-line bg-surface">
            <div className="p-6">
              <p className="font-display text-2xl leading-tight font-bold">{dateLong(e.startsAt, e.timeZone)}</p>
              <p className="mt-1 text-soft">{time(e.startsAt, e.timeZone)}</p>
              <p className="mt-4 font-semibold">{e.venueName}</p>
              <p className="text-soft">{data.venueAddress}</p>
            </div>
            <div className="tear" />
            <div className="p-6">
              <h2 className="text-lg font-bold">Prices</h2>
              <ul className="mt-2">
                {tiers.map((t) => (
                  <li key={t.id} className="flex items-baseline justify-between gap-4 border-b border-line py-2.5 last:border-0">
                    <span>{t.name}<span className="block text-sm text-soft">{t.available ? `${count(t.available)} available` : 'Sold out'}</span></span>
                    <span className="tnum font-semibold">{money(t.priceCents)}</span>
                  </li>
                ))}
              </ul>
              {closed ? <Button className="mt-5 w-full" size="lg" disabled>{closed}</Button> : (
                <Button asChild className="mt-5 w-full" size="lg">
                  <Link to={`/events/${e.slug}/${e.waitingRoom ? 'queue' : 'seats'}`}>{e.waitingRoom ? 'Join the waiting room' : 'Choose seats'}<ArrowRight /></Link>
                </Button>
              )}
              {e.waitingRoom && !closed && <p className="mt-4 flex gap-2.5 text-sm text-soft"><Users className="mt-0.5 size-4 shrink-0 text-violet" aria-hidden />High demand. You will be let in by arrival order, then pick your seats.</p>}
              <p className="mt-4 text-sm text-soft">Up to {data.maxSeatsPerOrder} seats per order. Free cancellation until 24 hours before.</p>
            </div>
          </div>
        </aside>
      </div>
    </article>
  );
}
