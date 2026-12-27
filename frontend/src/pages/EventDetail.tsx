import { useQuery } from '@tanstack/react-query';
import { ArrowRight, CalendarPlus, Share2, Users } from 'lucide-react';
import { Link, useParams } from 'react-router-dom';
import { EventImage, FavouriteButton, SaleBadge } from '@/components/event';
import { toast } from 'sonner';
import { ErrorState, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { api } from '@/lib/api';
import { addToCalendar } from '@/lib/calendar';
import { useTitle } from '@/lib/useTitle';
import { copy, count, dateLong, money, stamp, time } from '@/lib/utils';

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

  const share = async () => {
    const link = { title: e.title, url: `${window.location.origin}/events/${e.slug}` };
    if (navigator.share) return navigator.share(link).catch(() => undefined); // closing the share sheet is not an error
    if (await copy(link.url)) toast.success('Link copied');
    else toast.error('Copy the address from the address bar.');
  };

  return (
    <article>
      <header className="relative isolate">
        <div className="vignette absolute inset-0 -z-10 overflow-hidden"><EventImage image={e.imageKey} large className="size-full animate-settle" /></div>
        <div className="shell flex min-h-[68dvh] flex-col justify-end pt-32 pb-8 lg:pb-12">
          <SaleBadge percent={e.discountPercent} />
          <h1 className="mt-3 max-w-5xl text-[clamp(3rem,9vw,8rem)] leading-[0.88] tracking-[-0.035em]">{e.title}</h1>
          <div className="mt-6 flex items-end justify-between gap-6">
            <p className="max-w-xl text-xl text-ivory/85 sm:text-2xl">{e.tagline}</p>
            <div className="flex shrink-0 gap-2">
              <button type="button" aria-label="Share this event" onClick={() => void share()} className="grid size-11 place-items-center rounded-full bg-obsidian/75 text-ivory hover:bg-obsidian"><Share2 className="size-5" aria-hidden /></button>
              <FavouriteButton event={e} />
            </div>
          </div>
        </div>
      </header>
      <div className="shell mt-10 grid gap-x-16 gap-y-10 lg:grid-cols-[1.600fr_1fr]">
        <div className="min-w-0 max-lg:order-2">
          <p className="max-w-[60ch] text-xl leading-relaxed">{data.description}</p>

          <dl className="mt-10 grid grid-cols-2 gap-x-8 gap-y-6 border-t border-line pt-6 sm:grid-cols-4">
            {[
              ['Doors', time(data.doorsAt, e.timeZone)], ['Starts', time(e.startsAt, e.timeZone)],
              ['Runs', `${hours ? `${hours}h ` : ''}${data.durationMinutes % 60 ? `${data.durationMinutes % 60}m` : ''}`], ['Ages', data.ageLimit],
            ].map(([k, v]) => <div key={k}><dt className="text-sm text-soft">{k}</dt><dd className="mt-0.5 font-semibold">{v}</dd></div>)}
          </dl>
          <Button variant="outline" className="mt-8" onClick={() => addToCalendar({ title: e.title, startsAt: e.startsAt, minutes: data.durationMinutes, place: `${e.venueName}, ${data.venueAddress}`, url: `${window.location.origin}/events/${e.slug}` })}><CalendarPlus aria-hidden />Add to calendar</Button>
        </div>

        <aside className="lg:sticky lg:top-24 lg:self-start">
          <div data-theme="ivory" className="rounded-lg bg-surface">
            <div className="p-6">
              <p className="font-display text-3xl leading-tight">{dateLong(e.startsAt, e.timeZone)}</p>
              <p className="mt-1 text-soft">{time(e.startsAt, e.timeZone)}</p>
              <p className="mt-4 font-semibold">{e.venueName}</p>
              <p className="text-soft">{data.venueAddress}</p>
            </div>
            <div className="tear" />
            <div className="p-6">
              <h2 className="text-2xl">Prices</h2>
              <ul className="mt-2">
                {tiers.map((t) => (
                  <li key={t.id} className="flex items-baseline justify-between gap-4 border-b border-line py-2.5 last:border-0">
                    <span>{t.name}<span className="block text-sm text-soft">{t.available ? `${count(t.available)} available` : 'Sold out'}</span></span>
                    <span className="tnum text-right font-semibold">{t.basePriceCents > t.priceCents && <s className="mr-2 font-normal text-soft"><span className="sr-only">Was </span>{money(t.basePriceCents)}</s>}{money(t.priceCents)}{t.saleEndsAt && <span className="block text-sm font-normal text-soft">until {stamp(t.saleEndsAt)}</span>}</span>
                  </li>
                ))}
              </ul>
              {closed ? <Button className="mt-5 w-full" size="lg" disabled>{closed}</Button> : (
                <Button asChild className="mt-5 w-full" size="lg">
                  <Link to={`/events/${e.slug}/${e.waitingRoom ? 'queue' : 'seats'}`}>{e.waitingRoom ? 'Join the waiting room' : 'Choose seats'}<ArrowRight /></Link>
                </Button>
              )}
              {e.waitingRoom && !closed && <p className="mt-4 flex gap-2.5 text-sm text-soft"><Users className="mt-0.5 size-4 shrink-0 text-accent-text" aria-hidden />High demand. You will be let in by arrival order, then pick your seats.</p>}
              <p className="mt-4 text-sm text-soft">Up to {data.maxSeatsPerOrder} seats per order. Free cancellation until 24 hours before.</p>
            </div>
          </div>
        </aside>
      </div>
    </article>
  );
}
