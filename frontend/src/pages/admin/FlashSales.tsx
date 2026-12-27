import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { toast } from 'sonner';
import { InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Field, Input, Select } from '@/components/ui/field';
import { api } from '@/lib/api';
import type { Tier } from '@/lib/types';
import { cn, money, plural, stamp } from '@/lib/utils';

const LENGTHS = [[15, '15 minutes'], [60, '1 hour'], [360, '6 hours'], [1440, '1 day'], [4320, '3 days']] as const;
const STATE = { SCHEDULED: 'Scheduled', LIVE: 'Live now', ENDED: 'Ended' };

export function FlashSales({ eventId, startsAt, tiers }: { eventId: string; startsAt: string; tiers: Tier[] }) {
  const queries = useQueryClient();
  const sales = useQuery({ queryKey: ['admin', 'flash-sales', eventId], queryFn: () => api.admin.flashSales(eventId), refetchInterval: 15_000 });
  const [tierId, setTierId] = useState(tiers[0]?.id ?? '');
  const [percentOff, setPercentOff] = useState(20);
  const [start, setStart] = useState('');
  const [minutes, setMinutes] = useState(60);
  const refresh = () => Promise.all(['admin', 'event', 'events'].map((k) => queries.invalidateQueries({ queryKey: [k] })));
  const create = useMutation({
    mutationFn: () => {
      const from = start ? new Date(start) : new Date();
      const until = Math.min(from.getTime() + minutes * 60_000, new Date(startsAt).getTime());
      return api.admin.startFlashSale(eventId, { tierId, percentOff, startsAt: from.toISOString(), endsAt: new Date(until).toISOString() });
    },
    onSuccess: async () => { await refresh(); toast.success(start ? 'Flash sale scheduled' : 'The flash sale is live'); setStart(''); },
  });
  const end = useMutation({ mutationFn: (id: string) => api.admin.endFlashSale(eventId, id), onSuccess: async () => { await refresh(); toast.success('The sale has ended'); }, onError: (e) => toast.error(e.message) });
  const tier = tiers.find((t) => t.id === tierId);

  return (
    <section className="mt-12 max-w-2xl" aria-labelledby="flash-sales">
      <h2 id="flash-sales" className="text-2xl">Flash sales</h2>
      <p className="mt-1 text-soft">A sale starts and ends on its own. Customers see the old price struck through and a countdown.</p>
      <form className="mt-5 grid grid-cols-2 items-end gap-4 sm:grid-cols-[1fr_7rem_14rem_1fr]" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
        <Field label="Price zone">{(p) => <Select {...p} value={tierId} onChange={(e) => setTierId(e.target.value)}>{tiers.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}</Select>}</Field>
        <Field label="Percent off">{(p) => <Input {...p} type="number" min={5} max={80} required value={percentOff || ''} onChange={(e) => setPercentOff(Number(e.target.value))} />}</Field>
        <Field label="Starts">{(p) => <Input {...p} type="datetime-local" value={start} onChange={(e) => setStart(e.target.value)} />}</Field>
        <Field label="Lasts">{(p) => <Select {...p} value={minutes} onChange={(e) => setMinutes(Number(e.target.value))}>{LENGTHS.map(([m, l]) => <option key={m} value={m}>{l}</option>)}</Select>}</Field>
        <p className="col-span-2 self-center text-sm text-soft sm:col-span-3">{tier && percentOff >= 5 && percentOff <= 80 && `${tier.name} goes from ${money(tier.basePriceCents)} to ${money(Math.round((tier.basePriceCents * (100 - percentOff)) / 100))}. `}Leave the start empty to begin now.</p>
        <Button type="submit" className="col-span-2 sm:col-span-1" busy={create.isPending}>{start ? 'Schedule' : 'Start sale'}</Button>
      </form>
      {create.error && <div className="mt-4"><InlineError>{create.error.message}</InlineError></div>}
      {!sales.data ? <Skeleton className="mt-6 h-20" /> : (
        <ul className="mt-6">
          {sales.data.map((s) => (
            <li key={s.id} className="flex flex-wrap items-center gap-x-5 gap-y-1 border-t border-line py-3.5">
              <span className={cn('rounded-sm px-2 py-0.5 text-sm font-semibold', s.state === 'LIVE' ? 'bg-accent text-on-accent' : 'bg-sand text-soft')}>{STATE[s.state]}</span>
              <span className="font-semibold">{s.percentOff}% off {s.tier}</span>
              <span className="text-sm text-soft">{stamp(s.startsAt)} to {stamp(s.endsAt)}, {plural(s.seatsSold, 'seat')} sold</span>
              {s.state !== 'ENDED' && <Button size="sm" variant="outline" className="ml-auto" busy={end.isPending && end.variables === s.id} onClick={() => end.mutate(s.id)}>{s.state === 'LIVE' ? 'End now' : 'Remove'}</Button>}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
