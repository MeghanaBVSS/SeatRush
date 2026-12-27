import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CircleAlert, CircleCheck, CircleDashed } from 'lucide-react';
import { toast } from 'sonner';
import { ErrorState, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { api } from '@/lib/api';
import type { ReliabilityReport } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { cn, count, stamp } from '@/lib/utils';
import { Stat } from './shared';

const NAMES: Record<string, [string, string]> = {
  redis: ['Redis', 'Sales go on without it. PostgreSQL decides who gets a seat, and live seat updates pause.'],
  kafka: ['Kafka', 'Messages stay in the outbox and go out when it is back. Sales are not affected.'],
  'payment-provider': ['Payment provider', 'New payments are refused quickly. Holds stay valid until they run out.'],
};
const STATES: Record<string, [string, string, typeof CircleCheck]> = {
  CLOSED: ['Working', 'text-good', CircleCheck], OPEN: ['Not answering', 'text-bad', CircleAlert], HALF_OPEN: ['Trying again', 'text-warn', CircleDashed],
};
const ago = (seconds = 0) => (seconds < 60 ? `${seconds} s` : `${Math.round(seconds / 60)} min`);

export default function Reliability() {
  useTitle('Reliability');
  const queries = useQueryClient();
  const { data, error, refetch } = useQuery({ queryKey: ['admin', 'reliability'], queryFn: api.admin.reliability, refetchInterval: 3_000 });
  const retry = useMutation({ mutationFn: api.admin.retryOutbox, onSuccess: ({ moved }) => { toast.success(moved ? `${count(moved)} messages will be sent now` : 'Nothing was waiting'); return queries.invalidateQueries({ queryKey: ['admin', 'reliability'] }); }, onError: (e) => toast.error(e.message) });
  if (error && !data) return <ErrorState error={error} retry={() => refetch()} />;
  if (!data) return <Skeleton className="h-96" />;
  const open = data.deadLetters.filter((d) => !d.resolution);
  return (
    <>
      <h1 className="text-4xl sm:text-5xl">Reliability</h1>
      <section className="mt-6 grid gap-5 md:grid-cols-3" aria-label="Services this application depends on">
        {data.breakers.map((b) => {
          const [name, note] = NAMES[b.name] ?? [b.name, ''];
          const [label, tone, Icon] = STATES[b.state] ?? [b.state, 'text-soft', CircleDashed];
          return (
            <article key={b.name} className="rounded-lg border border-line bg-surface p-5">
              <h2 className="text-xl">{name}</h2>
              <p className={cn('mt-1 flex items-center gap-1.5 font-semibold', tone)}><Icon className="size-4" aria-hidden />{label}</p>
              <p className="mt-3 text-sm text-soft">{note}</p>
              <p className="tnum mt-3 border-t border-line pt-3 text-sm text-soft">{b.failureRate < 0 ? 'Too few recent calls to judge' : `${Math.round(b.failureRate)}% of recent calls failed`}{b.rejected > 0 && `, ${count(b.rejected)} skipped`}</p>
            </article>
          );
        })}
      </section>

      <section className="mt-10" aria-labelledby="outbox">
        <div className="flex items-center justify-between gap-4"><h2 id="outbox" className="text-2xl">Outbox</h2><Button size="sm" variant="outline" disabled={!data.outbox.failing} busy={retry.isPending} onClick={() => retry.mutate()}>Retry now</Button></div>
        <div className="mt-4 grid border-t border-ink sm:grid-cols-2 lg:grid-cols-4 [&>*:first-child]:border-l-0 [&>*:first-child]:pl-0">
          <Stat label="Waiting to be sent" value={count(data.outbox.pending)} note={data.outbox.pending ? `Oldest ${ago(data.outbox.oldestSeconds)}` : 'Everything has been sent'} />
          <Stat label="Failed at least once" value={count(data.outbox.failing)} note="Retried with growing pauses" />
          <Stat label="Time to send" value={data.outbox.averageDelayMs == null ? 'No messages' : `${count(data.outbox.averageDelayMs)} ms`} note="Average, last 5 minutes" />
          <Stat label="Dead letters" value={count(open.length)} note="Messages a consumer could not handle" />
        </div>
        {data.stuck.length > 0 && <ul className="mt-2">{data.stuck.map((s) => <li key={s.id} className="border-b border-line py-3 text-[15px]"><strong>{s.type}</strong> <span className="text-soft">tried {count(s.attempts)} times, next {stamp(s.nextAttemptAt)}</span><span className="block truncate text-sm text-bad" title={s.lastError}>{s.lastError}</span></li>)}</ul>}
      </section>

      <section className="mt-10" aria-labelledby="dead-letters">
        <h2 id="dead-letters" className="text-2xl">Dead letters</h2>
        <p className="mt-1 text-soft">Replay a message once its cause is fixed. A message that was already handled has no second effect.</p>
        {data.deadLetters.length === 0 ? <p className="mt-4 border-y border-line py-8 text-center text-soft">No message has failed.</p>
          : <ul className="mt-4">{data.deadLetters.map((d) => <Letter key={d.id} letter={d} />)}</ul>}
      </section>
    </>
  );
}

function Letter({ letter: d }: { letter: ReliabilityReport['deadLetters'][number] }) {
  const queries = useQueryClient();
  const settle = useMutation({
    mutationFn: (how: 'replay' | 'discard') => api.admin.settleLetter(d.id, how),
    onSuccess: (_, how) => { toast.success(how === 'replay' ? 'Replayed' : 'Discarded'); return queries.invalidateQueries({ queryKey: ['admin'] }); },
    onError: (e) => toast.error(e.message),
  });
  return (
    <li className="flex flex-wrap items-start gap-x-6 gap-y-2 border-t border-line py-4">
      <div className="min-w-0 flex-1 basis-72">
        <p className="font-semibold">{d.topic}{d.consumer && ` for ${d.consumer}`} <span className="font-normal text-soft">{stamp(d.receivedAt)}</span></p>
        <p className="truncate text-sm text-bad" title={d.error}>{d.error}</p>
        <details className="mt-1 text-sm"><summary className="cursor-pointer font-semibold text-soft hover:text-ink">Message</summary><pre className="mt-2 max-h-48 overflow-auto rounded-md bg-sand p-3 text-xs break-all whitespace-pre-wrap">{d.payload}</pre></details>
      </div>
      {d.resolution ? <p className="text-sm text-soft">{d.resolution === 'REPLAYED' ? 'Replayed' : 'Discarded'} {d.resolvedAt && stamp(d.resolvedAt)}</p> : (
        <div className="flex gap-2"><Button size="sm" variant="outline" busy={settle.isPending} onClick={() => settle.mutate('replay')}>Replay</Button><Button size="sm" variant="ghost" disabled={settle.isPending} onClick={() => settle.mutate('discard')}>Discard</Button></div>
      )}
    </li>
  );
}
