import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { ErrorState, Skeleton } from '@/components/states';
import { api } from '@/lib/api';
import type { Insight, SeatMap } from '@/lib/types';
import { count, money } from '@/lib/utils';
import { axis, compact, GRID, LIME, Panel, shortDay, Stat, Table, Tip } from './shared';

/** One hue, light to dark, so more sold always reads as darker. */
const HEAT = ['#f0f5dc', '#d3e39f', '#a9c45a', '#7b9a28', '#4c680d'];
const heat = (share: number) => Math.min(HEAT.length - 1, Math.floor(share * HEAT.length));
const percent = (part: number, total: number) => (total ? `${Math.round((part / total) * 100)}%` : '0%');

export function EventInsight({ eventId }: { eventId: string }) {
  const insight = useQuery({ queryKey: ['admin', 'insight', eventId], queryFn: () => api.admin.insight(eventId), refetchInterval: 10_000 });
  const map = useQuery({ queryKey: ['admin', 'seat-map', eventId], queryFn: () => api.admin.seatMap(eventId) });
  const error = insight.error ?? map.error;
  if (error) return <ErrorState error={error} retry={() => { void insight.refetch(); void map.refetch(); }} />;
  if (!insight.data || !map.data) return <Skeleton className="h-[560px]" />;
  const { sections, tiers, days, funnel } = insight.data;
  const sum = (key: 'sold' | 'total' | 'revenueCents') => sections.reduce((n, s) => n + s[key], 0);
  const steps: [string, number][] = [['Holds', funnel.holds], ['Payment started', funnel.paymentsStarted], ['Booked', funnel.bookings]];

  return (
    <>
      <section aria-label="Key figures" className="grid border-t border-ink sm:grid-cols-2 lg:grid-cols-4 [&>*:first-child]:border-l-0 [&>*:first-child]:pl-0">
        <Stat label="Ticket revenue" value={money(sum('revenueCents'))} note="From confirmed bookings" />
        <Stat label="Sold" value={percent(sum('sold'), sum('total'))} note={`${count(sum('sold'))} of ${count(sum('total'))} seats`} />
        <Stat label="Holds that became bookings" value={percent(funnel.bookings, funnel.holds)} note={`${count(funnel.expired)} holds ran out`} />
        <Stat label="Scanned at the door" value={count(funnel.admitted)} note={`${count(funnel.cancelled)} bookings cancelled`} />
      </section>
      <div className="mt-8 grid gap-5 lg:grid-cols-[1.600fr_1fr]">
        <Panel title="How full each section is" note="Darker sections have sold more of their seats" table={<Table head={['Section', 'Sold', 'Held', 'Off sale', 'Seats', 'Revenue']} rows={sections.map((s) => [s.name, `${count(s.sold)} (${percent(s.sold, s.total)})`, count(s.held), count(s.blocked), count(s.total), money(s.revenueCents)])} />}>
          <HeatMap map={map.data} sections={sections} />
        </Panel>
        <div className="grid content-start gap-5">
          <Panel title="From hold to booking" note="Every hold ever made for this event">
            <ol className="grid gap-4">
              {steps.map(([label, n]) => <li key={label}><p className="flex justify-between"><span>{label}</span><span className="tnum"><strong>{count(n)}</strong> <span className="text-sm text-soft">{percent(n, funnel.holds)}</span></span></p><div className="mt-1.5 h-2.5 rounded-sm bg-sand" aria-hidden><div className="h-full rounded-sm" style={{ width: percent(n, funnel.holds), background: LIME }} /></div></li>)}
            </ol>
            <p className="mt-4 text-sm text-soft">{count(funnel.paymentsFailed)} payment attempts failed.</p>
          </Panel>
          <Panel title="Price zones" note="Sold and earned per zone"><Table head={['Zone', 'Sold', 'Revenue']} rows={tiers.map((t) => [t.name, `${count(t.sold)} of ${count(t.total)}`, money(t.revenueCents)])} /></Panel>
        </div>
      </div>
      <div className="mt-5">
        <Panel title="Revenue per day" note="Last 21 days, by booking date (UTC)" table={<Table head={['Day', 'Seats', 'Revenue']} rows={days.map((d) => [shortDay(d.day), count(d.seats), money(d.revenueCents)])} />}>
          <ResponsiveContainer width="100%" height={220}>
            <BarChart data={days} margin={{ top: 8, right: 0, left: 0, bottom: 0 }} barCategoryGap={2}>
              <CartesianGrid vertical={false} stroke={GRID} />
              <XAxis dataKey="day" tickFormatter={shortDay} minTickGap={36} {...axis} />
              <YAxis tickFormatter={compact} width={54} {...axis} />
              <Tooltip cursor={{ fill: GRID }} content={<Tip format={money} names={{ revenueCents: 'Revenue' }} />} />
              <Bar dataKey="revenueCents" fill={LIME} radius={[4, 4, 0, 0]} maxBarSize={36} isAnimationActive={false} />
            </BarChart>
          </ResponsiveContainer>
        </Panel>
      </div>
    </>
  );
}

function HeatMap({ map, sections }: { map: SeatMap; sections: Insight['sections'] }) {
  const [active, setActive] = useState<string | null>(null);
  const byCode = new Map(sections.map((s) => [s.code, s]));
  const shown = active ? byCode.get(active) : undefined;
  return (
    <>
      <svg viewBox={`0 0 ${map.width} ${map.height}`} className="max-h-[52dvh] w-full" role="img" aria-label="Venue map coloured by the share of seats sold. The table below has the numbers.">
        <path d={map.stage.path} fill="#12130f" />
        <text x={map.stage.x} y={map.stage.y} textAnchor="middle" fill="#f4f1e8" fontSize={18} letterSpacing={3}>{map.stage.label}</text>
        {map.sections.map((s) => {
          const data = byCode.get(s.code);
          const step = data ? heat(data.sold / data.total) : 0;
          return (
            <g key={s.code} onPointerEnter={() => setActive(s.code)} onPointerLeave={() => setActive(null)}>
              <path d={s.outline} fill={HEAT[step]} stroke={active === s.code ? '#12130f' : '#fffdf7'} strokeWidth={3} />
              {data && <text x={s.labelX} y={s.labelY} dy="0.35em" textAnchor="middle" pointerEvents="none" fontSize={24} fontWeight={700} fill={step > 2 ? '#fffdf7' : '#12130f'}>{percent(data.sold, data.total)}</text>}
            </g>
          );
        })}
      </svg>
      <div className="mt-4 flex flex-wrap items-center justify-between gap-3 text-sm">
        <p className="min-h-5 text-soft">{shown ? <><strong className="text-ink">{shown.name}</strong> {count(shown.sold)} of {count(shown.total)} sold, {count(shown.held)} held, {money(shown.revenueCents)}</> : 'Point at a section for details.'}</p>
        <p className="flex items-center gap-1 text-soft" aria-hidden>0%{HEAT.map((c) => <span key={c} className="h-3 w-7 border border-line" style={{ background: c }} />)}100%</p>
      </div>
    </>
  );
}
