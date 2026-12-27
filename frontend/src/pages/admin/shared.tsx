import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';

/** Categorical colours in fixed order, checked for colour-blind readers against the panel background. */
export const LIME = '#739a10';
export const BLUE = '#4a63d0';
export const RED = '#b0175f';
export const axis = { tick: { fill: '#5a5a4f', fontSize: 12 }, tickLine: false, axisLine: false } as const;
export const shortDay = (iso: string) => new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric', timeZone: 'UTC' }).format(new Date(iso));
export const minute = (iso: string) => new Intl.DateTimeFormat('en-US', { hour: 'numeric', minute: '2-digit' }).format(new Date(iso));
export const compact = (cents: number) => new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', notation: 'compact', maximumFractionDigits: 1 }).format(cents / 100);
export const GRID = '#e9e5d8';

export function Stat({ label, value, note }: { label: string; value: string; note: string }) {
  return (
    <div className="border-b border-line py-5 lg:border-l lg:pl-6">
      <p className="text-sm font-semibold text-soft">{label}</p>
      <p className="tnum mt-1 font-display text-3xl">{value}</p>
      <p className="mt-1 text-sm text-soft">{note}</p>
    </div>
  );
}

export function Panel({ title, note, legend, table, children }: { title: string; note: string; legend?: [string, string][]; table?: ReactNode; children: ReactNode }) {
  return (
    <section className="min-w-0 rounded-lg border border-line bg-surface p-5 sm:p-6" aria-label={title}>
      <div className="mb-5 flex flex-wrap items-start justify-between gap-x-6 gap-y-2">
        <div><h2 className="text-lg leading-tight">{title}</h2><p className="text-sm text-soft">{note}</p></div>
        {legend && <ul className="flex gap-4 text-sm">{legend.map(([name, color]) => <li key={name} className="flex items-center gap-1.5"><span className="size-2.5 rounded-xs" style={{ background: color }} aria-hidden />{name}</li>)}</ul>}
      </div>
      {children}
      {table && <details className="mt-3 text-sm"><summary className="cursor-pointer font-semibold text-soft hover:text-ink">Show as table</summary><div className="mt-3 max-h-64 overflow-auto">{table}</div></details>}
    </section>
  );
}

export function Table({ head, rows }: { head: string[]; rows: string[][] }) {
  return (
    <table className="tnum w-full text-left">
      <thead><tr>{head.map((h, i) => <th key={h} className={cn('sticky top-0 bg-surface py-1.5 font-semibold', i && 'pl-3 text-right whitespace-nowrap')}>{h}</th>)}</tr></thead>
      <tbody>{rows.map((r) => <tr key={r[0]} className="border-t border-line">{r.map((c, i) => <td key={i} className={cn('py-1.5', i && 'pl-3 text-right whitespace-nowrap')}>{c}</td>)}</tr>)}</tbody>
    </table>
  );
}

interface TipProps { active?: boolean; label?: string; payload?: { dataKey: string; value: number; color: string }[] }
export function Tip({ active, payload, label, ...own }: TipProps & { format: (v: number) => string; names: Record<string, string> }) {
  if (!active || !payload?.length) return null;
  const raw = String(label);
  return (
    <div className="rounded-md bg-ink px-3 py-2 text-sm text-paper shadow-lg">
      <p className="opacity-70">{raw.length === 10 ? shortDay(raw) : minute(raw)}</p>
      {payload.map((p) => <p key={p.dataKey} className="tnum mt-0.5 flex items-center gap-2"><span className="size-2 rounded-xs" style={{ background: p.color }} aria-hidden /><strong>{own.format(p.value)}</strong>{own.names[p.dataKey]}</p>)}
    </div>
  );
}
