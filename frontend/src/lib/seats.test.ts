import { describe, expect, it } from 'vitest';
import { applyChange, fromAvailability, neighbour } from './seats';
import type { Seat } from './types';

const row = (r: string, y: number, t: number, first = 1): Seat[] =>
  Array.from({ length: 6 }, (_, i) => ({ id: first + i, s: 'A', r, n: i + 1, x: 100 + i * 20, y, t, a: false }));
const seats = [...row('A', 100, 1), ...row('B', 120, 2, 11)];

describe('seat states', () => {
  it('starts from a snapshot and applies live changes without touching the original', () => {
    const states = fromAvailability({ held: [1], booked: [2], blocked: [3], available: 9 });
    const next = applyChange(states, [1, 4], 'BOOKED');
    expect([states.get(1), next.get(1), next.get(4), next.get(3)]).toEqual(['held', 'booked', 'booked', 'blocked']);
    expect(applyChange(next, [1], 'AVAILABLE').has(1)).toBe(false);
  });
});

describe('keyboard movement', () => {
  it('moves along a row, between rows, and stops at the edge', () => {
    expect(neighbour(seats, seats[2], 'ArrowRight')?.id).toBe(4);
    expect(neighbour(seats, seats[2], 'ArrowDown')?.id).toBe(13);
    expect(neighbour(seats, seats[0], 'ArrowLeft')).toBeNull();
  });
});
