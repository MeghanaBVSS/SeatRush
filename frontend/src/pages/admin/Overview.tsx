import { useQuery } from '@tanstack/react-query';
import { CircleAlert, CircleCheck } from 'lucide-react';
import type { ReactNode } from 'react';
import { Area, AreaChart, Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { ErrorState, Skeleton } from '@/components/states';
import { api } from '@/lib/api';
import type { Overview as Data } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { cn, count, money } from '@/lib/utils';

const VIOLET = '#5b2bff';
const RED = '#d1495b';
const axis = { tick: { fill: '#5d5a66', fontSize: 12 }, tickLine: false, axisLine: false } as const;
const shortDay = (iso: string) => new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric', timeZone: 'UTC' }).format(new Date(iso));
const minute = (iso: string) => new Intl.DateTimeFormat('en-US', { hour: 'numeric', minute: '2-digit' }).format(new Date(iso));
const compact = (cents: number) => new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', notation: 'compact', maximumFractionDigits: 1 }).format(cents / 100);

export default function Overview() {
  useTitle('Admin overview');
  const { data, error, refetch } = useQuery({ queryKey: ['admin', 'overview'], queryFn: api.admin.overview, refetchInterval: 3_000 });
  if (error && !data) return <ErrorState error={error} retry={() => refetch()} />;
  if (!data) return <div className="grid gap-4 sm:grid-cols-4">{Array.from({ length: 8 }, (_, i) => <Skeleton key={i} className="h-28" />)}</div>;
  const t = data.totals;
  const occupancy = t.seatsTotal ? t.seatsSold / t.seatsTotal : 0;

  return (
    <>
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h1 className="text-3xl font-extrabold sm:text-4xl">Overview</h1>
        <p className="text-sm text-soft" role="status">{error ? 'Connection lost, showing the last numbers' : `Updated ${new Date(data.at).toLocaleTimeString('en-US')}`}</p>
      </div>

      <section aria-label="Key figures" className="mt-6 grid border-t border-ink lg:grid-cols-[1.600fr_repeat(3,1fr)]">
        <div className="border-b border-line py-5 lg:pr-8">
          <p className="text-sm font-semibold text-soft">Revenue from confirmed bookings</p>
          <p className="tnum mt-1 font-display text-5xl font-extrabold tracking-tight sm:text-6xl">{money(t.revenueCents)}</p>
          <p className="mt-2 text-sm text-soft">{money(t.refundedCents)} refunded</p>
        </div>
        <Stat label="Confirmed bookings" value={count(t.confirmedBookings)} note={`${count(t.cancelledBookings)} cancelled`} />
        <Stat label="Occupancy" value={`${(occupancy * 100).toFixed(1)}%`} note={`${count(t.seatsSold)} of ${count(t.seatsTotal)} seats`} />
        <Stat label="Active holds" value={count(t.activeHolds)} note={`${count(t.heldSeats)} seats being paid for`} />
      </section>

      <div className="mt-8 grid gap-5 lg:grid-cols-[1.600fr_1fr]">
        <Panel title="Revenue per day" note="Last 14 days, by booking date (UTC)" table={<Table head={['Day', 'Revenue', 'Bookings', 'Cancellations']} rows={data.daily.map((d) => [shortDay(d.day), money(d.revenueCents), count(d.bookings), count(d.cancellations)])} />}>
          <ResponsiveContainer width="100%" height={260}>
            <AreaChart data={data.daily} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
              <CartesianGrid vertical={false} stroke="#edebe3" />
              <XAxis dataKey="day" tickFormatter={shortDay} minTickGap={36} {...axis} />
              <YAxis tickFormatter={compact} width={54} {...axis} />
              <Tooltip cursor={{ stroke: '#17161c', strokeWidth: 1 }} content={<Tip format={money} names={{ revenueCents: 'Revenue' }} />} />
              <Area dataKey="revenueCents" type="linear" stroke={VIOLET} strokeWidth={2} fill={VIOLET} fillOpacity={0.1} isAnimationActive={false} activeDot={{ r: 5, stroke: '#fff', strokeWidth: 2 }} />
            </AreaChart>
          </ResponsiveContainer>
        </Panel>

        <Panel title="Bookings per minute" note="Last 30 minutes" legend={[['Bookings', VIOLET], ['Failed payments', RED]]} table={<Table head={['Minute', 'Bookings', 'Failed payments']} rows={data.live.map((d) => [minute(d.minute), count(d.bookings), count(d.failures)])} />}>
          <ResponsiveContainer width="100%" height={260}>
            <BarChart data={data.live} margin={{ top: 8, right: 0, left: 0, bottom: 0 }} barCategoryGap={2}>
              <CartesianGrid vertical={false} stroke="#edebe3" />
              <XAxis dataKey="minute" tickFormatter={minute} minTickGap={50} {...axis} />
              <YAxis allowDecimals={false} width={32} domain={[0, (max: number) => Math.max(4, max)]} {...axis} />
              <Tooltip cursor={{ fill: '#edebe3' }} content={<Tip format={count} names={{ bookings: 'Bookings', failures: 'Failed payments' }} />} />
              <Bar dataKey="bookings" stackId="a" fill={VIOLET} stroke="#fff" strokeWidth={1} isAnimationActive={false} />
              <Bar dataKey="failures" stackId="a" fill={RED} stroke="#fff" strokeWidth={1} isAnimationActive={false} />
            </BarChart>
          </ResponsiveContainer>
        </Panel>
      </div>

      <div className="mt-5 grid gap-5 lg:grid-cols-[1.600fr_1fr]">
        <Panel title="How full each event is" note="Sold and held seats, fullest first">
          <ul className="grid gap-3.5">
            {data.occupancy.map((o) => (
              <li key={o.eventId} className="grid grid-cols-[1fr_auto] items-baseline gap-x-4 gap-y-1.5 sm:grid-cols-[14rem_1fr_9rem]">
                <span className="truncate text-[15px] font-medium" title={o.title}>{o.title}</span>
                <span className="col-span-2 row-start-2 flex h-2.5 gap-0.5 self-center overflow-hidden rounded-sm bg-sand sm:col-span-1 sm:row-start-auto" aria-hidden>
                  <span className="bg-violet" style={{ width: `${(o.sold / o.total) * 100}%` }} /><span className="bg-violet/40" style={{ width: `${(o.held / o.total) * 100}%` }} />
                </span>
                <span className="tnum text-right text-sm text-soft"><strong className="text-ink">{Math.round((o.sold / o.total) * 100)}%</strong> {count(o.sold)}/{count(o.total)}{o.held > 0 && `, ${o.held} held`}</span>
              </li>
            ))}
          </ul>
        </Panel>

        <div className="grid content-start gap-5">
          <Panel title="Waiting rooms" note="Live from Redis">
            {data.queues.length === 0 ? <p className="text-soft">No event uses a waiting room right now.</p> : (
              <ul className="divide-y divide-line">
                {data.queues.map((q) => (
                  <li key={q.eventId} className="py-3 first:pt-0 last:pb-0">
                    <p className="truncate font-medium">{q.title}</p>
                    <p className="tnum mt-1 flex flex-wrap gap-x-4 text-sm text-soft"><span><strong className="text-ink">{count(q.waiting)}</strong> in line</span><span><strong className="text-ink">{count(q.active)}</strong> of {count(q.maxActive)} inside</span><span>{count(q.admittedTotal)} admitted</span></p>
                  </li>
                ))}
              </ul>
            )}
          </Panel>
          <Health totals={t} />
        </div>
      </div>
    </>
  );
}

function Stat({ label, value, note }: { label: string; value: string; note: string }) {
  return (
    <div className="border-b border-line py-5 lg:border-l lg:pl-6">
      <p className="text-sm font-semibold text-soft">{label}</p>
      <p className="tnum mt-1 font-display text-3xl font-bold">{value}</p>
      <p className="mt-1 text-sm text-soft">{note}</p>
    </div>
  );
}

function Panel({ title, note, legend, table, children }: { title: string; note: string; legend?: [string, string][]; table?: ReactNode; children: ReactNode }) {
  return (
    <section className="min-w-0 rounded-lg border border-line bg-surface p-5 sm:p-6" aria-label={title}>
      <div className="mb-5 flex flex-wrap items-start justify-between gap-x-6 gap-y-2">
        <div><h2 className="text-lg leading-tight font-bold">{title}</h2><p className="text-sm text-soft">{note}</p></div>
        {legend && <ul className="flex gap-4 text-sm">{legend.map(([name, color]) => <li key={name} className="flex items-center gap-1.5"><span className="size-2.5 rounded-xs" style={{ background: color }} aria-hidden />{name}</li>)}</ul>}
      </div>
      {children}
      {table && <details className="mt-3 text-sm"><summary className="cursor-pointer font-semibold text-soft hover:text-ink">Show as table</summary><div className="mt-3 max-h-64 overflow-auto">{table}</div></details>}
    </section>
  );
}

function Table({ head, rows }: { head: string[]; rows: string[][] }) {
  return (
    <table className="tnum w-full text-left">
      <thead><tr>{head.map((h, i) => <th key={h} className={cn('sticky top-0 bg-surface py-1.5 font-semibold', i && 'text-right')}>{h}</th>)}</tr></thead>
      <tbody>{rows.map((r) => <tr key={r[0]} className="border-t border-line">{r.map((c, i) => <td key={i} className={cn('py-1.5', i && 'text-right')}>{c}</td>)}</tr>)}</tbody>
    </table>
  );
}

interface TipProps { active?: boolean; label?: string; payload?: { dataKey: string; value: number; color: string }[] }
function Tip({ active, payload, label, ...own }: TipProps & { format: (v: number) => string; names: Record<string, string> }) {
  if (!active || !payload?.length) return null;
  const raw = String(label);
  return (
    <div className="rounded-md bg-ink px-3 py-2 text-sm text-white shadow-lg">
      <p className="text-white/70">{raw.length === 10 ? shortDay(raw) : minute(raw)}</p>
      {payload.map((p) => <p key={p.dataKey} className="tnum mt-0.5 flex items-center gap-2"><span className="size-2 rounded-xs" style={{ background: p.color }} aria-hidden /><strong>{own.format(p.value)}</strong>{own.names[p.dataKey]}</p>)}
    </div>
  );
}

function Health({ totals: t }: { totals: Data['totals'] }) {
  const rows: [string, number, boolean][] = [
    ['Failed payments, 24 hours', t.paymentFailures24h, false], ['Refunds in progress', t.pendingRefunds, false],
    ['Refunds needing attention', t.failedRefunds, t.failedRefunds > 0], ['Events waiting to publish', t.outboxBacklog, t.outboxBacklog > 100], ['Dead letters', t.deadLetters, t.deadLetters > 0],
  ];
  const trouble = rows.some(([, , bad]) => bad);
  return (
    <section className="rounded-lg border border-line bg-surface p-5 sm:p-6" aria-label="System health">
      <h2 className="flex items-center gap-2 text-lg font-bold">{trouble ? <CircleAlert className="size-5 text-bad" aria-hidden /> : <CircleCheck className="size-5 text-good" aria-hidden />}{trouble ? 'Needs attention' : 'Running normally'}</h2>
      <dl className="mt-3">{rows.map(([k, v, bad]) => <div key={k} className="flex justify-between border-t border-line py-2 text-[15px]"><dt className="text-soft">{k}</dt><dd className={cn('tnum font-semibold', bad && 'text-bad')}>{count(v)}</dd></div>)}</dl>
    </section>
  );
}
