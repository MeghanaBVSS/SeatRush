import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Bell, Heart, LayoutDashboard, LogOut, Menu, ScanLine, Search, Ticket, User, X } from 'lucide-react';
import { DropdownMenu, Popover } from 'radix-ui';
import { useEffect, useState } from 'react';
import { Link, NavLink, Outlet, ScrollRestoration, useLocation, useNavigate } from 'react-router-dom';
import { api } from '@/lib/api';
import { useSession } from '@/lib/session';
import { cn, stamp } from '@/lib/utils';
import { CATEGORY } from './event';
import { Button } from './ui/button';

export function Logo({ light }: { light?: boolean }) {
  return (
    <Link to="/" className={cn('flex items-center gap-2 text-[21px] font-semibold tracking-tight', light && 'text-ivory')} aria-label="SeatRush home">
      <svg viewBox="0 0 26 18" className="h-[18px] w-[26px]" aria-hidden>
        <path d="M0 0h26v5.600a3.400 3.400 0 0 0 0 6.800V18H0v-5.600a3.400 3.400 0 0 0 0-6.800z" fill="var(--color-accent)" />
        <path d="M9 4v10" stroke="var(--color-on-accent)" strokeWidth="2" strokeDasharray="2 2" />
      </svg>
      SeatRush
    </Link>
  );
}

const NAV = (Object.keys(CATEGORY) as (keyof typeof CATEGORY)[]).map((key) => ({ to: `/events?category=${key}`, key, label: CATEGORY[key] }));

export function Layout() {
  const { account, ready } = useSession();
  const [menu, setMenu] = useState(false);
  const location = useLocation();
  const active = location.pathname === '/events' ? new URLSearchParams(location.search).get('category') : null;
  useEffect(() => setMenu(false), [location]);

  return (
    <div className="flex min-h-dvh flex-col">
      <a href="#main" className="absolute left-4 z-50 -translate-y-20 rounded-md bg-accent px-4 py-2 font-semibold text-on-accent focus:translate-y-3">Skip to content</a>
      <header className="sticky top-0 z-40 border-b border-line bg-paper/92 backdrop-blur-md">
        <div className="shell flex h-16 items-center gap-8">
          <Logo />
          <nav aria-label="Categories" className="hidden gap-6 md:flex">
            {NAV.map((item) => (
              <Link key={item.key} to={item.to} aria-current={active === item.key ? 'page' : undefined} className="text-[15px] font-medium text-soft transition-colors hover:text-ink aria-[current=page]:text-ink">{item.label}</Link>
            ))}
          </nav>
          <div className="ml-auto flex items-center gap-1">
            <Button asChild variant="ghost" size="icon"><Link to="/events" aria-label="Search events"><Search /></Link></Button>
            {account && <Notifications />}
            {account ? <AccountMenu /> : ready && (
              <div className="hidden items-center gap-1 sm:flex">
                <Button asChild variant="ghost" size="sm"><Link to="/login">Sign in</Link></Button>
                <Button asChild variant="ink" size="sm"><Link to="/register">Create account</Link></Button>
              </div>
            )}
            <Button variant="ghost" size="icon" className="md:hidden" aria-label={menu ? 'Close menu' : 'Open menu'} aria-expanded={menu} onClick={() => setMenu(!menu)}>
              {menu ? <X /> : <Menu />}
            </Button>
          </div>
        </div>
        {menu && (
          <nav aria-label="Menu" className="shell animate-fade border-t border-line pt-2 pb-6 md:hidden">
            {NAV.map((item) => <Link key={item.key} to={item.to} className="block border-b border-line py-3.5 font-display text-3xl">{item.label}</Link>)}
            {!account && (
              <div className="mt-5 grid grid-cols-2 gap-3">
                <Button asChild variant="outline"><Link to="/login">Sign in</Link></Button>
                <Button asChild variant="ink"><Link to="/register">Create account</Link></Button>
              </div>
            )}
          </nav>
        )}
      </header>
      <main id="main" className="flex-1"><Outlet /></main>
      <footer className="mt-24 border-t border-line">
        <div className="shell flex flex-col gap-6 py-10 text-sm text-soft sm:flex-row sm:items-end sm:justify-between">
          <div>
            <Logo />
            <p className="mt-3 max-w-md">A demonstration project. Events, performers and venues are fictional, and payments run in test mode.</p>
          </div>
          <nav aria-label="Footer" className="flex flex-wrap gap-x-6 gap-y-2">
            <Link to="/credits" className="underline-offset-4 hover:text-ink hover:underline">Photo credits</Link>
            <a href="/api/docs" className="underline-offset-4 hover:text-ink hover:underline">API reference</a>
          </nav>
        </div>
      </footer>
      <ScrollRestoration />
    </div>
  );
}

function AccountMenu() {
  const { account } = useSession();
  const navigate = useNavigate();
  const item = 'flex cursor-pointer items-center gap-2.5 rounded-sm px-3 py-2.5 text-[15px] outline-none data-highlighted:bg-sand [&_svg]:size-4 [&_svg]:text-soft';
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger className="ml-1 grid size-9 place-items-center rounded-full bg-ink text-sm font-semibold text-paper" aria-label={`Account menu for ${account!.fullName}`}>
        {account!.fullName.charAt(0).toUpperCase()}
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={8} className="z-50 w-60 animate-fade rounded-md border border-line bg-surface p-1.5 text-ink shadow-xl">
          <p className="truncate px-3 pt-2 font-semibold">{account!.fullName}</p>
          <p className="truncate px-3 pb-2.5 text-sm text-soft">{account!.email}</p>
          <DropdownMenu.Item asChild><Link to="/account" className={item}><Ticket />My tickets</Link></DropdownMenu.Item>
          <DropdownMenu.Item asChild><Link to="/account?tab=saved" className={item}><Heart />Saved events</Link></DropdownMenu.Item>
          <DropdownMenu.Item asChild><Link to="/account?tab=profile" className={item}><User />Profile</Link></DropdownMenu.Item>
          {account!.gate && <DropdownMenu.Item asChild><Link to="/gate" className={item}><ScanLine />Door scanner</Link></DropdownMenu.Item>}
          {account!.role === 'ADMIN' && <DropdownMenu.Item asChild><Link to="/admin" className={item}><LayoutDashboard />Admin console</Link></DropdownMenu.Item>}
          <DropdownMenu.Separator className="my-1.5 h-px bg-line" />
          <DropdownMenu.Item className={item} onSelect={() => void api.logout().catch(() => null).then(() => navigate('/'))}><LogOut />Sign out</DropdownMenu.Item>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}

function Notifications() {
  const queries = useQueryClient();
  const { data = [] } = useQuery({ queryKey: ['notifications'], queryFn: api.notifications, refetchInterval: 30_000 });
  const markRead = useMutation({ mutationFn: api.markNotificationsRead, onSuccess: () => queries.invalidateQueries({ queryKey: ['notifications'] }) });
  const unread = data.filter((n) => !n.readAt).length;
  return (
    <Popover.Root onOpenChange={(open) => { if (!open && unread) markRead.mutate(); }}>
      <Popover.Trigger asChild>
        <Button variant="ghost" size="icon" className="relative" aria-label={unread ? `Notifications, ${unread} unread` : 'Notifications'}>
          <Bell />
          {unread > 0 && <span className="absolute top-1.5 right-1.5 size-2.5 rounded-full border-2 border-paper bg-accent" />}
        </Button>
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content align="end" sideOffset={8} className="z-50 max-h-[70dvh] w-[min(23rem,calc(100vw-2rem))] animate-fade overflow-y-auto rounded-md border border-line bg-surface text-ink shadow-xl">
          <h2 className="border-b border-line px-4 py-3 text-xl">Notifications</h2>
          {data.length === 0 && <p className="px-4 py-8 text-center text-[15px] text-soft">Booking updates will show up here.</p>}
          {data.map((n) => {
            const body = (
              <>
                <span className="flex items-baseline justify-between gap-3"><span className="font-semibold">{n.title}</span>{!n.readAt && <span className="size-2 shrink-0 rounded-full bg-accent" aria-label="Unread" />}</span>
                <span className="mt-0.5 block text-sm text-soft">{n.body}</span>
                <span className="mt-1 block text-[13px] text-soft">{stamp(n.createdAt)}</span>
              </>
            );
            return n.link
              ? <Popover.Close asChild key={n.id}><Link to={n.link} className="block border-b border-line px-4 py-3 last:border-0 hover:bg-paper">{body}</Link></Popover.Close>
              : <div key={n.id} className="border-b border-line px-4 py-3 last:border-0">{body}</div>;
          })}
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}

export function AdminLayout() {
  // Set on the document, because menus and dialogs are rendered outside this component.
  useEffect(() => {
    document.documentElement.dataset.theme = 'ivory';
    return () => void delete document.documentElement.dataset.theme;
  }, []);
  const tab = 'border-b-2 border-transparent py-4 text-[15px] font-semibold text-soft hover:text-ink aria-[current=page]:border-accent aria-[current=page]:text-ink';
  return (
    <div className="min-h-dvh">
      <header className="border-b border-line bg-surface">
        <div className="shell flex h-16 items-center justify-between"><Logo /><AccountMenu /></div>
        <nav aria-label="Admin" className="shell -mb-px flex gap-7 overflow-x-auto">
          <NavLink end to="/admin" className={tab}>Overview</NavLink>
          <NavLink to="/admin/events" className={tab}>Events</NavLink>
          <NavLink to="/admin/venues" className={tab}>Venues</NavLink>
          <NavLink to="/admin/lab" className={tab}>Lab</NavLink>
          <NavLink to="/admin/reliability" className={tab}>Reliability</NavLink>
          <NavLink to="/admin/history" className={tab}>History</NavLink>
        </nav>
      </header>
      <main id="main" className="shell py-8"><Outlet /></main>
      <ScrollRestoration />
    </div>
  );
}
