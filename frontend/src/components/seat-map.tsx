import { Minus, Plus, Maximize2 } from 'lucide-react';
import { memo, useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent, type PointerEvent, type ReactNode } from 'react';
import { neighbour, type SeatStates } from '@/lib/seats';
import type { Seat, SeatMap as MapData, SeatState, Section } from '@/lib/types';
import { cn, money } from '@/lib/utils';

const TIER_COLORS = ['#ffe3a3', '#f0b34d', '#c9822b', '#9a5f2b'];
export const tierColor = (rank: number) => TIER_COLORS[rank - 1] ?? TIER_COLORS[3];
const MAX_ZOOM = 6;
/** Below this many pixels per map unit seats are too small to tap, so sections are shown instead. */
const SEATS_VISIBLE_FROM = 0.62;

interface View { k: number; x: number; y: number }
const HOME: View = { k: 1, x: 0, y: 0 };

interface Props {
  map: MapData;
  states: SeatStates;
  selected: ReadonlySet<number>;
  onToggle: (seat: Seat) => void;
  tierFilter?: number | null;
  /** Lets administrators pick seats that are off sale. */
  selectable?: (state: SeatState) => boolean;
  className?: string;
  overlay?: ReactNode;
}

const canBuy = (state: SeatState) => state === 'available';

export function SeatMap({ map, states, selected, onToggle, tierFilter = null, selectable = canBuy, className, overlay }: Props) {
  const svg = useRef<SVGSVGElement>(null);
  const [view, setView] = useState<View>(HOME);
  const [width, setWidth] = useState(0);
  const [hover, setHover] = useState<{ seat: Seat; left: number; top: number } | null>(null);
  const [cursor, setCursor] = useState<number>(map.seats[0]?.id);
  const pointers = useRef(new Map<number, { x: number; y: number }>());
  const dragged = useRef(false);

  const seatById = useMemo(() => new Map(map.seats.map((s) => [s.id, s])), [map]);
  const bySection = useMemo(() => group(map.seats), [map]);
  const prices = useMemo(() => new Map(map.tiers.map((t) => [t.rank, t])), [map]);
  const sectionNames = useMemo(() => new Map(map.sections.map((s) => [s.code, s.name])), [map]);

  useEffect(() => {
    const observer = new ResizeObserver(([entry]) => setWidth(Math.min(entry.contentRect.width, (entry.contentRect.height * map.width) / map.height)));
    observer.observe(svg.current!);
    return () => observer.disconnect();
  }, [map]);

  const showSeats = (width / map.width) * view.k >= SEATS_VISIBLE_FROM;

  const clamp = useCallback((v: View): View => {
    const k = Math.min(MAX_ZOOM, Math.max(1, v.k));
    const slackX = map.width * 0.15;
    const slackY = map.height * 0.15;
    return {
      k,
      x: k === 1 ? 0 : Math.min(slackX, Math.max(map.width * (1 - k) - slackX, v.x)),
      y: k === 1 ? 0 : Math.min(slackY, Math.max(map.height * (1 - k) - slackY, v.y)),
    };
  }, [map]);

  const toMap = useCallback((clientX: number, clientY: number) => {
    const matrix = svg.current?.getScreenCTM?.();
    if (!matrix) return { x: map.width / 2, y: map.height / 2 };
    const p = new DOMPoint(clientX, clientY).matrixTransform(matrix.inverse());
    return { x: p.x, y: p.y };
  }, [map]);

  const zoomAt = useCallback((factor: number, at: { x: number; y: number }) => {
    setHover(null);
    setView((v) => {
      const k = Math.min(MAX_ZOOM, Math.max(1, v.k * factor));
      return clamp({ k, x: at.x - ((at.x - v.x) * k) / v.k, y: at.y - ((at.y - v.y) * k) / v.k });
    });
  }, [clamp]);

  // React attaches wheel listeners passively, so page scrolling can only be prevented with a native one.
  useEffect(() => {
    const element = svg.current!;
    const onWheel = (e: WheelEvent) => {
      e.preventDefault();
      zoomAt(Math.exp(-e.deltaY * (e.ctrlKey ? 0.01 : 0.0016)), toMap(e.clientX, e.clientY));
    };
    element.addEventListener('wheel', onWheel, { passive: false });
    return () => element.removeEventListener('wheel', onWheel);
  }, [toMap, zoomAt]);

  const focusOn = useCallback((x: number, y: number, k: number) => {
    setHover(null);
    setView(clamp({ k, x: map.width / 2 - x * k, y: map.height / 2 - y * k }));
  }, [clamp, map]);

  const openSection = (section: Section) => {
    const perUnit = width / map.width || 1;
    focusOn(section.labelX, section.labelY, Math.max(2, 1.15 / perUnit));
  };

  const onPointerDown = (e: PointerEvent) => {
    pointers.current.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (pointers.current.size === 1) dragged.current = false;
  };

  const onPointerMove = (e: PointerEvent) => {
    const previous = pointers.current.get(e.pointerId);
    if (!previous) return;
    const all = [...pointers.current.values()];
    if (all.length === 1) {
      if (!dragged.current && Math.hypot(e.clientX - previous.x, e.clientY - previous.y) < 6) return;
      if (!dragged.current) {
        dragged.current = true;
        svg.current?.setPointerCapture(e.pointerId);
      }
      const a = toMap(previous.x, previous.y);
      const b = toMap(e.clientX, e.clientY);
      setHover(null);
      setView((v) => clamp({ ...v, x: v.x + b.x - a.x, y: v.y + b.y - a.y }));
    } else if (all.length === 2) {
      dragged.current = true;
      const other = [...pointers.current.entries()].find(([id]) => id !== e.pointerId)![1];
      const before = Math.hypot(previous.x - other.x, previous.y - other.y);
      const after = Math.hypot(e.clientX - other.x, e.clientY - other.y);
      if (before > 0) zoomAt(after / before, toMap((e.clientX + other.x) / 2, (e.clientY + other.y) / 2));
    }
    pointers.current.set(e.pointerId, { x: e.clientX, y: e.clientY });
  };

  const onPointerEnd = (e: PointerEvent) => void pointers.current.delete(e.pointerId);

  const seatFrom = (target: EventTarget) => {
    const id = (target as Element).closest?.('[data-seat]')?.getAttribute('data-seat');
    return id ? seatById.get(Number(id)) : undefined;
  };

  const stateOf = (seat: Seat): SeatState => (selected.has(seat.id) ? 'selected' : (states.get(seat.id) ?? 'available'));

  const toggle = (seat: Seat) => {
    setCursor(seat.id);
    if (selected.has(seat.id) || selectable(states.get(seat.id) ?? 'available')) onToggle(seat);
  };

  const onClick = (e: React.MouseEvent) => {
    if (dragged.current) return;
    const seat = seatFrom(e.target);
    if (seat) return toggle(seat);
    const code = (e.target as Element).closest('[data-section]')?.getAttribute('data-section');
    const section = map.sections.find((s) => s.code === code);
    if (section && !showSeats) openSection(section);
  };

  const onKeyDown = (e: KeyboardEvent) => {
    const code = (e.target as Element).getAttribute('data-section-button');
    if (code && (e.key === 'Enter' || e.key === ' ')) {
      e.preventDefault();
      const section = map.sections.find((s) => s.code === code)!;
      openSection(section);
      const first = bySection.get(code)?.[0];
      if (first) {
        setCursor(first.id);
        focusSeat(first.id);
      }
      return;
    }
    const seat = seatFrom(e.target);
    if (!seat) return;
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      toggle(seat);
    } else if (e.key.startsWith('Arrow')) {
      e.preventDefault();
      const next = neighbour(map.seats, seat, e.key);
      if (next) {
        setCursor(next.id);
        focusSeat(next.id);
        if (view.k > 1) focusOn(next.x, next.y, view.k);
      }
    }
  };

  // Moves at once when the seat is on screen, so fast typing never acts on the previous seat.
  const focusSeat = (id: number) => {
    const move = () => svg.current?.querySelector<SVGGElement>(`[data-seat="${id}"]`)?.focus();
    move();
    requestAnimationFrame(move);
  };

  const onHover = (e: PointerEvent) => {
    if (e.pointerType !== 'mouse' || dragged.current) return;
    const seat = seatFrom(e.target);
    if (!seat) return setHover(null);
    const box = svg.current!.parentElement!.getBoundingClientRect();
    const dot = (e.target as Element).getBoundingClientRect();
    setHover({ seat, left: Math.min(box.width - 110, Math.max(110, dot.left + dot.width / 2 - box.left)), top: dot.top - box.top });
  };

  const tip = hover && { ...hover, state: stateOf(hover.seat), tier: prices.get(hover.seat.t) };

  return (
    <div className={cn('relative overflow-hidden select-none', className)}>
      <svg
        ref={svg}
        viewBox={`0 0 ${map.width} ${map.height}`}
        className="size-full touch-none"
        role="group"
        aria-label="Seat map. Use the arrow keys to move between seats and Enter to select."
        onPointerDown={onPointerDown}
        onPointerMove={onPointerMove}
        onPointerUp={onPointerEnd}
        onPointerCancel={onPointerEnd}
        onPointerOver={onHover}
        onPointerLeave={(e) => { setHover(null); if (!dragged.current) onPointerEnd(e); }}
        onClick={onClick}
        onKeyDown={onKeyDown}
      >
        <g style={{ transform: `translate(${view.x}px, ${view.y}px) scale(${view.k})`, transition: pointers.current.size ? undefined : 'transform 0.25s cubic-bezier(0.22,1,0.36,1)' }}>
          <path d={map.stage.path} fill="#262330" stroke="#5a5568" strokeWidth={1.5} strokeLinejoin="round" />
          <text x={map.stage.x} y={map.stage.y} textAnchor="middle" fill="#cfcbdb" fontSize={15} fontWeight={600} letterSpacing={3}>{map.stage.label}</text>
          {map.sections.map((section) => (
            <SectionView
              key={section.code}
              section={section}
              seats={bySection.get(section.code) ?? []}
              states={states}
              selected={selected}
              price={prices.get(section.tierRank)?.priceCents ?? 0}
              cursor={cursor}
              tierFilter={tierFilter}
              showSeats={showSeats}
            />
          ))}
        </g>
      </svg>

      {tip && (
        <div role="presentation" className="pointer-events-none absolute z-10 w-max -translate-x-1/2 -translate-y-[calc(100%+10px)] animate-fade rounded-md bg-white px-3 py-2 text-sm text-ink shadow-xl" style={{ left: tip.left, top: tip.top }}>
          <p className="font-semibold">{sectionNames.get(tip.seat.s)}</p>
          <p className="text-soft">Row {tip.seat.r}, seat {tip.seat.n}{tip.seat.a && ', wheelchair space'}</p>
          <p className="mt-0.5 font-semibold">{describe(tip.state, tip.tier?.priceCents ?? 0)}</p>
        </div>
      )}

      <div className="absolute right-3 bottom-3 flex flex-col overflow-hidden rounded-md border border-house-line bg-house-2 text-white sm:right-5 sm:bottom-5">
        <ZoomButton label="Zoom in" onClick={() => zoomAt(1.5, { x: map.width / 2, y: map.height / 2 })}><Plus /></ZoomButton>
        <ZoomButton label="Zoom out" onClick={() => zoomAt(1 / 1.5, { x: map.width / 2, y: map.height / 2 })}><Minus /></ZoomButton>
        <ZoomButton label="Show the whole venue" onClick={() => { setHover(null); setView(HOME); }}><Maximize2 /></ZoomButton>
      </div>
      {!showSeats && <p className="pointer-events-none absolute inset-x-0 top-3 text-center text-sm text-house-soft">Seats left in each section. Tap one to look closer.</p>}
      {overlay}
    </div>
  );
}

function ZoomButton({ label, onClick, children }: { label: string; onClick: () => void; children: ReactNode }) {
  return (
    <button type="button" aria-label={label} title={label} onClick={onClick} className="grid size-11 place-items-center border-house-line not-last:border-b hover:bg-house-line [&_svg]:size-4">
      {children}
    </button>
  );
}

const describe = (state: SeatState, price: number) =>
  ({ available: money(price), selected: `${money(price)}, selected`, held: 'On hold by someone else', booked: 'Sold', blocked: 'Not for sale' })[state];

function group(seats: Seat[]) {
  const sections = new Map<string, Seat[]>();
  seats.forEach((s) => sections.set(s.s, [...(sections.get(s.s) ?? []), s]));
  return sections;
}

const SectionView = memo(function SectionView({ section, seats, states, selected, price, cursor, tierFilter, showSeats }: {
  section: Section; seats: Seat[]; states: SeatStates; selected: ReadonlySet<number>; price: number; cursor: number; tierFilter: number | null; showSeats: boolean;
}) {
  if (!showSeats) {
    const free = seats.filter((s) => !states.has(s.id) && !selected.has(s.id)).length;
    const mine = seats.some((s) => selected.has(s.id));
    const dim = (tierFilter !== null && tierFilter !== section.tierRank) || free === 0;
    return (
      <g
        data-section={section.code}
        data-section-button={section.code}
        role="button"
        tabIndex={0}
        aria-label={`${section.name}, ${free} seats from ${money(price)}. Zoom in.`}
        className="cursor-pointer outline-none focus-visible:[&>path]:stroke-white"
        opacity={dim ? 0.3 : 1}
      >
        <path d={section.outline} fill={tierColor(section.tierRank)} stroke={mine ? '#fff' : 'transparent'} strokeWidth={mine ? 5 : 3} />
        <text x={section.labelX} y={section.labelY + 7} textAnchor="middle" fill="#17161c" fontSize={21} fontWeight={700}>{free}</text>
      </g>
    );
  }
  return (
    <g data-section={section.code}>
      <path d={section.outline} fill="#1c1a24" stroke="#34313f" strokeWidth={1} />
      {seats.map((seat) => (
        <SeatDot
          key={seat.id}
          seat={seat}
          state={selected.has(seat.id) ? 'selected' : (states.get(seat.id) ?? 'available')}
          dim={tierFilter !== null && tierFilter !== seat.t}
          sectionName={section.name}
          price={price}
          tabbable={cursor === seat.id}
        />
      ))}
    </g>
  );
});

const SeatDot = memo(function SeatDot({ seat, state, dim, sectionName, price, tabbable }: {
  seat: Seat; state: SeatState; dim: boolean; sectionName: string; price: number; tabbable: boolean;
}) {
  return (
    <g
      className="seat"
      data-seat={seat.id}
      data-tier={seat.t}
      data-state={state}
      data-dim={dim && state !== 'selected'}
      role="checkbox"
      aria-checked={state === 'selected'}
      aria-disabled={state !== 'available' && state !== 'selected'}
      aria-label={`${sectionName}, row ${seat.r}, seat ${seat.n}${seat.a ? ', wheelchair space' : ''}, ${describe(state, price)}`}
      tabIndex={tabbable ? 0 : -1}
    >
      <rect x={seat.x - 9.5} y={seat.y - 9.5} width={19} height={19} fill="transparent" />
      <circle className="focus" cx={seat.x} cy={seat.y} r={10.5} />
      <circle className="dot" cx={seat.x} cy={seat.y} r={state === 'selected' ? 8.5 : state === 'booked' ? 5 : 7} />
      {state === 'selected' && <path d={`M${seat.x - 3.4} ${+seat.y + 0.2} l2.400 2.500 l4.400 -5`} fill="none" stroke="#fff" strokeWidth={1.9} strokeLinecap="round" strokeLinejoin="round" />}
      {state === 'blocked' && <path d={`M${seat.x - 3.5} ${seat.y - 3.5} l7 7 m0 -7 l-7 7`} stroke="#5d5969" strokeWidth={1.6} strokeLinecap="round" />}
      {seat.a && state === 'available' && <circle cx={seat.x} cy={seat.y} r={3} fill="#15141b" />}
    </g>
  );
});
