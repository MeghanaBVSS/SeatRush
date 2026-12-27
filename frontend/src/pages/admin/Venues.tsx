import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { PencilRuler, Plus, Trash2 } from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { toast } from 'sonner';
import { ErrorState, InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { Field, Input, Select } from '@/components/ui/field';
import { api } from '@/lib/api';
import type { Venue } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { count } from '@/lib/utils';

const LAYOUTS: Record<string, string> = { THEATRE: 'Theatre, three levels', ARENA: 'Arena with floor seats', COURT: 'Court, seats all round', CINEMA: 'Cinema', CLUB: 'Club, 100 seats', CUSTOM: 'Built here' };

const EMPTY = { name: '', city: '', address: '', timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone, layout: 'THEATRE' };
const ZONES = Intl.supportedValuesOf('timeZone');

export default function Venues() {
  useTitle('Venues');
  const queries = useQueryClient();
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState(EMPTY);
  const [staffing, setStaffing] = useState<Venue | null>(null);
  const { data, error, refetch } = useQuery({ queryKey: ['admin', 'venues'], queryFn: api.admin.venues });
  const create = useMutation({
    mutationFn: () => api.admin.createVenue(form),
    onSuccess: () => { void queries.invalidateQueries({ queryKey: ['admin', 'venues'] }); setOpen(false); setForm(EMPTY); toast.success('Venue added'); },
  });
  const text = (key: 'name' | 'city' | 'address', label: string, max: number) => <Field label={label}>{(p) => <Input {...p} required maxLength={max} value={form[key]} onChange={(e) => setForm({ ...form, [key]: e.target.value })} />}</Field>;
  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-4"><h1 className="text-4xl sm:text-5xl">Venues</h1><div className="flex gap-2"><Button variant="outline" onClick={() => setOpen(true)}><Plus aria-hidden />From a layout</Button><Button asChild><Link to="/admin/venues/new"><PencilRuler />Build a venue</Link></Button></div></div>
      {error ? <div className="mt-8"><ErrorState error={error} retry={() => refetch()} /></div> : !data ? <Skeleton className="mt-8 h-72" /> : (
        <ul className="mt-8 border-b border-line">
          {data.map((v) => <li key={v.id} className="grid gap-x-6 gap-y-1 border-t border-line py-4 sm:grid-cols-[1.500fr_1fr_6rem_auto] sm:items-center"><div><p className="font-semibold">{v.name}</p><p className="text-sm text-soft">{v.address}</p></div><p className="text-soft">{LAYOUTS[v.layout] ?? v.layout}</p><p className="tnum font-semibold">{count(v.seats)} seats</p><Button size="sm" variant="ghost" onClick={() => setStaffing(v)}>Door staff</Button></li>)}
        </ul>
      )}
      <Dialog open={open} onOpenChange={setOpen} title="New venue" description="The layout decides the seat map. It cannot be changed after the venue is added.">
        <form className="grid gap-4" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
          {text('name', 'Name', 80)}{text('city', 'City', 60)}{text('address', 'Address', 160)}
          <Field label="Time zone">{(p) => <Select {...p} value={form.timeZone} onChange={(e) => setForm({ ...form, timeZone: e.target.value })}>{[...new Set([form.timeZone, ...ZONES])].map((z) => <option key={z}>{z}</option>)}</Select>}</Field>
          <Field label="Layout">{(p) => <Select {...p} value={form.layout} onChange={(e) => setForm({ ...form, layout: e.target.value })}>{Object.entries(LAYOUTS).filter(([k]) => k !== 'CUSTOM').map(([k, v]) => <option key={k} value={k}>{v}</option>)}</Select>}</Field>
          {create.error && <InlineError>{create.error.message}</InlineError>}
          <Button type="submit" busy={create.isPending}>Add venue</Button>
        </form>
      </Dialog>
      <Dialog open={!!staffing} onOpenChange={(o) => !o && setStaffing(null)} title="Door staff" description={staffing && `People who can scan tickets at ${staffing.name}. They need a SeatRush account.`}>{staffing && <DoorStaff venueId={staffing.id} />}</Dialog>
    </>
  );
}

function DoorStaff({ venueId }: { venueId: string }) {
  const queries = useQueryClient();
  const key = ['admin', 'staff', venueId];
  const [email, setEmail] = useState('');
  const { data, error } = useQuery({ queryKey: key, queryFn: () => api.admin.staff(venueId) });
  const change = useMutation({
    mutationFn: (remove?: string) => (remove ? api.admin.removeStaff(venueId, remove) : api.admin.addStaff(venueId, email)),
    onSuccess: (_, remove) => { if (!remove) setEmail(''); return queries.invalidateQueries({ queryKey: key }); },
  });
  const problem = change.error ?? error;
  return (
    <div className="grid gap-4">
      {data?.length === 0 && <p className="text-soft">Nobody yet. Administrators can always scan.</p>}
      {!!data?.length && <ul>{data.map((s) => <li key={s.userId} className="flex items-center justify-between gap-3 border-t border-line py-2.5"><span className="min-w-0"><span className="block truncate font-semibold">{s.fullName}</span><span className="block truncate text-sm text-soft">{s.email}</span></span><Button size="icon" variant="ghost" aria-label={`Remove ${s.fullName}`} disabled={change.isPending} onClick={() => change.mutate(s.userId)}><Trash2 /></Button></li>)}</ul>}
      {problem && <InlineError>{problem.message}</InlineError>}
      <form className="flex items-end gap-2" onSubmit={(e) => { e.preventDefault(); change.mutate(undefined); }}>
        <Field label="Email" className="flex-1">{(p) => <Input {...p} type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />}</Field>
        <Button type="submit" busy={change.isPending}>Add</Button>
      </form>
    </div>
  );
}
