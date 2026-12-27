import { useMutation, useQuery } from '@tanstack/react-query';
import { ArrowRight } from 'lucide-react';
import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { toast } from 'sonner';
import { BookingStatus } from '@/components/booking-status';
import { EventCard, EventImage } from '@/components/event';
import { EmptyState, ErrorState, InlineError, Skeleton } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Field, Input } from '@/components/ui/field';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { api } from '@/lib/api';
import { useSession } from '@/lib/session';
import type { BookingSummary } from '@/lib/types';
import { useTitle } from '@/lib/useTitle';
import { dateShort, money, plural, time } from '@/lib/utils';

export default function Account() {
  useTitle('My tickets');
  const { account } = useSession();
  const [params, setParams] = useSearchParams();
  const tab = params.get('tab') ?? 'upcoming';
  const bookings = useQuery({ queryKey: ['bookings'], queryFn: api.bookings });
  const received = useQuery({ queryKey: ['received'], queryFn: api.receivedTickets });
  const saved = useQuery({ queryKey: ['favourites', 'events'], queryFn: api.favouriteEvents, enabled: tab === 'saved' });
  const now = Date.now();
  const all = bookings.data ?? [];
  const upcoming = all.filter((b) => b.status === 'CONFIRMED' && +new Date(b.startsAt) > now).sort((a, b) => a.startsAt.localeCompare(b.startsAt));
  const past = all.filter((b) => !upcoming.includes(b));

  const list = (items: BookingSummary[], empty: { title: string; text: string }) =>
    bookings.error ? <ErrorState error={bookings.error} retry={() => bookings.refetch()} />
      : bookings.isPending ? <div className="grid gap-4">{[0, 1].map((i) => <Skeleton key={i} className="h-32" />)}</div>
        : items.length === 0 ? <EmptyState title={empty.title} action={<Button asChild><Link to="/events">Browse events</Link></Button>}>{empty.text}</EmptyState>
          : <ul>{items.map((b) => <Row key={b.id} booking={b} />)}</ul>;

  return (
    <div className="shell pt-10">
      <h1 className="text-4xl font-medium sm:text-6xl">Hello, {account!.fullName.split(' ')[0]}</h1>
      <Tabs value={tab} onValueChange={(t) => setParams(t === 'upcoming' ? {} : { tab: t }, { replace: true })} className="mt-8">
        <TabsList><TabsTrigger value="upcoming">Upcoming{upcoming.length > 0 && ` (${upcoming.length})`}</TabsTrigger>{!!received.data?.length && <TabsTrigger value="received">Sent to you ({received.data.length})</TabsTrigger>}<TabsTrigger value="saved">Saved</TabsTrigger><TabsTrigger value="history">History</TabsTrigger><TabsTrigger value="profile">Profile</TabsTrigger></TabsList>
        <TabsContent value="upcoming" className="pt-6 outline-none">{list(upcoming, { title: 'No plans yet', text: 'When you book tickets, they appear here with their entry codes.' })}</TabsContent>
        <TabsContent value="received" className="pt-6 outline-none">
          <ul>
            {received.data?.map(({ ticket: t, event: e }) => (
              <li key={t.id}>
                <Link to={`/tickets/${t.id}`} className="group flex items-center justify-between gap-6 border-b border-line py-5">
                  <span className="min-w-0"><span className="block text-sm font-semibold text-accent-text">{dateShort(e.startsAt, e.timeZone)}, {time(e.startsAt, e.timeZone)}</span><span className="mt-1 block font-display text-2xl leading-tight decoration-1 underline-offset-4 group-hover:underline">{e.eventTitle}</span><span className="mt-1 block text-soft">{t.section}, row {t.row}, seat {t.number}</span></span>
                  <ArrowRight className="size-5 shrink-0 text-soft" aria-hidden />
                </Link>
              </li>
            ))}
          </ul>
        </TabsContent>
        <TabsContent value="saved" className="pt-8 outline-none">
          {saved.error ? <ErrorState error={saved.error} retry={() => saved.refetch()} /> : saved.isPending ? <Skeleton className="h-72" />
            : saved.data.items.length === 0 ? <EmptyState title="Nothing saved" action={<Button asChild><Link to="/events">Browse events</Link></Button>}>Tap the heart on an event to keep it here.</EmptyState>
              : <div className="grid gap-x-6 gap-y-10 sm:grid-cols-2 lg:grid-cols-3">{saved.data.items.map((e) => <EventCard key={e.id} event={e} />)}</div>}
        </TabsContent>
        <TabsContent value="history" className="pt-6 outline-none">{list(past, { title: 'Nothing here yet', text: 'Past events and cancelled bookings are kept here.' })}</TabsContent>
        <TabsContent value="profile" className="pt-8 outline-none"><Profile /></TabsContent>
      </Tabs>
    </div>
  );
}

function Row({ booking: b }: { booking: BookingSummary }) {
  return (
    <li>
      <Link to={`/account/bookings/${b.id}`} className="group grid grid-cols-[5.500rem_1fr] items-center gap-4 border-b border-line py-5 sm:grid-cols-[11rem_1fr_auto] sm:gap-7">
        <EventImage image={b.imageKey} className={`aspect-square w-full rounded-md sm:aspect-[16/10] ${b.status === 'CONFIRMED' ? '' : 'grayscale'}`} />
        <div className="min-w-0">
          <p className="text-sm font-semibold text-accent-text">{dateShort(b.startsAt, b.timeZone)}, {time(b.startsAt, b.timeZone)}</p>
          <h2 className="mt-0.5 text-xl leading-tight font-medium decoration-2 underline-offset-4 group-hover:underline sm:text-2xl">{b.eventTitle}</h2>
          <p className="mt-1 text-[15px] text-soft">{b.venueName}, {b.city}</p>
          <p className="mt-2 flex flex-wrap items-center gap-3 text-[15px]"><BookingStatus status={b.status} />{plural(b.seatCount, 'ticket')}, {money(b.totalCents)}</p>
        </div>
        <ArrowRight className="size-5 text-soft transition-transform group-hover:translate-x-1 max-sm:hidden" aria-hidden />
      </Link>
    </li>
  );
}

function Profile() {
  const { account } = useSession();
  const [name, setName] = useState(account!.fullName);
  const save = useMutation({
    mutationFn: () => api.rename(name),
    onSuccess: () => { toast.success('Profile saved'); },
  });
  return (
    <form className="grid max-w-md gap-5" onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
      <Field label="Name">{(p) => <Input {...p} required maxLength={80} autoComplete="name" value={name} onChange={(e) => setName(e.target.value)} />}</Field>
      <Field label="Email" hint="Your email is your sign-in and cannot be changed here.">{(p) => <Input {...p} value={account!.email} readOnly className="bg-sand" />}</Field>
      {save.error && <InlineError>{save.error.message}</InlineError>}
      <Button type="submit" variant="ink" className="justify-self-start" busy={save.isPending} disabled={!name.trim() || name === account!.fullName}>Save changes</Button>
    </form>
  );
}
