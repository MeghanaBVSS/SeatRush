import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, ExternalLink } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { toast } from 'sonner';
import { CATEGORY, EventImage } from '@/components/event';
import { EventStatusBadge } from '@/components/event-status';
import { SeatMap } from '@/components/seat-map';
import { ErrorState, InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { Field, Input, inputClass, Select } from '@/components/ui/field';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { api } from '@/lib/api';
import credits from '@/lib/credits.json';
import { EventInsight } from './Insight';
import { FlashSales } from './FlashSales';
import type { AdminEvent, Category, EventInput, Seat, Tier } from '@/lib/types';
import { useSeatStates } from '@/lib/useSeatStates';
import { useTitle } from '@/lib/useTitle';
import { cn, count, money, plural } from '@/lib/utils';

const local = (iso: string) => {
  const d = new Date(iso);
  return new Date(d.getTime() - d.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
};
const inDays = (days: number, hour: number) => {
  const d = new Date();
  d.setDate(d.getDate() + days);
  d.setHours(hour, 0, 0, 0);
  return d.toISOString();
};
const BLANK: EventInput = {
  title: '', tagline: '', description: '', category: 'CONCERT', startsAt: inDays(30, 20), doorsAt: inDays(30, 19), durationMinutes: 120, ageLimit: 'All ages',
  imageKey: 'blue-stage', featured: false, waitingRoom: false, admissionRatePerMin: 600, maxActiveSessions: 200, maxSeatsPerOrder: 6,
};

export default function EventEditor() {
  const { id } = useParams();
  const event = useQuery({ queryKey: ['admin', 'event', id], queryFn: () => api.admin.event(id!), enabled: !!id });
  useTitle(id ? event.data?.event.title : 'New event');
  const back = <Link to="/admin/events" className="inline-flex items-center gap-1.5 text-[15px] font-semibold text-soft hover:text-ink"><ArrowLeft className="size-4" aria-hidden />Events</Link>;
  if (!id) return <>{back}<h1 className="mt-4 mb-8 text-4xl sm:text-5xl">New event</h1><Create /></>;
  if (event.error) return <ErrorState error={event.error} retry={() => event.refetch()} />;
  if (!event.data) return <Skeleton className="h-96" />;
  const { event: e, tiers } = event.data;
  return (
    <>
      {back}
      <div className="mt-4 flex flex-wrap items-center justify-between gap-4">
        <div><h1 className="text-4xl sm:text-5xl">{e.title}</h1><div className="mt-2 flex items-center gap-3"><EventStatusBadge status={e.status} startsAt={e.startsAt} />{e.status !== 'DRAFT' && <Link to={`/events/${e.slug}`} className="inline-flex items-center gap-1 text-sm font-semibold text-accent-text hover:underline">Public page<ExternalLink className="size-3.5" aria-hidden /></Link>}</div></div>
        <StatusActions event={e} />
      </div>
      <Tabs defaultValue="details" className="mt-6">
        <TabsList><TabsTrigger value="details">Details</TabsTrigger><TabsTrigger value="prices">Prices</TabsTrigger><TabsTrigger value="seats">Seats and zones</TabsTrigger><TabsTrigger value="insight">Insight</TabsTrigger></TabsList>
        <TabsContent value="details" className="pt-8"><Edit event={e} /></TabsContent>
        <TabsContent value="prices" className="pt-8"><Prices eventId={e.id} tiers={tiers} /><FlashSales eventId={e.id} startsAt={e.startsAt} tiers={tiers} /></TabsContent>
        <TabsContent value="seats" className="pt-8"><Seats eventId={e.id} tiers={tiers} /></TabsContent>
        <TabsContent value="insight" className="pt-8"><EventInsight eventId={e.id} /></TabsContent>
      </Tabs>
    </>
  );
}

function useRefresh() {
  const queries = useQueryClient();
  return () => Promise.all([queries.invalidateQueries({ queryKey: ['admin'] }), queries.invalidateQueries({ queryKey: ['event'] }), queries.invalidateQueries({ queryKey: ['events'] })]);
}

function StatusActions({ event }: { event: AdminEvent['event'] }) {
  const refresh = useRefresh();
  const [asking, setAsking] = useState(false);
  const change = useMutation({
    mutationFn: (status: string) => api.admin.status(event.id, status),
    onSuccess: async (_, status) => { setAsking(false); await refresh(); toast.success({ ON_SALE: 'The event is on sale', PAUSED: 'Sales are paused', CANCELLED: 'Event cancelled, refunds started' }[status]); },
    onError: (e) => toast.error(e.message),
  });
  if (event.status === 'CANCELLED') return null;
  return (
    <div className="flex gap-2">
      <Button variant="danger" onClick={() => setAsking(true)}>Cancel event</Button>
      {event.status === 'ON_SALE' ? <Button variant="outline" busy={change.isPending} onClick={() => change.mutate('PAUSED')}>Pause sales</Button> : <Button busy={change.isPending} onClick={() => change.mutate('ON_SALE')}>{event.status === 'DRAFT' ? 'Put on sale' : 'Resume sales'}</Button>}
      <Dialog open={asking} onOpenChange={setAsking} title="Cancel this event?" description="Sales stop for good and every booking is refunded in full. This cannot be undone.">
        <div className="flex justify-end gap-2"><Button variant="ghost" onClick={() => setAsking(false)}>Keep event</Button><Button variant="danger" busy={change.isPending} onClick={() => change.mutate('CANCELLED')}>Cancel and refund all</Button></div>
      </Dialog>
    </div>
  );
}

function Edit({ event }: { event: AdminEvent['event'] }) {
  const refresh = useRefresh();
  const [form, setForm] = useState<EventInput>(event);
  const save = useMutation({ mutationFn: () => api.admin.updateEvent(event.id, form), onSuccess: async () => { await refresh(); toast.success('Changes saved'); } });
  return (
    <form onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
      <EventFields form={form} setForm={setForm} />
      {save.error && <div className="mt-6"><InlineError>{save.error.message}</InlineError></div>}
      <Button type="submit" className="mt-8" busy={save.isPending} disabled={event.status === 'CANCELLED'}>Save changes</Button>
    </form>
  );
}

function Create() {
  const navigate = useNavigate();
  const refresh = useRefresh();
  const venues = useQuery({ queryKey: ['admin', 'venues'], queryFn: api.admin.venues });
  const [form, setForm] = useState(BLANK);
  const [venueId, setVenueId] = useState('');
  const [tiers, setTiers] = useState([{ name: 'Premium', dollars: '120' }, { name: 'Standard', dollars: '80' }, { name: 'Value', dollars: '45' }]);
  const create = useMutation({
    mutationFn: () => api.admin.createEvent({ venueId, event: form, tiers: tiers.map((t) => ({ name: t.name, priceCents: Math.round(Number(t.dollars) * 100) })) }),
    onSuccess: async ({ id }) => { await refresh(); toast.success('Saved as a draft'); navigate(`/admin/events/${id}`); },
  });
  return (
    <form onSubmit={(e: FormEvent) => { e.preventDefault(); create.mutate(); }}>
      <Field label="Venue" className="mb-6 max-w-xl" hint="The seat map comes from the venue and cannot be changed later.">
        {(p) => <Select {...p} required value={venueId} onChange={(e) => setVenueId(e.target.value)}><option value="">Choose a venue</option>{venues.data?.map((v) => <option key={v.id} value={v.id}>{v.name}, {v.city} ({count(v.seats)} seats)</option>)}</Select>}
      </Field>
      <EventFields form={form} setForm={setForm} />
      <fieldset className="mt-10 max-w-xl"><legend className="font-display text-xl">Prices</legend><p className="text-sm text-soft">From the best seats to the furthest. You can change these later.</p>
        <div className="mt-4 grid gap-3">
          {tiers.map((t, i) => {
            const set = (patch: Partial<typeof t>) => setTiers(tiers.map((x, j) => (j === i ? { ...x, ...patch } : x)));
            return <div key={i} className="grid grid-cols-[1fr_9rem] gap-3"><Input aria-label={`Tier ${i + 1} name`} required maxLength={40} value={t.name} onChange={(e) => set({ name: e.target.value })} /><Input aria-label={`Tier ${i + 1} price in dollars`} type="number" min="0.5" max="50000" step="0.01" required value={t.dollars} onChange={(e) => set({ dollars: e.target.value })} /></div>;
          })}
        </div>
        <div className="mt-3 flex gap-2"><Button size="sm" variant="outline" disabled={tiers.length >= 6} onClick={() => setTiers([...tiers, { name: '', dollars: '' }])}>Add a tier</Button><Button size="sm" variant="ghost" disabled={tiers.length <= 1} onClick={() => setTiers(tiers.slice(0, -1))}>Remove last</Button></div>
      </fieldset>
      {create.error && <div className="mt-6"><InlineError>{create.error.message}</InlineError></div>}
      <Button type="submit" size="lg" className="mt-8" busy={create.isPending}>Save draft</Button>
    </form>
  );
}

function EventFields({ form, setForm }: { form: EventInput; setForm: (f: EventInput) => void }) {
  const set = <K extends keyof EventInput>(key: K, value: EventInput[K]) => setForm({ ...form, [key]: value });
  const number = (key: 'durationMinutes' | 'admissionRatePerMin' | 'maxActiveSessions' | 'maxSeatsPerOrder', label: string, min: number, max: number) => (
    <Field label={label}>{(p) => <Input {...p} type="number" required min={min} max={max} value={form[key] || ''} onChange={(e) => set(key, Number(e.target.value))} />}</Field>
  );
  const date = (key: 'startsAt' | 'doorsAt', label: string) => (
    <Field label={label} hint="In your time zone">{(p) => <Input {...p} type="datetime-local" required value={local(form[key])} onChange={(e) => e.target.value && set(key, new Date(e.target.value).toISOString())} />}</Field>
  );
  const check = (key: 'featured' | 'waitingRoom', label: string, hint: string) => (
    <label className="flex items-start gap-3"><input type="checkbox" checked={form[key]} onChange={(e) => set(key, e.target.checked)} className="mt-1 size-4 accent-accent" /><span><span className="block font-semibold">{label}</span><span className="block text-sm text-soft">{hint}</span></span></label>
  );
  return (
    <div className="grid gap-8 lg:grid-cols-[1.600fr_1fr] lg:gap-14">
      <div className="grid content-start gap-5 sm:grid-cols-2">
        <Field label="Title" className="sm:col-span-2">{(p) => <Input {...p} required maxLength={120} value={form.title} onChange={(e) => set('title', e.target.value)} />}</Field>
        <Field label="Tagline" className="sm:col-span-2">{(p) => <Input {...p} required maxLength={160} value={form.tagline} onChange={(e) => set('tagline', e.target.value)} />}</Field>
        <Field label="Description" className="sm:col-span-2">{(p) => <textarea {...p} required maxLength={4000} rows={5} className={cn(inputClass, 'h-auto py-3')} value={form.description} onChange={(e) => set('description', e.target.value)} />}</Field>
        {date('doorsAt', 'Doors open')}{date('startsAt', 'Starts')}
        {number('durationMinutes', 'Length in minutes', 10, 1440)}
        <Field label="Ages">{(p) => <Input {...p} required maxLength={40} value={form.ageLimit} onChange={(e) => set('ageLimit', e.target.value)} />}</Field>
        <Field label="Category">{(p) => <Select {...p} value={form.category} onChange={(e) => set('category', e.target.value as Category)}>{Object.entries(CATEGORY).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</Select>}</Field>
        {number('maxSeatsPerOrder', 'Seats per order', 1, 10)}
      </div>
      <div className="grid content-start gap-5">
        <EventImage image={form.imageKey} className="aspect-[16/10] w-full rounded-md" />
        <Field label="Image">{(p) => <Select {...p} value={form.imageKey} onChange={(e) => set('imageKey', e.target.value)}>{credits.map((c) => <option key={c.image} value={c.image}>{c.image.replaceAll('-', ' ')}</option>)}</Select>}</Field>
        {check('featured', 'Featured', 'Show on the home page')}
        {check('waitingRoom', 'Waiting room', 'Customers line up before they can choose seats')}
        {form.waitingRoom && <div className="grid grid-cols-2 gap-4">{number('admissionRatePerMin', 'Admitted per minute', 1, 60000)}{number('maxActiveSessions', 'Inside at once', 1, 20000)}</div>}
      </div>
    </div>
  );
}

function Prices({ eventId, tiers }: { eventId: string; tiers: Tier[] }) {
  return <div className="max-w-2xl"><p className="mb-5 text-soft">New prices apply to new holds. Existing holds and bookings keep the price they were quoted.</p>{tiers.map((t) => <PriceRow key={t.id} eventId={eventId} tier={t} />)}<AddZone eventId={eventId} full={tiers.length >= 6} /></div>;
}

function AddZone({ eventId, full }: { eventId: string; full: boolean }) {
  const refresh = useRefresh();
  const [name, setName] = useState('');
  const [dollars, setDollars] = useState('');
  const add = useMutation({
    mutationFn: () => api.admin.addTier(eventId, { name, priceCents: Math.round(Number(dollars) * 100) }),
    onSuccess: async () => { await refresh(); toast.success(`${name} added. Move seats into it on the Seats and zones tab.`); setName(''); setDollars(''); },
    onError: (e) => toast.error(e.message),
  });
  if (full) return <p className="border-t border-line py-4 text-sm text-soft">An event can have up to six price zones.</p>;
  return (
    <form className="grid grid-cols-[1fr_7rem_auto] items-center gap-3 border-t border-line py-4" onSubmit={(e) => { e.preventDefault(); add.mutate(); }}>
      <Input aria-label="New zone name" placeholder="New price zone" required maxLength={40} value={name} onChange={(e) => setName(e.target.value)} />
      <Input aria-label="New zone price in dollars" placeholder="Price" type="number" min="0.5" max="50000" step="0.01" required value={dollars} onChange={(e) => setDollars(e.target.value)} />
      <Button type="submit" variant="outline" busy={add.isPending}>Add</Button>
    </form>
  );
}

function PriceRow({ eventId, tier }: { eventId: string; tier: Tier }) {
  const refresh = useRefresh();
  const [name, setName] = useState(tier.name);
  const [dollars, setDollars] = useState(String(tier.basePriceCents / 100));
  const cents = Math.round(Number(dollars) * 100);
  const save = useMutation({ mutationFn: () => api.admin.reprice(eventId, tier.id, { name, priceCents: cents }), onSuccess: async () => { await refresh(); toast.success(`${name} is now ${money(cents)}`); }, onError: (e) => toast.error(e.message) });
  return (
    <form className="grid grid-cols-[1fr_7rem_auto] items-center gap-3 border-t border-line py-4" onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
      <Input aria-label="Tier name" required maxLength={40} value={name} onChange={(e) => setName(e.target.value)} />
      <Input aria-label="Price in dollars" type="number" min="0.5" max="50000" step="0.01" required value={dollars} onChange={(e) => setDollars(e.target.value)} />
      <Button type="submit" variant="outline" busy={save.isPending} disabled={name === tier.name && cents === tier.basePriceCents}>Save</Button>
    </form>
  );
}

function Seats({ eventId, tiers }: { eventId: string; tiers: Tier[] }) {
  const refresh = useRefresh();
  const map = useQuery({ queryKey: ['admin', 'seat-map', eventId], queryFn: () => api.admin.seatMap(eventId) });
  const { states } = useSeatStates(eventId);
  const [selected, setSelected] = useState<ReadonlySet<number>>(new Set());
  const block = useMutation({
    mutationFn: (blocked: boolean) => api.admin.block(eventId, [...selected], blocked),
    onSuccess: async ({ changed }, blocked) => { setSelected(new Set()); await refresh(); toast.success(`${plural(changed, 'seat')} ${blocked ? 'taken off sale' : 'back on sale'}`); },
    onError: (e) => toast.error(e.message),
  });
  const move = useMutation({
    mutationFn: (tier: Tier) => api.admin.moveSeats(eventId, tier.id, [...selected]),
    onSuccess: async ({ changed }, tier) => { setSelected(new Set()); await refresh(); toast.success(`${plural(changed, 'seat')} moved to ${tier.name}, ${money(tier.priceCents)}`); },
    onError: (e) => toast.error(e.message),
  });
  const pickSection = (code: string) => setSelected((c) => {
    const n = new Set(c);
    map.data?.seats.forEach((s) => { const state = states.get(s.id) ?? 'available'; if (s.s === code && (state === 'available' || state === 'blocked')) n.add(s.id); });
    return n;
  });
  const toggle = (s: Seat) => setSelected((c) => { const n = new Set(c); if (!n.delete(s.id)) n.add(s.id); return n; });
  if (map.error) return <ErrorState error={map.error} retry={() => map.refetch()} />;
  if (!map.data) return <Skeleton className="h-[560px]" />;
  const chosen = [...selected];
  const off = chosen.filter((id) => states.get(id) === 'blocked').length;
  return (
    <>
      <div className="mb-4 flex min-h-11 flex-wrap items-center gap-3">
        <p className="mr-auto text-soft">{selected.size ? `${plural(selected.size, 'seat')} selected` : 'Select seats to change their price zone or take them off sale. Sold and held seats cannot be changed.'}</p>
        <Select aria-label="Select a whole section" className="w-auto" value="" onChange={(e) => pickSection(e.target.value)}><option value="">Select a section</option>{map.data.sections.map((s) => <option key={s.code} value={s.code}>{s.name}</option>)}</Select>
        {selected.size > 0 && <Button variant="ghost" onClick={() => setSelected(new Set())}>Clear</Button>}
        <Select aria-label="Move selected seats to a price zone" className="w-auto" value="" disabled={!selected.size || move.isPending} onChange={(e) => { const tier = tiers.find((t) => t.id === e.target.value); if (tier) move.mutate(tier); }}><option value="">Move to zone</option>{tiers.map((t) => <option key={t.id} value={t.id}>{t.name}, {money(t.priceCents)}</option>)}</Select>
        <Button variant="outline" disabled={selected.size === off} busy={block.isPending} onClick={() => block.mutate(true)}>Take off sale</Button>
        <Button variant="outline" disabled={!off} busy={block.isPending} onClick={() => block.mutate(false)}>Put back on sale</Button>
      </div>
      <SeatMap map={map.data} states={states} selected={selected} onToggle={toggle} selectable={(s) => s === 'available' || s === 'blocked'} className="h-[70dvh] rounded-lg bg-house" />
    </>
  );
}
