import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api } from './api';
import { applyChange, fromAvailability, type SeatStates } from './seats';

/** Seat states from the server, kept live by WebSocket. Every (re)connection starts from a fresh snapshot. */
export function useSeatStates(eventId: string | undefined) {
  const [states, setStates] = useState<SeatStates>(new Map());
  const [live, setLive] = useState(false);
  const snapshot = useQuery({
    queryKey: ['availability', eventId],
    queryFn: () => api.availability(eventId!),
    enabled: !!eventId,
    // The socket is the fast path. Polling covers networks that block WebSockets.
    refetchInterval: live ? 30_000 : 4_000,
    staleTime: 0,
  });
  const { data, refetch } = snapshot;

  useEffect(() => {
    if (data) setStates(fromAvailability(data));
  }, [data]);

  useEffect(() => {
    if (!eventId) return;
    let socket: WebSocket;
    let timer: number;
    let settle: number;
    let attempts = 0;
    let stopped = false;
    const connect = () => {
      const url = new URL(`/ws/events/${eventId}`, window.location.href);
      url.protocol = url.protocol.replace('http', 'ws');
      socket = new WebSocket(url);
      socket.onopen = () => {
        attempts = 0;
        setLive(true);
        void refetch();
        // Snapshots are cached briefly on the server, so a change just before connecting could be missing from the first one.
        window.clearTimeout(settle);
        settle = window.setTimeout(() => void refetch(), 1_500);
      };
      socket.onmessage = (message: MessageEvent<string>) => {
        const change = JSON.parse(message.data) as { seatIds: number[]; status: string };
        setStates((current) => applyChange(current, change.seatIds, change.status));
      };
      socket.onclose = () => {
        setLive(false);
        if (!stopped) timer = window.setTimeout(connect, Math.min(15_000, 1_000 * 2 ** attempts++) * (0.7 + Math.random() * 0.6));
      };
    };
    connect();
    return () => {
      stopped = true;
      window.clearTimeout(timer);
      window.clearTimeout(settle);
      socket.onclose = null;
      socket.close();
    };
  }, [eventId, refetch]);

  return { states, live, loading: snapshot.isPending, error: snapshot.error };
}
