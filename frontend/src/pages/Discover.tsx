import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Search, X, Zap } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { CATEGORY, EventCard, EventCardSkeleton } from '@/components/event';
import { EmptyState, ErrorState } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Input, Select } from '@/components/ui/field';
import { api } from '@/lib/api';
import type { Category } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { cn, plural } from '@/lib/utils';

const SIZE = 12;
const DAYS: Record<string, [string, number]> = { week: ['Next 7 days', 7], month: ['Next 30 days', 30], quarter: ['Next 90 days', 90] };

/** Filters live in the URL, so results can be shared and the back button works. */
export default function Discover() {
  const [params, setParams] = useSearchParams();
  const category = params.get('category') as Category | null;
  const q = params.get('q') ?? '';
  const [text, setText] = useState(q);
  const page = Number(params.get('page') ?? 0);
  useTitle(category ? CATEGORY[category] : q ? `Results for ${q}` : 'All events');

  const set = (key: string, value: string | null) => {
    setParams((current) => {
      const next = new URLSearchParams(current);
      if (value) next.set(key, value);
      else next.delete(key);
      if (key !== 'page') next.delete('page');
      return next;
    }, { replace: key === 'q' });
  };

  useEffect(() => setText(q), [q]);
  useEffect(() => {
    if (text === q) return;
    const timer = window.setTimeout(() => set('q', text.trim() || null), 300);
    return () => window.clearTimeout(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- only typing should schedule a search
  }, [text]);

  const request = new URLSearchParams({ size: String(SIZE), page: String(page), sort: params.get('sort') ?? 'date' });
  if (q) request.set('q', q);
  if (category) request.set('category', category);
  if (params.get('city')) request.set('city', params.get('city')!);
  if (params.get('max')) request.set('maxPriceCents', params.get('max')!);
  if (params.get('seats')) request.set('seats', params.get('seats')!);
  if (params.has('sale')) request.set('flash', 'true');
  const window_ = DAYS[params.get('when') ?? ''];
  if (window_) {
    const until = new Date();
    until.setHours(0, 0, 0, 0);
    until.setDate(until.getDate() + window_[1] + 1);
    request.set('to', until.toISOString());
  }

  const events = useQuery({ queryKey: ['events', request.toString()], queryFn: () => api.events(request), placeholderData: keepPreviousData });
  const cities = useQuery({ queryKey: ['cities'], queryFn: api.cities, staleTime: 300_000 });
  const filtered = ['q', 'category', 'city', 'max', 'when', 'seats', 'sale'].some((k) => params.has(k));
  const pages = Math.ceil((events.data?.total ?? 0) / SIZE);

  return (
    <div className="shell pt-10">
      <h1 className="text-5xl leading-none sm:text-8xl">{category ? CATEGORY[category] : 'All events'}</h1>

      <div className="mt-8 flex flex-wrap gap-2" role="group" aria-label="Category">
        {([null, ...Object.keys(CATEGORY)] as (Category | null)[]).map((c) => (
          <button key={c ?? 'all'} type="button" aria-pressed={category === c} onClick={() => set('category', c)} className={cn('h-10 rounded-md border px-4 text-[15px] font-semibold transition-colors', category === c ? 'border-ink bg-ink text-paper' : 'border-line bg-surface hover:border-ink')}>
            {c ? CATEGORY[c] : 'Everything'}
          </button>
        ))}
        <button type="button" aria-pressed={params.has('sale')} onClick={() => set('sale', params.has('sale') ? null : '1')} className={cn('flex h-10 items-center gap-1.5 rounded-md border px-4 text-[15px] font-semibold transition-colors', params.has('sale') ? 'border-accent bg-accent text-on-accent' : 'border-line bg-surface hover:border-ink')}><Zap className="size-4" aria-hidden />Flash sales</button>
      </div>

      <div className="mt-4 grid grid-cols-2 gap-2 lg:grid-cols-[2fr_1fr_1fr_1fr_1fr_1fr]">
        <div className="relative col-span-2 lg:col-span-1">
          <Search className="absolute top-3.5 left-3.5 size-4 text-soft" aria-hidden />
          <Input type="search" aria-label="Search events" placeholder="Artist, team, film or city" className="pl-10" value={text} onChange={(e) => setText(e.target.value)} />
        </div>
        <Select aria-label="City" value={params.get('city') ?? ''} onChange={(e) => set('city', e.target.value)}>
          <option value="">Any city</option>
          {cities.data?.map((c) => <option key={c}>{c}</option>)}
        </Select>
        <Select aria-label="Date" value={params.get('when') ?? ''} onChange={(e) => set('when', e.target.value)}>
          <option value="">Any date</option>
          {Object.entries(DAYS).map(([k, [label]]) => <option key={k} value={k}>{label}</option>)}
        </Select>
        <Select aria-label="Price" value={params.get('max') ?? ''} onChange={(e) => set('max', e.target.value)}>
          <option value="">Any price</option>
          {[25, 50, 75].map((p) => <option key={p} value={p * 100}>Under ${p}</option>)}
        </Select>
        <Select aria-label="Seats needed" value={params.get('seats') ?? ''} onChange={(e) => set('seats', e.target.value)}>
          <option value="">Any group size</option>
          {[2, 4, 6, 8].map((n) => <option key={n} value={n}>{n} seats or more</option>)}
        </Select>
        <Select aria-label="Sort by" className="max-lg:col-span-2" value={params.get('sort') ?? 'date'} onChange={(e) => set('sort', e.target.value === 'date' ? null : e.target.value)}>
          <option value="date">Soonest first</option>
          <option value="popular">Most popular</option>
          <option value="price-asc">Lowest price</option>
          <option value="price-desc">Highest price</option>
        </Select>
      </div>

      <div className="mt-6 mb-7 flex min-h-9 items-center gap-3 border-b border-line pb-4">
        <p aria-live="polite" className="text-soft">{events.data ? plural(events.data.total, 'event') : 'Loading events'}</p>
        {filtered && <Button variant="ghost" size="sm" onClick={() => setParams({})}><X aria-hidden />Clear filters</Button>}
      </div>

      {events.isError ? <ErrorState error={events.error} retry={() => events.refetch()} /> : events.isPending ? (
        <div className="grid gap-x-6 gap-y-10 sm:grid-cols-2 lg:grid-cols-3">{Array.from({ length: 6 }, (_, i) => <EventCardSkeleton key={i} />)}</div>
      ) : events.data.total === 0 ? (
        <EmptyState title="Nothing matches yet" action={<Button variant="ink" onClick={() => setParams({})}>Show all events</Button>}>Try a different date or city, or search for something broader.</EmptyState>
      ) : (
        <div className={cn('grid gap-x-6 gap-y-10 transition-opacity sm:grid-cols-2 lg:grid-cols-3', events.isPlaceholderData && 'opacity-50')}>
          {events.data.items.map((e) => <EventCard key={e.id} event={e} />)}
        </div>
      )}

      {pages > 1 && (
        <nav aria-label="Pages" className="mt-14 flex items-center justify-center gap-4">
          <Button variant="outline" disabled={page === 0} onClick={() => { set('page', page > 1 ? String(page - 1) : null); window.scrollTo(0, 0); }}>Previous</Button>
          <span className="tnum text-soft">Page {page + 1} of {pages}</span>
          <Button variant="outline" disabled={page + 1 >= pages} onClick={() => { set('page', String(page + 1)); window.scrollTo(0, 0); }}>Next</Button>
        </nav>
      )}
    </div>
  );
}
