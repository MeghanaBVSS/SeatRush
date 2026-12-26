import { describe, expect, it } from 'vitest';
import { applyChange, bestAvailable, fromAvailability, neighbour } from './seats';
import type { Seat } from './types';

const row = (r: string, y: number, t: number, first = 1): Seat[] =>
  Array.from({ length: 6 }, (_, i) => ({ id: first + i, s: 'A', r, n: i + 1, x: 100 + i * 20, y, t, a: false }));
const seats = [...row('A', 100, 1), ...row('B', 120, 2, 11)];
const stage = { x: 150, y: 0 };
const ids = (found: Seat[]) => found.map((s) => s.id);

describe('seat states', () => {
  it('starts from a snapshot and applies live changes without touching the original', () => {
    const states = fromAvailability({ held: [1], booked: [2], blocked: [3], available: 9 });
    const next = applyChange(states, [1, 4], 'BOOKED');
    expect([states.get(1), next.get(1), next.get(4), next.get(3)]).toEqual(['held', 'booked', 'booked', 'blocked']);
    expect(applyChange(next, [1], 'AVAILABLE').has(1)).toBe(false);
  });
});

describe('best available', () => {
  it('chooses neighbouring seats in the best tier, nearest the centre', () => {
    expect(ids(bestAvailable(seats, new Map(), 2, null, stage))).toEqual([3, 4]);
  });
  it('does not leave a gap when a taken seat splits the row', () => {
    const states = new Map([[3, 'booked'], [4, 'held']] as const);
    expect(ids(bestAvailable(seats, states, 3, null, stage))).toEqual([12, 13, 14]);
  });
  it('respects the chosen price and never hands out wheelchair spaces', () => {
    const accessible = seats.map((s) => (s.id === 13 ? { ...s, a: true } : s));
    expect(ids(bestAvailable(accessible, new Map(), 2, 2, stage))).toEqual([14, 15]);
  });
  it('falls back to separate seats, and to fewer when too few are left', () => {
    const taken = new Map([2, 4, 6, 11, 12, 13, 14, 15, 16].map((id) => [id, 'booked'] as const));
    expect(ids(bestAvailable(seats, taken, 3, null, stage)).sort()).toEqual([1, 3, 5]);
    expect(bestAvailable(seats, taken, 5, null, stage)).toHaveLength(3);
  });
});

describe('keyboard movement', () => {
  it('moves along a row, between rows, and stops at the edge', () => {
    expect(neighbour(seats, seats[2], 'ArrowRight')?.id).toBe(4);
    expect(neighbour(seats, seats[2], 'ArrowDown')?.id).toBe(13);
    expect(neighbour(seats, seats[0], 'ArrowLeft')).toBeNull();
  });
});
