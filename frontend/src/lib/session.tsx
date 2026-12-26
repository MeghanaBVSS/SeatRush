import { useQueryClient } from '@tanstack/react-query';
import { createContext, use, useEffect, useMemo, useState, type ReactNode } from 'react';
import { onAccountChange, restoreSession } from './api';
import type { Account } from './types';

interface SessionState { account: Account | null; ready: boolean }
const SessionContext = createContext<SessionState>({ account: null, ready: false });

export function SessionProvider({ children }: { children: ReactNode }) {
  const [account, setAccount] = useState<Account | null>(null);
  const [ready, setReady] = useState(false);
  const queries = useQueryClient();

  useEffect(() => {
    const stop = onAccountChange((next) => {
      setAccount((previous) => {
        if (previous && previous.id !== next?.id) queries.clear(); // never show one person's data to another
        return next;
      });
    });
    restoreSession().catch(() => null).finally(() => setReady(true));
    return stop;
  }, [queries]);

  const value = useMemo(() => ({ account, ready }), [account, ready]);
  return <SessionContext value={value}>{children}</SessionContext>;
}

export const useSession = () => use(SessionContext);
