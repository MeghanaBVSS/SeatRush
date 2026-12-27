import { Heart, Users, Zap } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import type { EventCard as Card, Category } from '@/lib/types';
import { useFavourites } from '@/lib/useFavourites';
import { cn, count, dateShort, day, money, month, time, weekday } from '@/lib/utils';
import { Skeleton } from './states';
import { Badge } from './ui/badge';

export const CATEGORY: Record<Category, string> = { CONCERT: 'Concerts', SPORT: 'Sport', MOVIE: 'Film', LIVE: 'Theatre & live' };

export function EventImage({ image, className, large, alt = '' }: { image: string; className?: string; large?: boolean; alt?: string }) {
  return (
    <img
      src={`/images/${image}.jpg`}
      srcSet={large ? undefined : `/images/${image}-sm.jpg 640w, /images/${image}.jpg 1024w`}
      sizes={large ? undefined : '(min-width: 1024px) 400px, (min-width: 640px) 50vw, 100vw'}
      alt={alt}
      loading={large ? 'eager' : 'lazy'}
      className={cn('bg-sand object-cover', className)}
    />
  );
}

/** Says something only when it helps the decision. */
export function availabilityNote(e: Pick<Card, 'seatsAvailable' | 'seatsTotal' | 'status'>) {
  if (e.status === 'PAUSED') return { text: 'Sales paused', tone: 'neutral' as const };
  if (e.seatsAvailable === 0) return { text: 'Sold out', tone: 'neutral' as const };
  if (e.seatsAvailable <= 60 || e.seatsAvailable / e.seatsTotal < 0.3) return { text: `${count(e.seatsAvailable)} seats left`, tone: 'warn' as const };
  return null;
}

export function FavouriteButton({ event, className }: { event: Pick<Card, 'id' | 'title'>; className?: string }) {
  const favourites = useFavourites();
  const navigate = useNavigate();
  const on = favourites.has(event.id);
  return (
    <button
      type="button"
      aria-pressed={on}
      aria-label={`Save ${event.title}`}
      onClick={() => (favourites.signedIn ? favourites.toggle(event.id) : navigate(`/login?next=${encodeURIComponent(window.location.pathname + window.location.search)}`))}
      className={cn('grid size-11 place-items-center rounded-full bg-obsidian/75 text-ivory backdrop-blur-sm transition-[background-color,transform] hover:bg-obsidian active:scale-90', className)}
    >
      <Heart className={cn('size-5 transition-colors', on && 'fill-accent text-accent')} aria-hidden />
    </button>
  );
}

export function SaleBadge({ percent }: { percent: number }) {
  return percent > 0 ? <span className="inline-flex items-center gap-1 rounded-sm bg-accent px-2 py-0.5 text-xs font-semibold text-on-accent"><Zap className="size-3 fill-current" aria-hidden />Up to {percent}% off</span> : null;
}

export function EventCard({ event }: { event: Card }) {
  const note = availabilityNote(event);
  return (
    <div className="reveal relative">
    <Link to={`/events/${event.slug}`} className="group block">
      <div className="overflow-hidden rounded-md">
        <EventImage image={event.imageKey} className="aspect-[4/5] w-full transition-transform duration-1000 ease-out-quint group-hover:scale-[1.04] sm:aspect-[5/6]" />
      </div>
      <p className="mt-3.5 text-sm font-semibold text-accent-text">{dateShort(event.startsAt, event.timeZone)}, {time(event.startsAt, event.timeZone)}</p>
      <h3 className="mt-1 text-[1.65rem] leading-[1.08] decoration-1 underline-offset-4 group-hover:underline">{event.title}</h3>
      <p className="mt-1 text-[15px] text-soft">{event.venueName}, {event.city}</p>
      <p className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1.5 text-[15px]">
        <span className="font-semibold">From {money(event.minPriceCents)}</span>
        <SaleBadge percent={event.discountPercent} />
        {note && <Badge tone={note.tone}>{note.text}</Badge>}
        {event.waitingRoom && <Badge tone="accent"><Users aria-hidden />Waiting room</Badge>}
      </p>
    </Link>
    <FavouriteButton event={event} className="absolute top-3 right-3" />
    </div>
  );
}

export function EventCardSkeleton() {
  return (
    <div>
      <Skeleton className="aspect-[4/5] w-full sm:aspect-[5/6]" />
      <Skeleton className="mt-4 h-4 w-32" />
      <Skeleton className="mt-2 h-6 w-4/5" />
      <Skeleton className="mt-2 h-4 w-1/2" />
    </div>
  );
}

/** Programme-style listing: date first, because that is how people scan what is on. */
export function EventRow({ event }: { event: Card }) {
  const note = availabilityNote(event);
  return (
    <Link to={`/events/${event.slug}`} className="group grid grid-cols-[3.75rem_1fr] items-center gap-x-4 border-t border-line py-5 sm:grid-cols-[4.5rem_1fr_auto] sm:gap-x-8">
      <div className="leading-none">
        <p className="text-[13px] font-semibold text-soft">{weekday(event.startsAt, event.timeZone)}, {month(event.startsAt, event.timeZone)}</p>
        <p className="tnum mt-1 font-display text-5xl">{day(event.startsAt, event.timeZone)}</p>
      </div>
      <div className="min-w-0">
        <h3 className="text-2xl leading-tight decoration-1 underline-offset-4 group-hover:underline sm:text-[2rem]">{event.title}</h3>
        <p className="mt-0.5 text-[15px] text-soft">{event.venueName}, {event.city}, {time(event.startsAt, event.timeZone)}</p>
      </div>
      <div className="col-start-2 mt-2 flex items-center gap-3 sm:col-start-3 sm:mt-0">
        <SaleBadge percent={event.discountPercent} />
        {note && <Badge tone={note.tone}>{note.text}</Badge>}
        <span className="tnum font-semibold sm:w-24 sm:text-right">From {money(event.minPriceCents)}</span>
      </div>
    </Link>
  );
}
