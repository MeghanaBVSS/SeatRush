import type { Availability, Seat, SeatState } from './types';

export type SeatStates = ReadonlyMap<number, SeatState>;

/** Seats missing from the map are available. */
export function fromAvailability(a: Availability): SeatStates {
  const states = new Map<number, SeatState>();
  a.held.forEach((id) => states.set(id, 'held'));
  a.booked.forEach((id) => states.set(id, 'booked'));
  a.blocked.forEach((id) => states.set(id, 'blocked'));
  return states;
}

export function applyChange(states: SeatStates, ids: number[], status: string): SeatStates {
  const next = new Map(states);
  ids.forEach((id) => (status === 'AVAILABLE' ? next.delete(id) : next.set(id, status.toLowerCase() as SeatState)));
  return next;
}

/**
 * Finds seats next to each other, in the best available tier first and then nearest the stage and the centre.
 * Falls back to the closest separate seats when no row has enough together.
 */
export function bestAvailable(seats: Seat[], states: SeatStates, wanted: number, tier: number | null, focus: { x: number; y: number }): Seat[] {
  const free = seats.filter((s) => !states.has(s.id) && !s.a && (tier === null || s.t === tier));
  const distance = (s: Seat) => Math.hypot(s.x - focus.x, s.y - focus.y);
  const rows = new Map<string, Seat[]>();
  free.forEach((s) => rows.set(`${s.s}/${s.r}`, [...(rows.get(`${s.s}/${s.r}`) ?? []), s]));

  let best: { group: Seat[]; score: number } | null = null;
  for (const row of rows.values()) {
    row.sort((a, b) => a.n - b.n);
    for (let i = 0; i + wanted <= row.length; i++) {
      const group = row.slice(i, i + wanted);
      if (group[wanted - 1].n - group[0].n !== wanted - 1) continue;
      const score = group[0].t * 10_000 + group.reduce((sum, s) => sum + distance(s), 0) / wanted;
      if (!best || score < best.score) best = { group, score };
    }
  }
  if (best) return best.group;
  return [...free].sort((a, b) => a.t - b.t || distance(a) - distance(b)).slice(0, wanted);
}

/** Nearest seat in an arrow direction, for keyboard movement across curved rows. */
export function neighbour(seats: Seat[], from: Seat, key: string): Seat | null {
  const [dx, dy] = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[key] ?? [0, 0];
  let best: Seat | null = null;
  let bestCost = Infinity;
  for (const s of seats) {
    const along = (s.x - from.x) * dx + (s.y - from.y) * dy;
    const across = Math.abs((s.x - from.x) * dy) + Math.abs((s.y - from.y) * dx);
    if (along < 4 || across > along * 1.2 + 10) continue;
    const cost = along + across * 2;
    if (cost < bestCost) {
      best = s;
      bestCost = cost;
    }
  }
  return best;
}
