import { useQuery } from '@tanstack/react-query';
import { CircleAlert, CircleCheck } from 'lucide-react';
import { Area, AreaChart, Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { ErrorState, Skeleton } from '@/components/states';
import { api } from '@/lib/api';
import type { Overview as Data } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { cn, count, money } from '@/lib/utils';
import { axis, compact, GRID, LIME, minute, Panel, RED, shortDay, Stat, Table, Tip } from './shared';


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
        <h1 className="text-4xl sm:text-5xl">Overview</h1>
        <p className="text-sm text-soft" role="status">{error ? 'Connection lost, showing the last numbers' : `Updated ${new Date(data.at).toLocaleTimeString('en-US')}`}</p>
      </div>

      <section aria-label="Key figures" className="mt-6 grid border-t border-ink lg:grid-cols-[1.600fr_repeat(3,1fr)]">
        <div className="border-b border-line py-5 lg:pr-8">
          <p className="text-sm font-semibold text-soft">Revenue from confirmed bookings</p>
          <p className="tnum mt-1 font-display text-5xl tracking-tight sm:text-6xl">{money(t.revenueCents)}</p>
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
              <CartesianGrid vertical={false} stroke={GRID} />
              <XAxis dataKey="day" tickFormatter={shortDay} minTickGap={36} {...axis} />
              <YAxis tickFormatter={compact} width={54} {...axis} />
              <Tooltip cursor={{ stroke: '#12130f', strokeWidth: 1 }} content={<Tip format={money} names={{ revenueCents: 'Revenue' }} />} />
              <Area dataKey="revenueCents" type="linear" stroke={LIME} strokeWidth={2} fill={LIME} fillOpacity={0.1} isAnimationActive={false} activeDot={{ r: 5, stroke: '#fff', strokeWidth: 2 }} />
            </AreaChart>
          </ResponsiveContainer>
        </Panel>

        <Panel title="Bookings per minute" note="Last 30 minutes" legend={[['Bookings', LIME], ['Failed payments', RED]]} table={<Table head={['Minute', 'Bookings', 'Failed payments']} rows={data.live.map((d) => [minute(d.minute), count(d.bookings), count(d.failures)])} />}>
          <ResponsiveContainer width="100%" height={260}>
            <BarChart data={data.live} margin={{ top: 8, right: 0, left: 0, bottom: 0 }} barCategoryGap={2}>
              <CartesianGrid vertical={false} stroke={GRID} />
              <XAxis dataKey="minute" tickFormatter={minute} minTickGap={50} {...axis} />
              <YAxis allowDecimals={false} width={32} domain={[0, (max: number) => Math.max(4, max)]} {...axis} />
              <Tooltip cursor={{ fill: GRID }} content={<Tip format={count} names={{ bookings: 'Bookings', failures: 'Failed payments' }} />} />
              <Bar dataKey="bookings" stackId="a" fill={LIME} stroke="#fff" strokeWidth={1} isAnimationActive={false} />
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
                  <span className="bg-accent" style={{ width: `${(o.sold / o.total) * 100}%` }} /><span className="bg-accent/40" style={{ width: `${(o.held / o.total) * 100}%` }} />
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

function Health({ totals: t }: { totals: Data['totals'] }) {
  const rows: [string, number, boolean][] = [
    ['Failed payments, 24 hours', t.paymentFailures24h, false], ['Refunds in progress', t.pendingRefunds, false],
    ['Refunds needing attention', t.failedRefunds, t.failedRefunds > 0], ['Events waiting to publish', t.outboxBacklog, t.outboxBacklog > 100], ['Dead letters', t.deadLetters, t.deadLetters > 0],
  ];
  const trouble = rows.some(([, , bad]) => bad);
  return (
    <section className="rounded-lg border border-line bg-surface p-5 sm:p-6" aria-label="System health">
      <h2 className="flex items-center gap-2 text-lg">{trouble ? <CircleAlert className="size-5 text-bad" aria-hidden /> : <CircleCheck className="size-5 text-good" aria-hidden />}{trouble ? 'Needs attention' : 'Running normally'}</h2>
      <dl className="mt-3">{rows.map(([k, v, bad]) => <div key={k} className="flex justify-between border-t border-line py-2 text-[15px]"><dt className="text-soft">{k}</dt><dd className={cn('tnum font-semibold', bad && 'text-bad')}>{count(v)}</dd></div>)}</dl>
    </section>
  );
}
