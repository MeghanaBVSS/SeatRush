import { useInfiniteQuery } from '@tanstack/react-query';
import { EmptyState, ErrorState, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { api } from '@/lib/api';
import type { AuditEntry } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { money } from '@/lib/utils';

const words = (action: string) => {
  const spaced = action.replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase();
  return spaced.charAt(0).toUpperCase() + spaced.slice(1);
};

function detail({ details: d }: AuditEntry) {
  const cents = d.totalCents ?? d.amountCents ?? d.priceCents;
  return [d.eventTitle ?? d.title ?? d.tier, typeof cents === 'number' && money(cents), d.reason, d.from && `${String(d.from)} to ${String(d.to)}`, typeof d.seats === 'number' && `${d.seats} seats`].filter(Boolean).join(', ');
}

export default function History() {
  useTitle('History');
  const q = useInfiniteQuery({
    queryKey: ['admin', 'audit'],
    queryFn: ({ pageParam }) => api.admin.audit(pageParam),
    initialPageParam: undefined as number | undefined,
    getNextPageParam: (last) => (last.length === 40 ? last.at(-1)!.id : undefined),
  });
  const rows = q.data?.pages.flat() ?? [];
  return (
    <>
      <h1 className="text-3xl font-extrabold sm:text-4xl">History</h1>
      <p className="mt-2 max-w-2xl text-soft">Every booking, payment, refund and expiry, plus changes made by administrators. Entries are never edited.</p>
      <div className="mt-8">
        {q.error ? <ErrorState error={q.error} retry={() => q.refetch()} /> : q.isPending ? <Skeleton className="h-96" /> : rows.length === 0 ? <EmptyState title="Nothing has happened yet">Bookings and changes will be listed here as they happen.</EmptyState> : (
          <div className="overflow-x-auto rounded-lg border border-line bg-surface">
            <table className="w-full min-w-[720px] text-left text-[15px]">
              <thead className="text-sm text-soft"><tr>{['When', 'What', 'Subject', 'Details', 'By'].map((h) => <th key={h} scope="col" className="px-5 py-3 font-semibold">{h}</th>)}</tr></thead>
              <tbody>{rows.map((r) => (
                <tr key={r.id} className="border-t border-line align-top">
                  <td className="tnum px-5 py-3 whitespace-nowrap text-soft">{new Date(r.occurredAt).toLocaleString('en-US', { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit', second: '2-digit' })}</td>
                  <td className="px-5 py-3 font-semibold whitespace-nowrap">{words(r.action)}</td>
                  <td className="px-5 py-3"><span className="block max-w-44 truncate" title={r.subject}>{r.subject}</span></td>
                  <td className="px-5 py-3 text-soft">{detail(r)}</td>
                  <td className="px-5 py-3 text-soft">{r.actor.startsWith('admin') ? 'Admin' : 'System'}</td>
                </tr>
              ))}</tbody>
            </table>
          </div>
        )}
        {q.hasNextPage && <Button variant="outline" className="mt-6" busy={q.isFetchingNextPage} onClick={() => q.fetchNextPage()}>Show older entries</Button>}
      </div>
    </>
  );
}
