import { useMutation, useQuery } from '@tanstack/react-query';
import { ArrowLeft, ChevronUp, Minus, Plus, Sparkles, X } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { toast } from 'sonner';
import { SeatMap, tierColor } from '@/components/seat-map';
import { ErrorState } from '@/components/states';
import { Button } from '@/components/ui/button';
import { admission } from '@/lib/admission';
import { api, ApiError } from '@/lib/api';
import { bestAvailable } from '@/lib/seats';
import type { Seat } from '@/lib/types';
import { useSeatStates } from '@/lib/useSeatStates';
import { useTitle } from '@/lib/useTitle';
import { cn, dateShort, money, plural, time } from '@/lib/utils';

export default function SeatSelection() {
  const { slug = '' } = useParams();
  const navigate = useNavigate();
  const event = useQuery({ queryKey: ['event', slug], queryFn: () => api.event(slug) });
  const e = event.data?.event;
  useTitle(e ? `Choose seats, ${e.title}` : 'Choose seats');
  const max = event.data?.maxSeatsPerOrder ?? 6;

  const map = useQuery({ queryKey: ['seat-map', e?.id], queryFn: () => api.seatMap(e!.id), enabled: !!e, staleTime: 60_000 });
  const existing = useQuery({ queryKey: ['active-reservation', e?.id], queryFn: () => api.activeReservation(e!.id), enabled: !!e, staleTime: 0, gcTime: 0 });
  // A direct link or an expired session goes back through the waiting room. The API enforces the same rule.
  const queue = useQuery({ queryKey: ['queue', e?.id], queryFn: () => api.queue(e!.id), enabled: !!e?.waitingRoom, staleTime: 0, gcTime: 0, refetchInterval: 20_000 });
  useEffect(() => {
    if (!e || !queue.data) return;
    if (queue.data.admissionToken) admission.set(e.id, queue.data.admissionToken);
    else if (queue.data.state !== 'NOT_REQUIRED' && !existing.data && !existing.isPending) navigate(`/events/${slug}/queue`, { replace: true });
  }, [e, queue.data, existing.data, existing.isPending, navigate, slug]);

  const { states, live, loading, error } = useSeatStates(e?.id);
  const [selected, setSelected] = useState<ReadonlySet<number>>(new Set());
  const [tier, setTier] = useState<number | null>(null);
  const [party, setParty] = useState(2);
  const [open, setOpen] = useState(false);

  const tiers = useMemo(() => new Map(map.data?.tiers.map((t) => [t.rank, t])), [map.data]);
  const sections = useMemo(() => new Map(map.data?.sections.map((s) => [s.code, s.name])), [map.data]);
  const chosen = useMemo(() => map.data?.seats.filter((s) => selected.has(s.id)) ?? [], [map.data, selected]);
  const total = chosen.reduce((sum, s) => sum + (tiers.get(s.t)?.priceCents ?? 0), 0);

  const attempt = useRef<{ seats: string; key: string } | null>(null);
  const hold = useMutation({
    mutationFn: () => {
      // The same selection reuses its key, so a retry after a lost response cannot hold twice.
      const seats = chosen.map((s) => s.id).join();
      if (attempt.current?.seats !== seats) attempt.current = { seats, key: crypto.randomUUID() };
      return api.reserve(e!.id, chosen.map((s) => s.id), attempt.current.key, admission.get(e!.id));
    },
    onSuccess: (r) => navigate(`/checkout/${r.id}`),
    onError: (err) => {
      if (!(err instanceof ApiError) || err.status !== 0) attempt.current = null;
      if (err instanceof ApiError && err.code === 'NOT_ADMITTED') return navigate(`/events/${slug}/queue`);
      if (err instanceof ApiError && err.code === 'ACTIVE_RESERVATION') void existing.refetch();
      toast.error(err instanceof ApiError ? err.message : 'We could not hold those seats. Please try again.');
    },
  });

  // Someone else took a seat that was selected here but not held yet.
  const holding = hold.isPending || hold.isSuccess;
  useEffect(() => {
    if (holding) return;
    const lost = [...selected].filter((id) => states.has(id));
    if (!lost.length) return;
    setSelected(new Set([...selected].filter((id) => !states.has(id))));
    toast.warning(lost.length === 1 ? 'One of your seats was just taken.' : `${lost.length} of your seats were just taken.`);
  }, [states, selected, holding]);

  const toggle = useCallback((seat: Seat) => {
    setSelected((current) => {
      const next = new Set(current);
      if (next.has(seat.id)) next.delete(seat.id);
      else if (next.size >= max) {
        toast.info(`You can choose up to ${max} seats.`);
        return current;
      } else next.add(seat.id);
      return next;
    });
  }, [max]);

  const pick = () => {
    const found = bestAvailable(map.data!.seats, states, party, tier, map.data!.stage);
    if (found.length < party) return toast.info(`Only ${plural(found.length, 'seat')} left here. Try another price.`);
    setSelected(new Set(found.map((s) => s.id)));
    setOpen(true);
  };

  if (event.error || map.error || error) {
    return <div className="shell py-24"><ErrorState error={event.error ?? map.error ?? error} retry={() => { void event.refetch(); void map.refetch(); }} /></div>;
  }

  const summary = (
    <>
      <ul className="grid gap-px">
        {chosen.map((s) => (
          <li key={s.id} className="flex items-center gap-3 border-b border-house-line py-3">
            <span className="size-3 shrink-0 rounded-full" style={{ background: tierColor(s.t) }} aria-hidden />
            <span className="min-w-0 flex-1"><span className="block truncate font-semibold">{sections.get(s.s)}</span><span className="block text-sm text-house-soft">Row {s.r}, seat {s.n}{s.a && ', wheelchair space'}</span></span>
            <span className="tnum font-semibold">{money(tiers.get(s.t)?.priceCents ?? 0)}</span>
            <button type="button" aria-label={`Remove row ${s.r} seat ${s.n}`} onClick={() => toggle(s)} className="grid size-9 place-items-center rounded-md text-house-soft hover:bg-house-line hover:text-white"><X className="size-4" /></button>
          </li>
        ))}
      </ul>
    </>
  );

  return (
    <div className="flex h-dvh flex-col bg-house text-white">
      <header className="flex items-center gap-4 border-b border-house-line px-4 py-3 sm:px-6">
        <Link to={`/events/${slug}`} aria-label="Back to event" className="grid size-10 shrink-0 place-items-center rounded-md hover:bg-house-2"><ArrowLeft className="size-5" /></Link>
        <div className="min-w-0 flex-1">
          <h1 className="truncate text-lg leading-tight font-bold sm:text-xl">{e?.title ?? 'Loading'}</h1>
          {e && <p className="truncate text-sm text-house-soft">{dateShort(e.startsAt, e.timeZone)}, {time(e.startsAt, e.timeZone)}, {e.venueName}</p>}
        </div>
        <p className="flex shrink-0 items-center gap-2 text-sm text-house-soft" title={live ? 'Seats update as people book' : 'Reconnecting; seats refresh every few seconds'}>
          <span className={cn('size-2 rounded-full', live ? 'bg-[#46d38f]' : 'bg-[#f0b34d]')} aria-hidden /><span>{live ? 'Live' : 'Syncing'}</span>
        </p>
      </header>

      <div className="flex min-h-0 flex-1 flex-col lg:flex-row">
        <main className="relative flex min-h-0 min-w-0 flex-1 flex-col">
          <div className="flex gap-2 overflow-x-auto px-4 py-3 sm:px-6" role="group" aria-label="Show one price">
            {map.data?.tiers.map((t) => (
              <button key={t.id} type="button" aria-pressed={tier === t.rank} onClick={() => setTier(tier === t.rank ? null : t.rank)} className={cn('flex h-10 shrink-0 items-center gap-2 rounded-md border px-3 text-sm transition-colors', tier === t.rank ? 'border-white bg-white text-ink' : 'border-house-line hover:border-house-soft')}>
                <span className="size-3 rounded-full" style={{ background: tierColor(t.rank) }} aria-hidden />{t.name}<span className="tnum font-semibold">{money(t.priceCents)}</span>
              </button>
            ))}
          </div>
          {map.data && !loading ? <SeatMap map={map.data} states={states} selected={selected} onToggle={toggle} tierFilter={tier} className="min-h-0 flex-1" /> : (
            <div className="grid flex-1 place-items-center text-house-soft" role="status">Opening the house…</div>
          )}
          <Legend />
        </main>

        <aside aria-label="Your seats" className="shrink-0 border-t border-house-line bg-house-2 lg:flex lg:w-[23.500rem] lg:flex-col lg:border-t-0 lg:border-l">
          {existing.data && (
            <div className="border-b border-house-line bg-violet px-5 py-4">
              <p className="font-semibold">You are already holding {plural(existing.data.seats.length, 'seat')} for this event.</p>
              <div className="mt-3 flex gap-2">
                <Button size="sm" className="bg-white text-ink hover:bg-violet-wash" onClick={() => navigate(`/checkout/${existing.data!.id}`)}>Continue to payment</Button>
                <Button size="sm" className="border border-white/50 bg-transparent" onClick={() => void api.release(existing.data!.id).then(() => existing.refetch())}>Release them</Button>
              </div>
            </div>
          )}

          <div className={cn('px-5 pt-4 lg:pt-6', chosen.length > 0 && 'max-lg:hidden')}>
            <h2 className="text-lg font-bold max-lg:hidden">Want us to pick?</h2>
            <div className="flex items-center gap-3 lg:mt-3">
              <div className="flex items-center rounded-md border border-house-line">
                <button type="button" aria-label="Fewer seats" disabled={party <= 1} onClick={() => setParty(party - 1)} className="grid size-11 place-items-center disabled:opacity-40"><Minus className="size-4" /></button>
                <span className="tnum w-6 text-center font-semibold" aria-live="polite" aria-label={plural(party, 'seat')}>{party}</span>
                <button type="button" aria-label="More seats" disabled={party >= max} onClick={() => setParty(party + 1)} className="grid size-11 place-items-center disabled:opacity-40"><Plus className="size-4" /></button>
              </div>
              <Button variant="house" className="flex-1 bg-house" disabled={!map.data} onClick={pick}><Sparkles aria-hidden />Best available</Button>
            </div>
          </div>

          <div className="hidden min-h-0 flex-1 flex-col px-5 pt-6 lg:flex">
            <h2 className="text-lg font-bold">Your seats</h2>
            <div className="min-h-0 flex-1 overflow-y-auto">
              {chosen.length ? summary : <p className="mt-2 text-house-soft">Select seats on the map. We hold them for five minutes once you continue.</p>}
            </div>
          </div>

          {open && chosen.length > 0 && <div className="max-h-[38dvh] overflow-y-auto px-5 pt-2 lg:hidden">{summary}</div>}
          <div className="flex items-center gap-4 px-5 py-4 lg:block lg:border-t lg:border-house-line lg:py-5">
            {chosen.length > 0 && (
              <button type="button" onClick={() => setOpen(!open)} aria-expanded={open} className="flex min-w-0 items-center gap-2 text-left lg:pointer-events-none lg:mb-4 lg:w-full lg:justify-between" tabIndex={0}>
                <span className="lg:contents"><span className="block text-sm whitespace-nowrap text-house-soft lg:text-base">{plural(chosen.length, 'seat')}</span><span className="tnum block text-xl font-bold lg:text-2xl">{money(total)}</span></span>
                <ChevronUp className={cn('size-4 transition-transform lg:hidden', open && 'rotate-180')} aria-hidden />
              </button>
            )}
            <Button size="lg" className="flex-1 lg:w-full" disabled={!chosen.length || !!existing.data} busy={holding} onClick={() => hold.mutate()}>{chosen.length ? `Hold ${plural(chosen.length, 'seat')}` : 'Select a seat'}</Button>
          </div>
        </aside>
      </div>
    </div>
  );
}

function Legend() {
  const item = 'flex items-center gap-2 whitespace-nowrap';
  return (
    <ul className="flex flex-wrap gap-x-5 gap-y-1 px-4 py-3 text-sm text-house-soft sm:px-6" aria-label="Seat legend">
      <li className={item}><svg viewBox="0 0 16 16" className="size-4" aria-hidden><circle cx="8" cy="8" r="6" fill="#f0b34d" /></svg>Available</li>
      <li className={item}><svg viewBox="0 0 16 16" className="size-4" aria-hidden><circle cx="8" cy="8" r="6.500" fill="#5b2bff" stroke="#fff" strokeWidth="1.500" /><path d="m5.300 8.200 1.900 2 3.500-4" stroke="#fff" fill="none" strokeWidth="1.500" /></svg>Selected</li>
      <li className={item}><svg viewBox="0 0 16 16" className="size-4" aria-hidden><circle cx="8" cy="8" r="6" fill="none" stroke="#7d788d" strokeWidth="1.500" strokeDasharray="2.400 2" /></svg>On hold</li>
      <li className={item}><svg viewBox="0 0 16 16" className="size-4" aria-hidden><circle cx="8" cy="8" r="4.500" fill="#45414f" /></svg>Sold</li>
      <li className={item}><svg viewBox="0 0 16 16" className="size-4" aria-hidden><path d="m4.500 4.500 7 7m0-7-7 7" stroke="#8a8598" strokeWidth="1.600" strokeLinecap="round" /></svg>Not for sale</li>
      <li className={item}><svg viewBox="0 0 16 16" className="size-4" aria-hidden><circle cx="8" cy="8" r="6" fill="#f0b34d" /><circle cx="8" cy="8" r="2.600" fill="#15141b" /></svg>Wheelchair space</li>
    </ul>
  );
}
