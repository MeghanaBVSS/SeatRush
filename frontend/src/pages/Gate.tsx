import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, Camera, Check, ImageUp, Keyboard, X } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { EmptyState, ErrorState, InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/field';
import { api, ApiError } from '@/lib/api';
import type { GateEvent, Scan, ScanResult } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { cn, count, dateShort, stamp, time, uuid } from '@/lib/utils';

const RESULT: Record<ScanResult, { title: string; text: string }> = {
  ADMITTED: { title: 'Let them in', text: 'First entry with this ticket.' },
  ALREADY_USED: { title: 'Already used', text: 'Someone entered with this ticket.' },
  REPLACED: { title: 'Old QR', text: 'The ticket was passed on. Ask for the new holder’s QR.' },
  CANCELLED: { title: 'Cancelled', text: 'This booking was refunded.' },
  WRONG_EVENT: { title: 'Different event', text: 'A real ticket, but not for this show.' },
  NOT_OPEN: { title: 'Too early', text: 'Scanning has not opened for this event.' },
  INVALID: { title: 'Not a ticket', text: 'This code was not issued by SeatRush.' },
};

export default function Gate() {
  useTitle('Door scanner');
  const [params, setParams] = useSearchParams();
  const events = useQuery({ queryKey: ['gate'], queryFn: api.gateEvents, refetchInterval: 20_000 });
  const event = events.data?.find((e) => e.id === params.get('event'));
  return (
    <div className="min-h-dvh bg-house text-ivory">
      <header className="shell flex h-16 max-w-3xl items-center gap-3">
        {event
          ? <button type="button" aria-label="Choose another event" onClick={() => setParams({})} className="grid size-11 place-items-center rounded-md hover:bg-house-2"><ArrowLeft className="size-5" /></button>
          : <Link to="/" aria-label="Back to SeatRush" className="grid size-11 place-items-center rounded-md hover:bg-house-2"><ArrowLeft className="size-5" /></Link>}
        <h1 className="truncate text-xl">{event?.title ?? 'Door scanner'}</h1>
      </header>
      <main className="shell max-w-3xl pb-16">
        {events.error ? <ErrorState error={events.error} retry={() => events.refetch()} />
          : events.isPending ? <Skeleton className="h-64" />
            : event ? <Scanner key={event.id} event={event} />
              : events.data.length === 0 ? <EmptyState title="No events at your doors">A SeatRush administrator assigns staff to a venue. Its events then show up here.</EmptyState>
                : (
                  <ul>
                    {events.data.map((e) => (
                      <li key={e.id} className="border-t border-house-line last:border-b">
                        <button type="button" onClick={() => setParams({ event: e.id })} className="flex w-full items-center justify-between gap-4 py-5 text-left hover:bg-house-2">
                          <span><span className="block font-display text-2xl">{e.title}</span><span className="mt-1 block text-house-soft">{dateShort(e.startsAt, e.timeZone)}, doors {time(e.doorsAt, e.timeZone)}, {e.venueName}</span></span>
                          <span className="tnum shrink-0 text-right">{count(e.admitted)} of {count(e.sold)}<span className="block text-sm text-house-soft">inside</span></span>
                        </button>
                      </li>
                    ))}
                  </ul>
                )}
      </main>
    </div>
  );
}

function Scanner({ event }: { event: GateEvent }) {
  const queries = useQueryClient();
  const [mode, setMode] = useState<'camera' | 'type'>('camera');
  const [result, setResult] = useState<Scan | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [typed, setTyped] = useState('');
  const pending = useRef<{ code: string; key: string } | null>(null);
  const last = useRef<{ code: string; at: number } | null>(null);
  const log = useQuery({ queryKey: ['gate-log', event.id], queryFn: () => api.gateLog(event.id), refetchInterval: 15_000 });

  const submit = useCallback(async (code: string) => {
    if (pending.current?.code === code && !problem) return;
    // A retry of the same code after a network error keeps its key, so the server can tell it from a second guest.
    const attempt = pending.current?.code === code ? pending.current : { code, key: uuid() };
    pending.current = attempt;
    setProblem(null);
    try {
      const scan = await api.scan(event.id, code, attempt.key);
      pending.current = null;
      setResult(scan);
      setTyped('');
      navigator.vibrate?.(scan.result === 'ADMITTED' ? 80 : [80, 60, 80]);
      void queries.invalidateQueries({ queryKey: ['gate-log', event.id] });
    } catch (e) {
      setResult(null);
      setProblem(e instanceof ApiError && e.status !== 0 ? e.message : 'No connection. Do not let them in yet, then scan again.');
      if (e instanceof ApiError && e.status !== 0) pending.current = null;
    }
  }, [event.id, problem, queries]);

  // A camera reads the same ticket many times a second.
  const seen = useCallback((code: string) => {
    if (last.current?.code === code && Date.now() - last.current.at < 4_000) return;
    last.current = { code, at: Date.now() };
    void submit(code);
  }, [submit]);

  const readImage = async (file: File | undefined) => {
    if (!file) return;
    const code = await decodeImage(file).catch(() => null);
    if (code) void submit(code);
    else setProblem('No QR code found in that picture.');
  };

  const admitted = result?.admitted ?? event.admitted;
  const sold = result?.sold ?? event.sold;
  const ok = result?.result === 'ADMITTED';
  return (
    <>
      <p className="tnum text-house-soft"><span className="text-3xl text-ivory">{count(admitted)}</span> of {count(sold)} inside</p>
      <div className="mt-4 h-1.5 overflow-hidden rounded-full bg-house-line" aria-hidden><div className="h-full bg-accent transition-[width] duration-500" style={{ width: `${sold ? (admitted / sold) * 100 : 0}%` }} /></div>

      <div role="status" aria-live="assertive" className={cn('mt-6 flex min-h-32 items-center gap-5 rounded-lg p-6', !result ? 'border border-dashed border-house-line text-house-soft' : ok ? 'bg-accent text-obsidian' : 'bg-bad text-obsidian')}>
        {!result ? <p>Scan a ticket. The answer shows here.</p> : (
          <>
            {ok ? <Check className="size-14 shrink-0" strokeWidth={3} aria-hidden /> : <X className="size-14 shrink-0" strokeWidth={3} aria-hidden />}
            <div>
              <p className="font-display text-4xl leading-none">{RESULT[result.result].title}</p>
              <p className="mt-2 font-semibold">{result.section ? `${result.section}, row ${result.row}, seat ${result.number}` : RESULT[result.result].text}</p>
              {result.section && !ok && <p>{RESULT[result.result].text}{result.checkedInAt && ` At ${stamp(result.checkedInAt)}.`}</p>}
            </div>
          </>
        )}
      </div>
      {problem && <div className="mt-4"><InlineError>{problem}</InlineError></div>}

      <div className="mt-6 flex flex-wrap gap-2">
        <Button variant={mode === 'camera' ? 'primary' : 'house'} aria-pressed={mode === 'camera'} onClick={() => setMode('camera')}><Camera aria-hidden />Camera</Button>
        <Button variant={mode === 'type' ? 'primary' : 'house'} aria-pressed={mode === 'type'} onClick={() => setMode('type')}><Keyboard aria-hidden />Type the code</Button>
        <label className="inline-flex h-11 items-center gap-2 rounded-md border border-house-line bg-house-2 px-5 text-[15px] font-semibold focus-within:outline-2 focus-within:outline-accent hover:border-house-soft">
          <ImageUp className="size-4" aria-hidden />Picture
          <input type="file" accept="image/*" className="sr-only" onChange={(e) => { void readImage(e.target.files?.[0]); e.target.value = ''; }} />
        </label>
      </div>
      {mode === 'camera' ? <Viewfinder onCode={seen} /> : (
        <form className="mt-4 flex gap-2" onSubmit={(e) => { e.preventDefault(); if (typed.trim()) void submit(typed.trim()); }}>
          <Input aria-label="Ticket code or link" autoFocus value={typed} onChange={(e) => setTyped(e.target.value)} placeholder="Paste a ticket code or link" />
          <Button type="submit">Check</Button>
        </form>
      )}

      <h2 className="mt-12 text-2xl">Recent scans</h2>
      <ul className="mt-3">
        {log.data?.length === 0 && <li className="text-house-soft">Nothing scanned yet.</li>}
        {log.data?.map((l, i) => (
          <li key={`${l.scannedAt}-${i}`} className="flex items-baseline justify-between gap-4 border-b border-house-line py-3">
            <span><span className={cn('font-semibold', l.result === 'ADMITTED' ? 'text-accent' : 'text-bad')}>{RESULT[l.result].title}</span>{l.seat && <span className="text-house-soft"> {l.seat}</span>}</span>
            <span className="tnum shrink-0 text-sm text-house-soft">{stamp(l.scannedAt)}, {l.staff}</span>
          </li>
        ))}
      </ul>
    </>
  );
}

type Decode = (source: CanvasImageSource, width: number, height: number) => string | null;

async function decoder(): Promise<Decode> {
  const { default: jsQR } = await import('jsqr');
  const canvas = document.createElement('canvas');
  const context = canvas.getContext('2d', { willReadFrequently: true })!;
  return (source, width, height) => {
    const scale = Math.min(1, 900 / Math.max(width, height));
    canvas.width = Math.round(width * scale);
    canvas.height = Math.round(height * scale);
    context.drawImage(source, 0, 0, canvas.width, canvas.height);
    return jsQR(context.getImageData(0, 0, canvas.width, canvas.height).data, canvas.width, canvas.height)?.data || null;
  };
}

async function decodeImage(file: File) {
  const image = await createImageBitmap(file);
  return (await decoder())(image, image.width, image.height);
}

function Viewfinder({ onCode }: { onCode: (code: string) => void }) {
  const video = useRef<HTMLVideoElement>(null);
  const handler = useRef(onCode);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => { handler.current = onCode; }, [onCode]);

  useEffect(() => {
    let stopped = false;
    let timer = 0;
    let stream: MediaStream | null = null;
    const start = async () => {
      if (!navigator.mediaDevices?.getUserMedia) throw new DOMException('', 'SecurityError');
      stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' }, audio: false });
      const decode = await decoder();
      if (stopped) return stream.getTracks().forEach((t) => t.stop());
      const element = video.current!;
      element.srcObject = stream;
      await element.play();
      const tick = () => {
        if (stopped) return;
        const code = element.videoWidth ? decode(element, element.videoWidth, element.videoHeight) : null;
        if (code) handler.current(code);
        timer = window.setTimeout(tick, 140);
      };
      tick();
    };
    start().catch((e: unknown) => {
      if (stopped) return;
      const name = e instanceof DOMException ? e.name : '';
      setError(name === 'NotAllowedError' ? 'Camera access is blocked. Allow it in the browser, or use a picture or the code.'
        : name === 'NotFoundError' ? 'This device has no camera. Use a picture or the code.'
          : 'Browsers only open the camera on a secure (https) address. Use a picture or the code here.');
    });
    return () => {
      stopped = true;
      window.clearTimeout(timer);
      stream?.getTracks().forEach((t) => t.stop());
    };
  }, []);

  if (error) return <p className="mt-4 rounded-md border border-house-line bg-house-2 p-5 text-house-soft">{error}</p>;
  return (
    <div className="relative mt-4 overflow-hidden rounded-lg bg-black">
      <video ref={video} muted playsInline aria-label="Camera view" className="aspect-[4/3] w-full object-cover" />
      <div className="pointer-events-none absolute inset-0 m-auto aspect-square h-3/5 rounded-lg border-2 border-accent" aria-hidden />
    </div>
  );
}
