import { fireEvent, render, screen } from '@testing-library/react';
import { beforeAll, describe, expect, it, vi } from 'vitest';
import type { SeatMap as MapData } from '@/lib/types';
import { SeatMap } from './seat-map';

const map: MapData = {
  eventId: 'e', width: 100, height: 100, stage: { path: 'M0 0 H10', label: 'STAGE', x: 5, y: 5 },
  sections: [{ code: 'A', name: 'Front', tierRank: 1, outline: 'M0 0 H50 V50 Z', labelX: 25, labelY: 25 }],
  seats: [1, 2, 3].map((n) => ({ id: n, s: 'A', r: 'A', n, x: n * 20, y: 40, t: 1, a: n === 3 })),
  tiers: [{ id: 't', name: 'Premium', rank: 1, priceCents: 9000, basePriceCents: 5000, available: 2 }],
};
let width = 600;

beforeAll(() => {
  vi.stubGlobal('ResizeObserver', class {
    constructor(private readonly report: (entries: { contentRect: { width: number; height: number } }[]) => void) {}
    observe() { this.report([{ contentRect: { width, height: width } }]); }
    disconnect() {}
  });
});

describe('seat map', () => {
  it('describes every seat and only lets free seats be chosen', () => {
    width = 600;
    const choose = vi.fn();
    render(<SeatMap map={map} states={new Map([[2, 'held']])} selected={new Set([3])} onToggle={choose} />);
    expect(screen.getByRole('checkbox', { name: 'Front, row A, seat 3, wheelchair space, $90, selected' })).toBeChecked();
    fireEvent.click(screen.getByRole('checkbox', { name: 'Front, row A, seat 2, On hold by someone else' }));
    expect(choose).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('checkbox', { name: 'Front, row A, seat 1, $90' }));
    fireEvent.keyDown(screen.getByRole('checkbox', { name: /seat 3/ }), { key: 'Enter' });
    expect(choose.mock.calls.map(([s]) => s.id)).toEqual([1, 3]);
  });

  it('shows whole sections when seats would be too small to tap, then zooms in', () => {
    width = 50;
    render(<SeatMap map={map} states={new Map([[2, 'booked']])} selected={new Set()} onToggle={vi.fn()} />);
    expect(screen.queryByRole('checkbox')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Front, 2 seats from $90. Zoom in.' }));
    expect(screen.getAllByRole('checkbox')).toHaveLength(3);
  });
});
