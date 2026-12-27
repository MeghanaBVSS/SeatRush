import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CircleAlert, CircleCheck, CircleDashed, CircleStop, FlaskConical } from 'lucide-react';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Area, AreaChart, CartesianGrid, Line, LineChart, ReferenceArea, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { toast } from 'sonner';
import { EmptyState, ErrorState, InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Field, Input } from '@/components/ui/field';
import { api, ApiError } from '@/lib/api';
import type { LabConfig, LabFault, LabLatency, LabRun, LabSample } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { cn, count, plural, stamp } from '@/lib/utils';
import { axis, BLUE, GRID, LIME, Panel, RED, Stat, Table } from './shared';

const CALM: LabConfig = {
  users: 300, seats: 100, arrivalSeconds: 5, waitingRoom: false, declinePercent: 10, latePaymentPercent: 0, abandonPercent: 10, duplicatePercent: 20,
  faults: [], faultAfterSeconds: 2, faultSeconds: 8,
};
const PRESETS: [string, string, LabConfig][] = [
  ['Rush', '300 people, 100 seats', CALM],
  ['Waiting room', '1,000 people line up', { ...CALM, users: 1000, waitingRoom: true, arrivalSeconds: 8 }],
  ['Bad day', 'Redis and Kafka both fail', { ...CALM, users: 500, faults: ['REDIS_DOWN', 'BROKER_DOWN'], duplicatePercent: 60, declinePercent: 25 }],
];
const FAULTS: [LabFault, string, string][] = [
  ['REDIS_DOWN', 'Redis seat claims fail', 'PostgreSQL has to decide every race alone'],
  ['BROKER_DOWN', 'Kafka refuses messages', 'Tickets still sell, messages wait in the outbox'],
];
const INVARIANTS: Record<string, string> = {
  seatsSoldTwice: 'Seats sold twice', seatsWithoutBooking: 'Sold seats without a booking', bookingsWithoutPayment: 'Bookings without exactly one payment',
  customersChargedTwice: 'Customers charged twice', seatsStuckOnHold: 'Seats stuck on a closed hold', customersNotToldOnce: 'Buyers not told exactly once',
  duplicateEffects: 'Repeated requests that had an effect',
};
const STATUS: Record<LabRun['status'], [string, string, typeof CircleCheck]> = {
  RUNNING: ['Running', 'text-ink', CircleDashed], PASSED: ['Every rule held', 'text-good', CircleCheck], FAILED: ['A rule was broken', 'text-bad', CircleAlert],
  STOPPED: ['Stopped early', 'text-soft', CircleStop], BROKEN: ['Could not finish', 'text-bad', CircleAlert],
};
const ms = (n: number) => (n >= 1_000 ? `${(n / 1000).toFixed(1)} s` : `${n < 10 ? n.toFixed(1) : Math.round(n)} ms`);

export default function Lab() {
  useTitle('Engineering Lab');
  const lab = useQuery({ queryKey: ['admin', 'lab'], queryFn: api.admin.lab, refetchInterval: (q) => (q.state.data?.runs.some((r) => r.status === 'RUNNING') ? 3_000 : false) });
  const [picked, setPicked] = useState<string | null>(null);
  if (lab.error && !lab.data) return <ErrorState error={lab.error} retry={() => lab.refetch()} />;
  if (!lab.data) return <Skeleton className="h-96" />;
  const { enabled, runs, limits } = lab.data;
  const running = runs.find((r) => r.status === 'RUNNING');
  const shown = picked ?? running?.id ?? runs[0]?.id;
  return (
    <>
      <h1 className="text-4xl sm:text-5xl">Engineering Lab</h1>
      <p className="mt-2 max-w-3xl text-soft">Runs a real on-sale against this server: virtual customers use the public API to compete for seats of a throwaway event. Everything you see was measured. The event and its customers are deleted afterwards.</p>
      <div className="mt-8 grid gap-8 lg:grid-cols-[20rem_1fr] lg:gap-10">
        <aside>
          {enabled ? <Setup limits={limits} busy={!!running} onStarted={setPicked} />
            : <p className="rounded-lg border border-line bg-surface p-5 text-soft">The lab is turned off in this environment, because it sends heavy load to the server it runs on. Set <code className="text-ink">LAB_ENABLED=true</code> on a local or test server to use it.</p>}
          {runs.length > 0 && (
            <section className="mt-8" aria-labelledby="earlier">
              <h2 id="earlier" className="text-xl">Experiments</h2>
              <ul className="mt-3 grid gap-1">
                {runs.map((r) => {
                  const [label, tone, Icon] = STATUS[r.status];
                  return (
                    <li key={r.id}><button type="button" aria-pressed={r.id === shown} onClick={() => setPicked(r.id)} className={cn('w-full rounded-md px-3 py-2 text-left hover:bg-sand', r.id === shown && 'bg-sand')}>
                      <span className="block font-semibold">{count(r.config.users)} people, {count(r.config.seats)} seats</span>
                      <span className="flex items-center gap-1.5 text-sm text-soft"><Icon className={cn('size-3.5', tone)} aria-hidden />{label}, {stamp(r.startedAt)}</span>
                    </button></li>
                  );
                })}
              </ul>
            </section>
          )}
        </aside>
        <div className="min-w-0">{shown ? <Experiment key={shown} id={shown} /> : <EmptyState title="No experiments yet">Choose a starting point on the left and run the first one. It takes about half a minute.</EmptyState>}</div>
      </div>
    </>
  );
}

function Setup({ limits, busy, onStarted }: { limits: { maxUsers: number; maxSeats: number; maxSeconds: number }; busy: boolean; onStarted: (id: string) => void }) {
  const queries = useQueryClient();
  const [config, setConfig] = useState(CALM);
  const set = (patch: Partial<LabConfig>) => setConfig({ ...config, ...patch });
  const start = useMutation({
    mutationFn: () => api.admin.startLab(config),
    onSuccess: async ({ id }) => { onStarted(id); await queries.invalidateQueries({ queryKey: ['admin', 'lab'] }); },
  });
  const number = (key: 'users' | 'seats' | 'arrivalSeconds' | 'declinePercent' | 'latePaymentPercent' | 'abandonPercent' | 'duplicatePercent' | 'faultAfterSeconds' | 'faultSeconds', label: string, min: number, max: number, step = 1) => (
    <Field label={label}>{(p) => <Input {...p} type="number" required min={min} max={max} step={step} value={Number.isNaN(config[key]) ? '' : config[key]} onChange={(e) => set({ [key]: e.target.valueAsNumber })} />}</Field>
  );
  return (
    <form onSubmit={(e) => { e.preventDefault(); start.mutate(); }}>
      <div className="grid gap-1.5" role="group" aria-label="Starting points">
        {PRESETS.map(([name, note, preset]) => <button key={name} type="button" aria-pressed={config === preset} onClick={() => setConfig(preset)} className={cn('rounded-md border px-4 py-2.5 text-left', config === preset ? 'border-ink bg-surface' : 'border-line hover:border-soft')}><span className="block font-semibold">{name}</span><span className="text-sm text-soft">{note}</span></button>)}
      </div>
      <div className="mt-6 grid grid-cols-2 gap-4">
        {number('users', 'People', 10, limits.maxUsers)}{number('seats', 'Seats', 10, limits.maxSeats, 10)}
        {number('arrivalSeconds', 'Arrive within, s', 1, 60)}{number('duplicatePercent', 'Click twice, %', 0, 100)}
        {number('declinePercent', 'Card declined, %', 0, 50)}{number('latePaymentPercent', 'Pay late, %', 0, 50)}
        {number('abandonPercent', 'Change mind, %', 0, 50)}
      </div>
      <fieldset className="mt-5 grid gap-3">
        <legend className="mb-2 text-sm font-semibold">Conditions</legend>
        <Check checked={config.waitingRoom} onChange={(on) => set({ waitingRoom: on })} label="Waiting room" note="People are let in at a steady pace" />
        {FAULTS.map(([kind, label, note]) => <Check key={kind} checked={config.faults.includes(kind)} onChange={(on) => set({ faults: on ? [...config.faults, kind] : config.faults.filter((f) => f !== kind) })} label={label} note={note} />)}
      </fieldset>
      {config.faults.length > 0 && <div className="mt-4 grid grid-cols-2 gap-4">{number('faultAfterSeconds', 'Fails after, s', 0, 60)}{number('faultSeconds', 'Lasts, s', 1, 40)}</div>}
      {start.error && <div className="mt-4"><InlineError>{start.error.message}</InlineError></div>}
      <Button type="submit" size="lg" className="mt-6 w-full" busy={start.isPending} disabled={busy}><FlaskConical aria-hidden />{busy ? 'Experiment running' : 'Run experiment'}</Button>
      <p className="mt-2 text-sm text-soft">One at a time, {limits.maxSeconds} seconds at most.</p>
    </form>
  );
}

function Check({ checked, onChange, label, note }: { checked: boolean; onChange: (on: boolean) => void; label: string; note: string }) {
  return <label className="flex items-start gap-3"><input type="checkbox" className="mt-1 size-4 accent-accent" checked={checked} onChange={(e) => onChange(e.target.checked)} /><span><span className="block font-medium">{label}</span><span className="block text-sm text-soft">{note}</span></span></label>;
}

/** Collects the samples of one experiment and asks only for the ones it does not have yet. */
function useRun(id: string) {
  const queries = useQueryClient();
  const [run, setRun] = useState<LabRun>();
  const [samples, setSamples] = useState<LabSample[]>([]);
  const [error, setError] = useState<unknown>();
  const received = useRef(0);
  useEffect(() => {
    let timer = 0;
    let over = false;
    received.current = 0;
    const next = async () => {
      let again = 1_000;
      try {
        const answer = await api.admin.labRun(id, received.current);
        if (over) return;
        received.current += answer.samples.length;
        if (answer.samples.length) setSamples((old) => [...old, ...answer.samples]);
        setRun(answer.run);
        setError(undefined);
        if (answer.run.status !== 'RUNNING') {
          void queries.invalidateQueries({ queryKey: ['admin', 'lab'] });
          return;
        }
      } catch (e) {
        if (over) return;
        setError(e);
        if (e instanceof ApiError && e.status === 404) return;
        again = 3_000;
      }
      timer = window.setTimeout(next, again);
    };
    void next();
    return () => { over = true; window.clearTimeout(timer); };
  }, [id, queries]);
  return { run, samples, error };
}

function Experiment({ id }: { id: string }) {
  const { run, samples, error } = useRun(id);
  const stop = useMutation({ mutationFn: () => api.admin.stopLab(id), onError: (e) => toast.error(e.message) });
  if (!run) return error ? <ErrorState error={error} /> : <Skeleton className="h-[560px]" />;
  const last = samples.at(-1);
  const result = run.result;
  const [label, tone, Icon] = STATUS[run.status];
  const c = run.config;
  const broken = result ? Object.values(result.invariants).filter(Boolean).length : 0;
  return (
    <>
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h2 className={cn('flex items-center gap-2 text-3xl', tone)} role="status"><Icon className={cn('size-6', run.status === 'RUNNING' && 'animate-spin')} aria-hidden />{run.status === 'RUNNING' ? (last?.phase === 'SETTLING' ? 'Waiting for messages and payments to settle' : last ? 'Selling' : 'Preparing') : label}</h2>
          <p className="mt-1 text-soft">{count(c.users)} people for {count(c.seats)} seats{c.waitingRoom && ', with a waiting room'}{c.faults.length > 0 && `, ${FAULTS.filter(([k]) => c.faults.includes(k)).map(([, l]) => l).join(' and ')} for ${c.faultSeconds} s`}</p>
        </div>
        {run.status === 'RUNNING' && <Button variant="outline" busy={stop.isPending || stop.isSuccess} onClick={() => stop.mutate()}>Stop</Button>}
      </div>
      {run.note && <div className="mt-4"><InlineError>{run.note}</InlineError></div>}
      {!!error && <div className="mt-4"><InlineError>Connection lost, showing the last measurements.</InlineError></div>}

      {last && (
        <section aria-label="Key figures" className="mt-6 grid grid-cols-2 border-t border-ink lg:grid-cols-4 [&>*:nth-child(4n+1)]:lg:border-l-0 [&>*:nth-child(4n+1)]:lg:pl-0">
          <Stat label="Seats sold" value={`${count(last.sold)} of ${count(c.seats)}`} note={`${count(last.held)} on hold`} />
          <Stat label="Requests" value={count(result?.requests ?? last.requests)} note={result ? `${count(result.requestsPerSecond)} a second on average` : `${count(Math.round(last.requestsPerSecond))} a second now`} />
          <Stat label="Lost a race for a seat" value={count(last.conflicts)} note="Told at once, and chose again" />
          <Stat label="Errors" value={count(last.errors)} note={last.errors ? 'Answers that were neither a yes nor a normal no' : 'Every request got a proper answer'} />
        </section>
      )}

      {result && (
        <section className="mt-8" aria-labelledby="rules">
          <h3 id="rules" className="text-2xl">{broken ? `${plural(broken, 'rule')} broken` : 'What must never happen, and did not'}</h3>
          <ul className="mt-3 grid gap-x-10 sm:grid-cols-2">
            {Object.entries(result.invariants).map(([k, n]) => <li key={k} className="flex items-center justify-between border-t border-line py-2.5"><span className="flex items-center gap-2">{n ? <CircleAlert className="size-4 text-bad" aria-hidden /> : <CircleCheck className="size-4 text-good" aria-hidden />}{INVARIANTS[k] ?? k}</span><strong className={cn('tnum', n > 0 && 'text-bad')}>{count(n)}</strong></li>)}
          </ul>
          <p className="mt-2 border-t border-line pt-2 text-sm text-soft">Counted in PostgreSQL after the last message was delivered.</p>
        </section>
      )}

      {samples.length > 1 && <Charts samples={samples} config={c} />}

      {result && (
        <div className="mt-5 grid gap-5 lg:grid-cols-2">
          <Panel title="Response times" note="Over the whole experiment"><Table head={['', 'Half', '95%', '99%', 'Slowest']} rows={([['Every request', result.latency.all], ['Holding seats', result.latency.hold], ['Payment to ticket', result.latency.purchase], ['Time in line', result.latency.queue]] as [string, LabLatency][]).filter(([, l]) => l.count > 0).map(([name, l]) => [name, ms(l.p50), ms(l.p95), ms(l.p99), ms(l.max)])} /></Panel>
          <Panel title="What people did" note={`Finished in ${result.seconds.toFixed(1)} seconds`}><Table head={['', 'Count']} rows={happened(run)} /></Panel>
          {Object.keys(result.errors).length > 0 && <Panel title="Errors by request" note="Failed answers, by path and status"><Table head={['Request', 'Count']} rows={Object.entries(result.errors).map(([k, n]) => [k, count(n)])} /></Panel>}
        </div>
      )}
      <p className="mt-6 text-sm text-soft">Measured on {run.environment.processors} processors with {count(run.environment.heapMb)} MB of heap, {run.environment.databaseConnections} database connections and {run.environment.messaging === 'kafka' ? 'Kafka' : 'in-process'} messaging. {run.config.faults.length > 0 && 'With several servers, a failure is switched on only in the one that runs the experiment, and the others keep working. '}The virtual customers run on the same machine and share its processors, so a separate load generator would see faster answers.</p>
    </>
  );
}

function happened({ result, config }: LabRun): string[][] {
  if (!result) return [];
  const n = result.counts;
  const rows: [string, number | string | undefined][] = [
    ['Bought tickets', n.BUYERS], ['Were told it is sold out', n.SOLD_OUT], ['Changed their mind', n.ABANDONED], ['Cards declined', n.DECLINED], ['Paid late', n.LATE_PAYMENTS],
    ['Repeated requests sent', n.DUPLICATES_SENT], ['Left without an answer', n.UNFINISHED],
    ['Holds made while Redis failed', config.faults.includes('REDIS_DOWN') ? n.HOLDS_DURING_REDIS_FAULT : undefined],
    ['Most messages waiting', result.peakOutbox], ['Kafka backlog cleared in', result.outboxRecoveryMs == null ? undefined : result.outboxRecoveryMs ? ms(result.outboxRecoveryMs) : 'No backlog left'],
  ];
  return rows.filter(([, v]) => v !== undefined).map(([k, v]) => [k, typeof v === 'number' ? count(v) : String(v)]);
}

type Series = [key: keyof LabSample, name: string, color: string];
const seconds = (v: number) => `${Math.round(v / 1000)} s`;

function Charts({ samples, config }: { samples: LabSample[]; config: LabConfig }) {
  const from = samples.find((s) => s.fault)?.ms;
  const to = samples.findLast((s) => s.fault)?.ms;
  const fault = from !== undefined && to !== undefined && <ReferenceArea x1={from} x2={to} fill="#b0175f" fillOpacity={0.08} />;
  const common = { samples, fault };
  return (
    <>
      {fault && <p className="mt-8 flex items-center gap-2 text-sm text-soft"><span className="h-3.5 w-6 bg-[#b0175f]/15" aria-hidden />Shaded while the failure was switched on</p>}
      <div className={cn('grid gap-5 xl:grid-cols-2', fault ? 'mt-3' : 'mt-8')}>
        <Chart {...common} title="Seats" note="In PostgreSQL, twice a second" stacked series={[['sold', 'Sold', LIME], ['held', 'On hold', BLUE], ['available', 'Free', '#c9c4b3']]} />
        <Chart {...common} title="Requests per second" note="Answered in each half second" series={[['requestsPerSecond', 'Requests', LIME]]} />
        <Chart {...common} title="Response time" note="Half, 95% and 99% of requests were faster" unit={ms} series={[['p50', 'Half', LIME], ['p95', '95%', BLUE], ['p99', '99%', RED]]} />
        <Chart {...common} title="People" note={config.waitingRoom ? 'In line, and here in total' : 'Shopping at the same time'} series={config.waitingRoom ? [['customers', 'Here', LIME], ['inLine', 'In line', BLUE]] : [['customers', 'Here', LIME]]} />
        <Chart {...common} title="Messages waiting" note="Committed to the outbox, not delivered yet" series={[['outbox', 'Messages', LIME]]} />
        <Chart {...common} title="Races lost and cards declined" note="Running total" series={[['conflicts', 'Lost a race', LIME], ['declined', 'Declined', BLUE], ['errors', 'Errors', RED]]} />
      </div>
    </>
  );
}

function Chart({ samples, fault, title, note, series, unit = (n) => count(Math.round(n)), stacked }: {
  samples: LabSample[]; fault: ReactNode; title: string; note: string; series: Series[]; unit?: (n: number) => string; stacked?: boolean;
}) {
  const parts = [
    <CartesianGrid key="grid" vertical={false} stroke={GRID} />,
    <XAxis key="x" dataKey="ms" type="number" domain={[0, 'dataMax']} tickFormatter={seconds} minTickGap={40} {...axis} />,
    <YAxis key="y" width={58} tickFormatter={unit} domain={[0, 'auto']} {...axis} />,
    <Tooltip key="tip" isAnimationActive={false} cursor={{ stroke: '#12130f' }} content={<Tip series={series} unit={unit} />} />,
    <g key="fault">{fault}</g>,
  ];
  const step = Math.max(1, Math.floor(samples.length / 40));
  return (
    <Panel title={title} note={note} legend={series.length > 1 ? series.map(([, name, color]) => [name, color]) : undefined}
      table={<Table head={['Time', ...series.map(([, name]) => name)]} rows={samples.filter((_, i) => i % step === 0).map((s) => [`${(s.ms / 1000).toFixed(1)} s`, ...series.map(([key]) => unit(Number(s[key])))])} />}>
      <ResponsiveContainer width="100%" height={190}>
        {stacked ? <AreaChart data={samples} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>{parts}{series.map(([key, , color]) => <Area key={key} dataKey={key} stackId="a" type="linear" stroke="#fffdf7" strokeWidth={1} fill={color} fillOpacity={1} isAnimationActive={false} />)}</AreaChart>
          : <LineChart data={samples} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>{parts}{series.map(([key, , color]) => <Line key={key} dataKey={key} type="linear" stroke={color} strokeWidth={2} dot={false} isAnimationActive={false} />)}</LineChart>}
      </ResponsiveContainer>
    </Panel>
  );
}

function Tip({ active, payload, series, unit }: { active?: boolean; payload?: { payload: LabSample }[]; series: Series[]; unit: (n: number) => string }) {
  const s = payload?.[0]?.payload;
  if (!active || !s) return null;
  return (
    <div className="rounded-md bg-ink px-3 py-2 text-sm text-paper shadow-lg">
      <p className="opacity-70">{(s.ms / 1000).toFixed(1)} s</p>
      {series.map(([key, name, color]) => <p key={key} className="tnum mt-0.5 flex items-center gap-2"><span className="size-2 rounded-xs" style={{ background: color }} aria-hidden /><strong>{unit(Number(s[key]))}</strong>{name}</p>)}
    </div>
  );
}
