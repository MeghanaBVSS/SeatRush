import { save } from './api';

const utc = (date: Date) => date.toISOString().replace(/[-:]|\.\d{3}/g, '');
const escape = (text: string) => text.replace(/[\\;,]/g, '\\$&').replace(/\n/g, '\\n');

export function calendarFile(e: { title: string; startsAt: string; minutes: number; place: string; url: string }, now = new Date()) {
  const start = new Date(e.startsAt);
  return ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//SeatRush//EN', 'BEGIN:VEVENT', `UID:${utc(start)}-${encodeURIComponent(e.url)}`, `DTSTAMP:${utc(now)}`,
    `DTSTART:${utc(start)}`, `DTEND:${utc(new Date(+start + e.minutes * 60_000))}`, `SUMMARY:${escape(e.title)}`, `LOCATION:${escape(e.place)}`,
    `URL:${e.url}`, 'END:VEVENT', 'END:VCALENDAR', ''].join('\r\n');
}

export const addToCalendar = (e: Parameters<typeof calendarFile>[0]) => save(new Blob([calendarFile(e)], { type: 'text/calendar' }), 'seatrush-event.ics');
