import { useQuery } from '@tanstack/react-query';
import { ArrowLeft } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { EventImage } from '@/components/event';
import { Logo } from '@/components/layout';
import { Button } from '@/components/ui/button';
import { admission } from '@/lib/admission';
import { api, ApiError } from '@/lib/api';
import type { QueueStatus } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { count, dateLong, wait } from '@/lib/utils';

export default function WaitingRoom() {
  const { slug = '' } = useParams();
  const navigate = useNavigate();
  useTitle('Waiting room');
  const event = useQuery({ queryKey: ['event', slug], queryFn: () => api.event(slug) });
  const id = event.data?.event.id;
  const [status, setStatus] = useState<QueueStatus | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const start = useRef<number | null>(null);

  useEffect(() => {
    if (!id) return;
    let timer = 0;
    let stopped = false;
    let failures = 0;
    const next = (action: () => Promise<QueueStatus>, delay: number) => {
      timer = window.setTimeout(async () => {
        try {
          const s = await action();
          if (stopped) return;
          failures = 0;
          setProblem(null);
          setStatus(s);
          if (s.position) start.current = Math.max(start.current ?? 0, s.position);
          if (s.state === 'ADMITTED' || s.state === 'NOT_REQUIRED') {
            if (s.admissionToken) admission.set(id, s.admissionToken);
            navigate(`/events/${slug}/seats`, { replace: true });
          } else if (s.state === 'NOT_JOINED') {
            next(() => api.joinQueue(id), 0); // dropped after a long disconnection: line up again
          } else if (s.state === 'WAITING') {
            next(() => api.queue(id), s.pollAfterMs ?? 3000);
          }
        } catch (e) {
          if (stopped) return;
          setProblem(e instanceof ApiError && e.status && e.status < 500 ? e.message : 'Connection lost. Your place is kept while we reconnect.');
          if (!(e instanceof ApiError) || e.status === 0 || e.status >= 500) next(() => api.queue(id), Math.min(10_000, 1_000 * 2 ** failures++) * (0.75 + Math.random() * 0.5));
        }
      }, delay);
    };
    next(() => api.joinQueue(id), 0);
    return () => { stopped = true; window.clearTimeout(timer); };
  }, [id, slug, navigate]);

  const e = event.data?.event;
  const waiting = status?.state === 'WAITING';
  const progress = waiting && start.current ? 1 - (status.position - 1) / Math.max(1, start.current) : 0;

  return (
    <div className="grid min-h-dvh bg-house text-ivory lg:grid-cols-2">
      <div className="flex flex-col p-6 sm:p-10">
        <div className="flex items-center justify-between"><Logo light /><Link to={`/events/${slug}`} className="flex items-center gap-1.5 text-sm text-house-soft hover:text-white"><ArrowLeft className="size-4" />Event details</Link></div>
        <main className="flex max-w-lg flex-1 flex-col justify-center py-14">
          {status?.state === 'SOLD_OUT' ? (
            <>
              <h1 className="text-5xl font-medium sm:text-6xl">Sold out</h1>
              <p className="mt-4 text-lg text-house-soft">Every seat has been booked. Cancelled tickets go back on sale, so it can be worth checking again.</p>
              <Button asChild className="mt-8 self-start" size="lg"><Link to="/events">Find another event</Link></Button>
            </>
          ) : (
            <>
              <h1 className="text-xl font-semibold tracking-normal text-house-soft" style={{ fontFamily: 'var(--font-sans)' }}>{waiting ? 'Your place in line' : 'Joining the waiting room'}</h1>
              <p aria-live="polite" className="tnum mt-1 font-display text-[clamp(6rem,17vw,11rem)] leading-[0.900] font-medium tracking-tighter">{waiting ? count(status.position) : <span className="opacity-30">…</span>}</p>
              <div className="mt-8 h-1.5 overflow-hidden rounded-full bg-house-line" role="progressbar" aria-label="Queue progress" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(progress * 100)}>
                <div className="h-full rounded-full bg-accent transition-[width] duration-1000 ease-out-quint" style={{ width: `${Math.max(3, progress * 100)}%` }} />
              </div>
              <dl className="mt-6 grid grid-cols-2 gap-6">
                <div><dt className="text-sm text-house-soft">Estimated wait</dt><dd className="mt-0.5 text-lg font-semibold">{!waiting ? 'Working it out' : status.estimatedWaitSeconds == null ? 'When someone leaves' : wait(status.estimatedWaitSeconds)}</dd></div>
                <div><dt className="text-sm text-house-soft">People in line</dt><dd className="tnum mt-0.5 text-lg font-semibold">{waiting ? count(status.queueLength) : '…'}</dd></div>
              </dl>
              <p className="mt-8 border-t border-house-line pt-6 text-house-soft">Keep this tab open. We will take you to the seat map when it is your turn. Refreshing does not cost you your place.</p>
              {problem && <p role="alert" className="mt-4 rounded-md border border-[#8d5b2a] bg-[#2b2118] px-4 py-3 text-[#ffd9a8]">{problem}</p>}
              <button type="button" className="mt-6 self-start text-sm font-semibold text-house-soft underline underline-offset-4 hover:text-white" onClick={() => { if (id) void api.leaveQueue(id).catch(() => null); navigate(`/events/${slug}`); }}>Leave the line</button>
            </>
          )}
        </main>
      </div>
      <div className="relative hidden lg:block">
        {e && (
          <>
            <EventImage image={e.imageKey} large className="absolute inset-0 size-full" />
            <div className="absolute inset-0 bg-gradient-to-t from-black/80 to-transparent" />
            <div className="absolute bottom-10 left-10 max-w-md"><p className="text-3xl leading-tight font-medium" style={{ fontFamily: 'var(--font-display)' }}>{e.title}</p><p className="mt-2 text-white/85">{dateLong(e.startsAt, e.timeZone)}, {e.venueName}</p></div>
          </>
        )}
      </div>
    </div>
  );
}
