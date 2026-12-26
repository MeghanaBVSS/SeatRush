import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus } from 'lucide-react';
import { useState } from 'react';
import { toast } from 'sonner';
import { ErrorState, InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Dialog } from '@/components/ui/dialog';
import { Field, Input, Select } from '@/components/ui/field';
import { api } from '@/lib/api';
import { useTitle } from '@/lib/useTitle';
import { count } from '@/lib/utils';

const LAYOUTS: Record<string, string> = { THEATRE: 'Theatre, three levels', ARENA: 'Arena with floor seats', COURT: 'Court, seats all round', CINEMA: 'Cinema', CLUB: 'Club, 100 seats' };

const EMPTY = { name: '', city: '', address: '', timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone, layout: 'THEATRE' };
const ZONES = Intl.supportedValuesOf('timeZone');

export default function Venues() {
  useTitle('Venues');
  const queries = useQueryClient();
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState(EMPTY);
  const { data, error, refetch } = useQuery({ queryKey: ['admin', 'venues'], queryFn: api.admin.venues });
  const create = useMutation({
    mutationFn: () => api.admin.createVenue(form),
    onSuccess: () => { void queries.invalidateQueries({ queryKey: ['admin', 'venues'] }); setOpen(false); setForm(EMPTY); toast.success('Venue added'); },
  });
  const text = (key: 'name' | 'city' | 'address', label: string, max: number) => <Field label={label}>{(p) => <Input {...p} required maxLength={max} value={form[key]} onChange={(e) => setForm({ ...form, [key]: e.target.value })} />}</Field>;
  return (
    <>
      <div className="flex items-center justify-between gap-4"><h1 className="text-3xl font-extrabold sm:text-4xl">Venues</h1><Button onClick={() => setOpen(true)}><Plus aria-hidden />New venue</Button></div>
      {error ? <div className="mt-8"><ErrorState error={error} retry={() => refetch()} /></div> : !data ? <Skeleton className="mt-8 h-72" /> : (
        <ul className="mt-8 border-b border-line">
          {data.map((v) => <li key={v.id} className="grid gap-x-6 gap-y-1 border-t border-line py-4 sm:grid-cols-[1.500fr_1.500fr_auto] sm:items-center"><div><p className="font-semibold">{v.name}</p><p className="text-sm text-soft">{v.address}</p></div><p className="text-soft">{LAYOUTS[v.layout] ?? v.layout}</p><p className="tnum font-semibold">{count(v.seats)} seats</p></li>)}
        </ul>
      )}
      <Dialog open={open} onOpenChange={setOpen} title="New venue" description="The layout decides the seat map. It cannot be changed after the venue is added.">
        <form className="grid gap-4" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
          {text('name', 'Name', 80)}{text('city', 'City', 60)}{text('address', 'Address', 160)}
          <Field label="Time zone">{(p) => <Select {...p} value={form.timeZone} onChange={(e) => setForm({ ...form, timeZone: e.target.value })}>{[...new Set([form.timeZone, ...ZONES])].map((z) => <option key={z}>{z}</option>)}</Select>}</Field>
          <Field label="Layout">{(p) => <Select {...p} value={form.layout} onChange={(e) => setForm({ ...form, layout: e.target.value })}>{Object.entries(LAYOUTS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</Select>}</Field>
          {create.error && <InlineError>{create.error.message}</InlineError>}
          <Button type="submit" busy={create.isPending}>Add venue</Button>
        </form>
      </Dialog>
    </>
  );
}
