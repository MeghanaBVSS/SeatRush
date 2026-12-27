import { RotateCw, TriangleAlert } from 'lucide-react';
import type { ReactNode } from 'react';
import { ApiError } from '@/lib/api';
import { cn } from '@/lib/utils';
import { Button } from './ui/button';

export function Skeleton({ className }: { className?: string }) {
  return <div className={cn('skeleton', className)} aria-hidden />;
}

export function EmptyState({ title, children, action }: { title: string; children?: ReactNode; action?: ReactNode }) {
  return (
    <div className="border-y border-line py-16 text-center">
      <h2 className="text-2xl font-medium">{title}</h2>
      {children && <p className="mx-auto mt-2 max-w-md text-soft">{children}</p>}
      {action && <div className="mt-6 flex justify-center">{action}</div>}
    </div>
  );
}

export function ErrorState({ error, retry }: { error: unknown; retry?: () => void }) {
  const known = error instanceof ApiError;
  return (
    <div role="alert" className="border-y border-line py-16 text-center">
      <TriangleAlert className="mx-auto size-7 text-bad" aria-hidden />
      <h2 className="mt-3 text-2xl font-medium">{known && error.status === 404 ? 'We could not find that' : 'This did not load'}</h2>
      <p className="mx-auto mt-2 max-w-md text-soft">{known ? error.message : 'Something went wrong on our side. Please try again.'}</p>
      {retry && <Button variant="outline" className="mt-6" onClick={retry}><RotateCw aria-hidden />Try again</Button>}
    </div>
  );
}

export function InlineError({ children }: { children: ReactNode }) {
  return <p role="alert" className="rounded-md border border-bad/30 bg-bad-wash px-3.5 py-3 text-sm text-bad">{children}</p>;
}
