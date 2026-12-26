import { clsx, type ClassValue } from 'clsx';
import { twMerge } from 'tailwind-merge';

export const cn = (...inputs: ClassValue[]) => twMerge(clsx(inputs));

const whole = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', maximumFractionDigits: 0 });
const exact = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });

export const money = (cents: number) => (cents % 100 === 0 ? whole : exact).format(cents / 100);
export const count = (n: number) => n.toLocaleString('en-US');
export const plural = (n: number, one: string, many = `${one}s`) => `${count(n)} ${n === 1 ? one : many}`;

const format = (options: Intl.DateTimeFormatOptions) => (iso: string, timeZone: string) =>
  new Intl.DateTimeFormat('en-US', { timeZone, ...options }).format(new Date(iso));

/** Event times are always shown on the venue's clock, wherever the reader is. */
export const dateLong = format({ weekday: 'long', month: 'long', day: 'numeric', year: 'numeric' });
export const dateShort = format({ weekday: 'short', month: 'short', day: 'numeric' });
export const time = format({ hour: 'numeric', minute: '2-digit', timeZoneName: 'short' });
export const month = format({ month: 'short' });
export const day = format({ day: 'numeric' });
export const weekday = format({ weekday: 'short' });
export const stamp = (iso: string) =>
  new Intl.DateTimeFormat('en-US', { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' }).format(new Date(iso));

export function clock(ms: number) {
  const total = Math.max(0, Math.ceil(ms / 1000));
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, '0')}`;
}

export function wait(seconds: number) {
  if (seconds < 10) return 'a few seconds';
  if (seconds < 90) return `about ${Math.ceil(seconds / 10) * 10} seconds`;
  return `about ${Math.ceil(seconds / 60)} minutes`;
}
