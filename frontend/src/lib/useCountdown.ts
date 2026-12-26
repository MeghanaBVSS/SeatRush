import { useEffect, useState } from 'react';

/** Counts down from the server's remaining time with a monotonic clock, so the device's date does not matter. */
export function useCountdown(remainingMs: number | undefined, receivedAt: number) {
  const [now, setNow] = useState(() => performance.now());
  useEffect(() => {
    if (remainingMs === undefined) return;
    const timer = window.setInterval(() => setNow(performance.now()), 250);
    return () => window.clearInterval(timer);
  }, [remainingMs]);
  if (remainingMs === undefined) return undefined;
  return Math.max(0, remainingMs - Math.max(0, now - receivedAt));
}
