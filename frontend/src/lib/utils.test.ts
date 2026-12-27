import { uuid } from './utils';
import { describe, expect, it } from 'vitest';
import { safeNext } from '@/pages/SignIn';
import { clock, dateShort, money, plural, time, wait } from './utils';

describe('formatting', () => {
  it('shows money without needless cents', () => expect([money(4500), money(4550)]).toEqual(['$45', '$45.50']));
  it('counts down in whole seconds and never below zero', () => expect([clock(300_000), clock(59_400), clock(-5)]).toEqual(['5:00', '1:00', '0:00']));
  it('uses the venue clock, including the date it falls on there', () => {
    const start = '2027-01-30T01:00:00Z';
    expect([dateShort(start, 'America/New_York'), time(start, 'America/New_York')]).toEqual(['Fri, Jan 29', '8:00 PM EST'].map((s) => expect.stringMatching(s.replace(' PM', '\\sPM'))));
    expect(time(start, 'America/Chicago')).toMatch(/^7:00\sPM CST$/);
  });
  it('words waits and counts', () => {
    expect([wait(4), wait(42), wait(200)]).toEqual(['a few seconds', 'about 50 seconds', 'about 4 minutes']);
    expect([plural(1, 'seat'), plural(1200, 'seat')]).toEqual(['1 seat', '1,200 seats']);
  });
});

describe('returning after sign-in', () => {
  it.each(['https://evil.example', '//evil.example', '/\\evil.example', 'javascript:alert(1)', null])('ignores %s', (next) => expect(safeNext(next)).toBe('/'));
  it('keeps pages on this site', () => expect(safeNext('/events/nova-reyes/seats?x=1')).toBe('/events/nova-reyes/seats?x=1'));
});

it('makes valid ids on pages without a secure context', () => {
  const original = crypto.randomUUID;
  Object.defineProperty(crypto, 'randomUUID', { value: undefined, configurable: true });
  try {
    expect(uuid()).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
  } finally {
    Object.defineProperty(crypto, 'randomUUID', { value: original, configurable: true });
  }
});
