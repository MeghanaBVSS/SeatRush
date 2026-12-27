import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, Copy, Plus, Trash2 } from 'lucide-react';
import { useEffect, useRef, useState, type PointerEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { toast } from 'sonner';
import { tierColor } from '@/components/seat-map';
import { InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Field, Input, Select } from '@/components/ui/field';
import { api } from '@/lib/api';
import type { VenuePlan } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { cn, count } from '@/lib/utils';

const BLOCK: VenuePlan = { name: '', shape: 'BLOCK', priceRank: 1, rows: 6, seatsPerRow: 12, x: 500, y: 240, rotation: 0, radius: 420, fromAngle: 50, toAngle: 130, accessible: false };
const START: VenuePlan[] = [
  { ...BLOCK, name: 'Stalls', accessible: true },
  { ...BLOCK, name: 'Left wing', priceRank: 2, x: 215, y: 270, rotation: -20, seatsPerRow: 8 },
  { ...BLOCK, name: 'Right wing', priceRank: 2, x: 785, y: 270, rotation: 20, seatsPerRow: 8 },
  { ...BLOCK, name: 'Balcony', shape: 'ARC', priceRank: 3, rows: 5, radius: 440 },
];
const ZONES = Intl.supportedValuesOf('timeZone');
const RANKS = ['1, best view', '2', '3', '4', '5', '6, furthest'];

export default function VenueBuilder() {
  useTitle('Build a venue');
  const navigate = useNavigate();
  const queries = useQueryClient();
  const [plans, setPlans] = useState(START);
  const [active, setActive] = useState(0);
  const [place, setPlace] = useState({ name: '', city: '', address: '', timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone });
  const [settled, setSettled] = useState(plans);
  useEffect(() => { const t = setTimeout(() => setSettled(plans), 250); return () => clearTimeout(t); }, [plans]);
  const complete = settled.every((p) => p.name.trim());
  const preview = useQuery({ queryKey: ['admin', 'venue-preview', settled], queryFn: () => api.admin.previewVenue(settled), enabled: complete, placeholderData: (old) => old, retry: false, gcTime: 60_000 });
  const [picture, setPicture] = useState(preview.data);
  if (preview.data && !preview.error && preview.data !== picture) setPicture(preview.data);
  const build = useMutation({
    mutationFn: () => api.admin.buildVenue({ ...place, sections: plans }),
    onSuccess: () => { void queries.invalidateQueries({ queryKey: ['admin', 'venues'] }); toast.success(`${place.name} is ready for events`); navigate('/admin/venues'); },
  });
  const plan = plans[active];
  const change = (patch: Partial<VenuePlan>, i = active) => setPlans((all) => all.map((p, j) => (j === i ? { ...p, ...patch } : p)));
  const seats = picture?.sections.reduce((n, s) => n + s.seats.length, 0) ?? 0;
  const problem = !complete ? 'Give every section a name.' : preview.error?.message;

  /** A move that does not fit is refused, and the section goes back to where it was. */
  const moveBlock = async (i: number, dx: number, dy: number) => {
    const p = plans[i];
    const next = { ...p, x: Math.round(Math.min(1000, Math.max(0, p.x + dx))), y: Math.round(Math.min(1000, Math.max(0, p.y + dy))) };
    const all = plans.map((q, j) => (j === i ? next : q));
    try {
      await api.admin.previewVenue(all);
      setPlans(all);
    } catch (e) {
      toast.error((e as Error).message);
    }
  };
  const number = (key: 'rows' | 'seatsPerRow' | 'x' | 'y' | 'rotation' | 'radius' | 'fromAngle' | 'toAngle', label: string, min: number, max: number) => (
    <Field label={label}>{(p) => <Input {...p} type="number" min={min} max={max} required value={plan[key]} onChange={(e) => change({ [key]: Number(e.target.value) })} />}</Field>
  );
  const text = (key: 'name' | 'city' | 'address', label: string, max: number) => <Field label={label}>{(p) => <Input {...p} required maxLength={max} value={place[key]} onChange={(e) => setPlace({ ...place, [key]: e.target.value })} />}</Field>;

  return (
    <form onSubmit={(e) => { e.preventDefault(); build.mutate(); }}>
      <Link to="/admin/venues" className="inline-flex items-center gap-1.5 text-[15px] font-semibold text-soft hover:text-ink"><ArrowLeft className="size-4" aria-hidden />Venues</Link>
      <h1 className="mt-4 text-4xl sm:text-5xl">Build a venue</h1>
      <div className="mt-6 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {text('name', 'Venue name', 80)}{text('city', 'City', 60)}{text('address', 'Address', 160)}
        <Field label="Time zone">{(p) => <Select {...p} value={place.timeZone} onChange={(e) => setPlace({ ...place, timeZone: e.target.value })}>{[...new Set([place.timeZone, ...ZONES])].map((z) => <option key={z}>{z}</option>)}</Select>}</Field>
      </div>

      <div className="mt-8 grid gap-6 lg:grid-cols-[1fr_22rem]">
        <div className="min-w-0">
          <div className="rounded-lg bg-house p-3 text-ivory">
            {picture ? <Plan picture={picture} plans={settled} active={active} stale={!!problem} onPick={setActive} onMove={moveBlock} /> : <Skeleton className="aspect-[4/3]" />}
            <p className="tnum flex justify-between px-2 pt-2 text-sm text-house-soft"><span>Drag a block to move it, or type its position.</span><span role="status">{count(seats)} seats</span></p>
          </div>
          {problem && <div className="mt-3"><InlineError>{problem}</InlineError></div>}
        </div>

        <div>
          <ul className="grid gap-1" aria-label="Sections">
            {plans.map((p, i) => (
              <li key={i}><button type="button" aria-pressed={i === active} onClick={() => setActive(i)} className={cn('flex w-full items-center gap-3 rounded-md px-3 py-2 text-left hover:bg-sand', i === active && 'bg-sand font-semibold')}><span className="size-3.5 rounded-xs border border-ink/20" style={{ background: tierColor(p.priceRank) }} aria-hidden />{p.name || 'New section'}</button></li>
            ))}
          </ul>
          <div className="mt-2 flex gap-2">
            <Button size="sm" variant="outline" disabled={plans.length >= 20} onClick={() => { setPlans([...plans, { ...BLOCK, rows: 2, seatsPerRow: 5, x: 900, y: 600 }]); setActive(plans.length); }}><Plus />Add</Button>
            <Button size="sm" variant="ghost" disabled={plans.length >= 20 || plan.shape === 'ARC'} onClick={() => { setPlans([...plans, { ...plan, name: `${plan.name} mirrored`.slice(0, 40), x: 1000 - plan.x, rotation: -plan.rotation }]); setActive(plans.length); }}><Copy />Mirror</Button>
            <Button size="sm" variant="ghost" disabled={plans.length <= 1} onClick={() => { setPlans(plans.filter((_, i) => i !== active)); setActive(0); }}><Trash2 />Remove</Button>
          </div>
          <fieldset className="mt-5 grid grid-cols-2 gap-4 border-t border-line pt-5"><legend className="sr-only">Selected section</legend>
            <Field label="Section name" className="col-span-2">{(p) => <Input {...p} required maxLength={40} value={plan.name} onChange={(e) => change({ name: e.target.value })} />}</Field>
            <Field label="Shape">{(p) => <Select {...p} value={plan.shape} onChange={(e) => change({ shape: e.target.value as VenuePlan['shape'] })}><option value="BLOCK">Straight block</option><option value="ARC">Curve</option></Select>}</Field>
            <Field label="Price level">{(p) => <Select {...p} value={plan.priceRank} onChange={(e) => change({ priceRank: Number(e.target.value) })}>{RANKS.map((r, i) => <option key={r} value={i + 1}>{r}</option>)}</Select>}</Field>
            {number('rows', 'Rows', 1, 26)}
            {plan.shape === 'BLOCK' ? <>{number('seatsPerRow', 'Seats per row', 1, 60)}{number('x', 'Left to right', 0, 1000)}{number('y', 'Front to back', 0, 1000)}{number('rotation', 'Turned, degrees', -90, 90)}</>
              : <>{number('radius', 'Distance', 100, 900)}{number('fromAngle', 'From angle', 0, 180)}{number('toAngle', 'To angle', 0, 180)}</>}
            <label className="col-span-2 flex items-center gap-3"><input type="checkbox" className="size-4 accent-accent" checked={plan.accessible} onChange={(e) => change({ accessible: e.target.checked })} />Two wheelchair spaces in the last row</label>
          </fieldset>
        </div>
      </div>
      {build.error && <div className="mt-6"><InlineError>{build.error.message}</InlineError></div>}
      <div className="mt-8 flex items-center gap-4"><Button type="submit" size="lg" busy={build.isPending} disabled={!!problem}>Save venue</Button><p className="text-sm text-soft">The seat map cannot be changed once the venue is saved.</p></div>
    </form>
  );
}

function Plan({ picture, plans, active, stale, onPick, onMove }: {
  picture: NonNullable<Awaited<ReturnType<typeof api.admin.previewVenue>>>; plans: VenuePlan[]; active: number; stale: boolean; onPick: (i: number) => void; onMove: (i: number, dx: number, dy: number) => void;
}) {
  const svg = useRef<SVGSVGElement>(null);
  const [drag, setDrag] = useState<{ i: number; x: number; y: number; dx: number; dy: number } | null>(null);
  const at = (e: PointerEvent) => new DOMPoint(e.clientX, e.clientY).matrixTransform(svg.current!.getScreenCTM()!.inverse());
  return (
    <svg ref={svg} viewBox={`0 0 ${picture.width} ${Math.max(600, picture.height)}`} className={cn('w-full transition-opacity', stale && 'opacity-40')} role="img" aria-label="Preview of the seat map">
      <path d={picture.stagePath} fill="#f4f1e8" />
      <text x={picture.stageX} y={picture.stageY} textAnchor="middle" fill="#0b0c0a" fontSize={18} letterSpacing={3}>{picture.stageLabel}</text>
      {picture.sections.map((s, i) => {
        const movable = plans[i]?.shape === 'BLOCK';
        const moved = drag?.i === i ? drag : null;
        return (
          <g key={s.code} transform={moved ? `translate(${moved.dx} ${moved.dy})` : undefined} className={movable ? 'cursor-grab touch-none' : 'cursor-pointer'}
            onPointerDown={(e) => { onPick(i); if (!movable) return; e.currentTarget.setPointerCapture(e.pointerId); const p = at(e); setDrag({ i, x: p.x, y: p.y, dx: 0, dy: 0 }); }}
            onPointerMove={(e) => { if (!moved) return; const p = at(e); setDrag({ ...moved, dx: p.x - moved.x, dy: p.y - moved.y }); }}
            onPointerUp={() => { if (moved && Math.hypot(moved.dx, moved.dy) > 3) onMove(i, moved.dx, moved.dy); setDrag(null); }}
            onPointerCancel={() => setDrag(null)}>
            <path d={s.outline} fill="#141511" stroke={i === active ? '#c6ff3d' : '#2f3229'} strokeWidth={i === active ? 3 : 1.5} />
            {s.seats.map((seat) => <circle key={`${seat.row}${seat.number}`} cx={seat.x} cy={seat.y} r={6} fill={seat.accessible ? 'none' : tierColor(s.priceRank)} stroke={tierColor(s.priceRank)} strokeWidth={seat.accessible ? 2.5 : 0} />)}
          </g>
        );
      })}
    </svg>
  );
}
