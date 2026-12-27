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
