import { useEffect } from 'react';

export function useTitle(title?: string) {
  useEffect(() => {
    document.title = title ? `${title} | SeatRush` : 'SeatRush: tickets for concerts, sport, film and live events';
  }, [title]);
}
