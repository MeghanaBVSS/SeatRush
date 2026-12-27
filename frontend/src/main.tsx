import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { lazy, StrictMode, Suspense, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter, Navigate, RouterProvider, useLocation } from 'react-router-dom';
import { Toaster } from 'sonner';
import { AdminLayout, Layout } from './components/layout';
import { Skeleton } from './components/states';
import './index.css';
import { ApiError } from './lib/api';
import { SessionProvider, useSession } from './lib/session';
import Account from './pages/Account';
import Booking from './pages/Booking';
import Checkout from './pages/Checkout';
import Credits from './pages/Credits';
import Discover from './pages/Discover';
import EventDetail from './pages/EventDetail';
import Home from './pages/Home';
import NotFound from './pages/NotFound';
import PaymentResult from './pages/PaymentResult';
import SeatSelection from './pages/SeatSelection';
import SignIn from './pages/SignIn';
import TicketCheck from './pages/TicketCheck';
import ReceivedTicket from './pages/ReceivedTicket';
import AcceptTransfer from './pages/AcceptTransfer';
import WaitingRoom from './pages/WaitingRoom';

const Gate = lazy(() => import('./pages/Gate'));
const Overview = lazy(() => import('./pages/admin/Overview'));
const Events = lazy(() => import('./pages/admin/Events'));
const EventEditor = lazy(() => import('./pages/admin/EventEditor'));
const Venues = lazy(() => import('./pages/admin/Venues'));
const VenueBuilder = lazy(() => import('./pages/admin/VenueBuilder'));
const Lab = lazy(() => import('./pages/admin/Lab'));
const Reliability = lazy(() => import('./pages/admin/Reliability'));
const History = lazy(() => import('./pages/admin/History'));

const queries = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 15_000,
      retry: (failures, error) => failures < 2 && (!(error instanceof ApiError) || error.status === 0 || error.status >= 500),
    },
  },
});

const Loading = () => <div className="shell py-16"><Skeleton className="h-10 w-64" /><Skeleton className="mt-6 h-72 w-full" /></div>;

/** Only for navigation. Every permission is enforced again by the API. */
function Guard({ admin, children }: { admin?: boolean; children: ReactNode }) {
  const { account, ready } = useSession();
  const location = useLocation();
  if (!ready) return <Loading />;
  if (!account) return <Navigate to={`/login?next=${encodeURIComponent(location.pathname + location.search)}`} replace />;
  if (admin && account.role !== 'ADMIN') return <Navigate to="/" replace />;
  return <Suspense fallback={<Loading />}>{children}</Suspense>;
}

const router = createBrowserRouter([
  {
    element: <Layout />,
    children: [
      { path: '/', element: <Home /> },
      { path: '/events', element: <Discover /> },
      { path: '/events/:slug', element: <EventDetail /> },
      { path: '/checkout/:id', element: <Guard><Checkout /></Guard> },
      { path: '/payments/:id', element: <Guard><PaymentResult /></Guard> },
      { path: '/account', element: <Guard><Account /></Guard> },
      { path: '/account/bookings/:id', element: <Guard><Booking /></Guard> },
      { path: '/tickets/accept', element: <AcceptTransfer /> },
      { path: '/tickets/:id', element: <Guard><ReceivedTicket /></Guard> },
      { path: '/t', element: <TicketCheck /> },
      { path: '/login', element: <SignIn mode="login" /> },
      { path: '/register', element: <SignIn mode="register" /> },
      { path: '/credits', element: <Credits /> },
      { path: '*', element: <NotFound /> },
    ],
  },
  { path: '/events/:slug/queue', element: <Guard><WaitingRoom /></Guard> },
  { path: '/events/:slug/seats', element: <Guard><SeatSelection /></Guard> },
  { path: '/gate', element: <Guard><Gate /></Guard> },
  {
    path: '/admin',
    element: <Guard admin><AdminLayout /></Guard>,
    children: [
      { index: true, element: <Overview /> },
      { path: 'events', element: <Events /> },
      { path: 'events/new', element: <EventEditor /> },
      { path: 'events/:id', element: <EventEditor /> },
      { path: 'venues', element: <Venues /> },
      { path: 'venues/new', element: <VenueBuilder /> },
      { path: 'lab', element: <Lab /> },
      { path: 'reliability', element: <Reliability /> },
      { path: 'history', element: <History /> },
    ],
  },
]);

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queries}>
      <SessionProvider>
        <RouterProvider router={router} />
        <Toaster position="top-center" toastOptions={{ className: '!font-sans !text-[15px]' }} />
      </SessionProvider>
    </QueryClientProvider>
  </StrictMode>,
);
