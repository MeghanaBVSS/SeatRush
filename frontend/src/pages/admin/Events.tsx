import { useQuery } from '@tanstack/react-query';
import { Plus } from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { ErrorState, Skeleton } from '@/components/states';
import { EventStatusBadge } from '@/components/event-status';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/field';
import { api } from '@/lib/api';
import { useTitle } from '@/lib/useTitle';
import { count, dateShort, money } from '@/lib/utils';

export default function Events() {
  useTitle('Manage events');
  const [filter, setFilter] = useState('');
  const { data, error, refetch } = useQuery({ queryKey: ['admin', 'events'], queryFn: api.admin.events });
  const rows = data?.filter((e) => `${e.title} ${e.venueName} ${e.city}`.toLowerCase().includes(filter.toLowerCase()));
  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <h1 className="text-3xl font-extrabold sm:text-4xl">Events</h1>
        <div className="flex gap-2"><Input aria-label="Filter events" placeholder="Filter" className="w-40 sm:w-56" value={filter} onChange={(e) => setFilter(e.target.value)} /><Button asChild><Link to="/admin/events/new"><Plus />New event</Link></Button></div>
      </div>
      {error ? <div className="mt-8"><ErrorState error={error} retry={() => refetch()} /></div> : !rows ? <Skeleton className="mt-8 h-96" /> : (
        <div className="mt-8 overflow-x-auto rounded-lg border border-line bg-surface">
          <table className="w-full min-w-[760px] text-left text-[15px]">
            <thead className="text-sm text-soft"><tr>{['Event', 'Date', 'Status', 'Sold', 'Prices'].map((h) => <th key={h} scope="col" className="px-5 py-3 font-semibold">{h}</th>)}</tr></thead>
            <tbody>
              {rows.map((e) => {
                const sold = e.seatsTotal - e.seatsAvailable;
                return (
                  <tr key={e.id} className="border-t border-line hover:bg-paper">
                    <td className="px-5 py-3.5"><Link to={`/admin/events/${e.id}`} className="font-semibold underline-offset-4 hover:underline">{e.title}</Link><span className="block text-sm text-soft">{e.venueName}, {e.city}</span></td>
                    <td className="px-5 py-3.5 whitespace-nowrap">{dateShort(e.startsAt, e.timeZone)}</td>
                    <td className="px-5 py-3.5"><EventStatusBadge status={e.status} startsAt={e.startsAt} /></td>
                    <td className="tnum px-5 py-3.5 whitespace-nowrap">{count(sold)} of {count(e.seatsTotal)}</td>
                    <td className="tnum px-5 py-3.5 whitespace-nowrap">{money(e.minPriceCents)} to {money(e.maxPriceCents)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
          {rows.length === 0 && <p className="border-t border-line px-5 py-10 text-center text-soft">No events match “{filter}”.</p>}
        </div>
      )}
    </>
  );
}
