import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { api } from './api';
import { useSession } from './session';

const KEY = ['favourites'];

export function useFavourites() {
  const { account } = useSession();
  const queries = useQueryClient();
  const { data = [] } = useQuery({ queryKey: [...KEY, account?.id], queryFn: api.favourites, enabled: !!account, staleTime: 60_000 });
  const change = useMutation({
    mutationFn: ({ id, on }: { id: string; on: boolean }) => api.setFavourite(id, on),
    // The heart answers at once and falls back if the server refuses.
    onMutate: ({ id, on }) => queries.setQueryData<string[]>([...KEY, account?.id], (ids = []) => (on ? [id, ...ids] : ids.filter((i) => i !== id))),
    onError: () => toast.error('That could not be saved. Please try again.'),
    onSettled: () => queries.invalidateQueries({ queryKey: KEY }),
  });
  return { signedIn: !!account, has: (id: string) => data.includes(id), toggle: (id: string) => change.mutate({ id, on: !data.includes(id) }) };
}
