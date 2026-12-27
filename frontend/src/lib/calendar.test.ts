import { expect, it } from 'vitest';
import { calendarFile } from './calendar';

it('writes a calendar entry in UTC with escaped text', () => {
  const file = calendarFile({ title: 'Night, One', startsAt: '2027-02-03T19:30:00Z', minutes: 90, place: 'Hall; City', url: 'https://x.test/e' }, new Date('2026-12-27T00:00:00Z'));
  expect(file).toContain('DTSTART:20270203T193000Z\r\nDTEND:20270203T210000Z');
  expect(file).toContain('SUMMARY:Night\\, One');
  expect(file).toContain('LOCATION:Hall\\; City');
});
