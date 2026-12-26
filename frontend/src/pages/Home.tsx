import { useQuery } from '@tanstack/react-query';
import { ArrowRight, Search } from 'lucide-react';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { CATEGORY, EventCard, EventCardSkeleton, EventImage, EventRow } from '@/components/event';
import { ErrorState, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { api } from '@/lib/api';
import type { Category } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { dateLong } from '@/lib/utils';

const TILES: { category: Category; image: string }[] = [
  { category: 'CONCERT', image: 'acoustic' }, { category: 'SPORT', image: 'night-stadium' },
  { category: 'MOVIE', image: 'red-cinema' }, { category: 'LIVE', image: 'gilded-opera' },
];

export default function Home() {
  useTitle();
  const navigate = useNavigate();
  const [query, setQuery] = useState('');
  const featured = useQuery({ queryKey: ['events', 'featured'], queryFn: () => api.events(new URLSearchParams({ featured: 'true', sort: 'popular', size: '7' })) });
  const soon = useQuery({ queryKey: ['events', 'soon'], queryFn: () => api.events(new URLSearchParams({ sort: 'date', size: '6' })) });
  // The headline show is the waiting-room concert when there is one, because that is the night people come for.
  const items = featured.data?.items ?? [];
  const lead = items.find((e) => e.waitingRoom && e.category === 'CONCERT') ?? items[0];
  const rest = items.filter((e) => e !== lead);

  return (
    <>
      <section className="shell grid gap-8 pt-8 pb-14 lg:grid-cols-12 lg:gap-10 lg:pt-12">
        <div className="flex min-w-0 flex-col lg:col-span-5">
          <h1 className="animate-rise text-[clamp(3.25rem,8.200vw,6.250rem)] leading-[0.88] font-extrabold">Be in<br />the room.</h1>
          <p className="mt-6 max-w-sm text-lg text-soft">Pick your exact seat, hold it for five minutes, and pay without racing anyone.</p>
          <form
            role="search"
            className="mt-8 flex max-w-md rounded-md border border-ink bg-surface p-1.5 focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-violet"
            onSubmit={(e) => { e.preventDefault(); navigate(`/events?q=${encodeURIComponent(query)}`); }}
          >
            <Search className="mt-3 ml-3 size-5 shrink-0 text-soft" aria-hidden />
            <input value={query} onChange={(e) => setQuery(e.target.value)} aria-label="Search events" placeholder="Artist, team, film or city" className="h-11 min-w-0 flex-1 bg-transparent px-3 text-base outline-none placeholder:text-soft" />
            <Button type="submit">Search</Button>
          </form>
        </div>
        <div className="min-w-0 lg:col-span-7">
          {lead ? (
            <Link to={`/events/${lead.slug}`} className="group relative block overflow-hidden rounded-lg bg-ink text-white">
              <EventImage image={lead.imageKey} large className="aspect-[4/5] w-full transition-transform duration-1000 ease-out-quint group-hover:scale-[1.02] sm:aspect-[16/11]" />
              <div className="absolute inset-0 bg-gradient-to-t from-black/85 via-black/25 to-transparent" />
              <div className="absolute inset-x-0 bottom-0 flex flex-col gap-4 p-5 sm:flex-row sm:items-end sm:justify-between sm:p-8">
                <div>
                  <p className="font-semibold">{dateLong(lead.startsAt, lead.timeZone)}</p>
                  <h2 className="mt-1 text-3xl leading-[1.02] font-bold sm:text-[2.750rem]">{lead.title}</h2>
                  <p className="mt-2 text-white/85">{lead.venueName}, {lead.city}</p>
                </div>
                <span className="inline-flex h-11 shrink-0 items-center gap-2 self-start rounded-md bg-white px-5 font-semibold text-ink transition-colors group-hover:bg-violet group-hover:text-white sm:self-auto">Get tickets<ArrowRight className="size-4" aria-hidden /></span>
              </div>
            </Link>
          ) : featured.isError ? <ErrorState error={featured.error} retry={() => featured.refetch()} /> : <Skeleton className="aspect-[4/5] w-full rounded-lg sm:aspect-[16/11]" />}
        </div>
      </section>

      <section className="shell" aria-labelledby="featured">
        <div className="flex items-end justify-between gap-4 border-t border-ink pt-5">
          <h2 id="featured" className="text-3xl font-bold sm:text-4xl">Worth leaving the house for</h2>
          <Link to="/events?sort=popular" className="shrink-0 font-semibold text-violet-deep underline-offset-4 hover:underline">See all</Link>
        </div>
        <div className="mt-7 grid gap-x-6 gap-y-10 sm:grid-cols-2 lg:grid-cols-3">
          {featured.isPending ? Array.from({ length: 3 }, (_, i) => <EventCardSkeleton key={i} />) : rest.slice(0, 6).map((e) => <EventCard key={e.id} event={e} />)}
        </div>
      </section>

      <section className="shell mt-24 grid gap-x-12 lg:grid-cols-[1fr_2.200fr]" aria-labelledby="soon">
        <div className="pb-8">
          <h2 id="soon" className="text-3xl font-bold sm:text-4xl">Coming up first</h2>
          <p className="mt-3 max-w-xs text-soft">The next dates on sale, in the order they happen.</p>
        </div>
        <div className="border-b border-line">
          {soon.isPending ? Array.from({ length: 5 }, (_, i) => <Skeleton key={i} className="my-4 h-16" />) : soon.data?.items.map((e) => <EventRow key={e.id} event={e} />)}
        </div>
      </section>

      <section className="shell mt-24" aria-label="Browse by category">
        <div className="grid grid-cols-2 gap-3 lg:grid-cols-4 lg:gap-4">
          {TILES.map((t) => (
            <Link key={t.category} to={`/events?category=${t.category}`} className="group relative overflow-hidden rounded-md bg-ink">
              <EventImage image={t.image} className="aspect-[3/4] w-full opacity-75 transition-opacity duration-500 group-hover:opacity-100" />
              <span className="absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/80 to-transparent p-4 pt-16 font-display text-xl font-bold text-white sm:text-2xl">{CATEGORY[t.category]}</span>
            </Link>
          ))}
        </div>
      </section>

      <section className="shell mt-24" aria-labelledby="fair">
        <div className="grid gap-10 border-t border-ink pt-5 lg:grid-cols-[1fr_2.200fr]">
          <h2 id="fair" className="text-3xl font-bold sm:text-4xl">How we keep it fair</h2>
          <dl className="grid gap-8 sm:grid-cols-3">
            {[
              ['One seat, one buyer', 'The moment you hold a seat, nobody else can take it. If you leave, it goes straight back on sale.'],
              ['Five calm minutes', 'Your seats stay yours while you pay. The clock runs on our side, so refreshing the page never costs you time.'],
              ['A real queue', 'Big on-sales open a waiting room. People are let in by arrival order, and refreshing does not move you back.'],
            ].map(([term, text]) => (
              <div key={term}><dt className="font-display text-xl font-bold">{term}</dt><dd className="mt-2 text-soft">{text}</dd></div>
            ))}
          </dl>
        </div>
      </section>
    </>
  );
}
