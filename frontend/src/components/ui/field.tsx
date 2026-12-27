import { useId, type ComponentProps, type ReactNode } from 'react';
import { cn } from '@/lib/utils';

export const inputClass =
  'h-11 w-full rounded-md border border-line bg-surface px-3.5 text-[15px] text-ink transition-colors placeholder:text-soft/70 hover:border-soft/60 focus:border-accent focus:outline-2 focus:outline-offset-0 focus:outline-accent/40 aria-invalid:border-bad';

export function Input({ className, ...props }: ComponentProps<'input'>) {
  return <input className={cn(inputClass, className)} {...props} />;
}

export function Select({ className, ...props }: ComponentProps<'select'>) {
  return <select className={cn(inputClass, 'select-chevron appearance-none pr-9', className)} {...props} />;
}

export function Field({ label, hint, error, children, className }: {
  label: string; hint?: string; error?: string; className?: string; children: (props: { id: string; 'aria-describedby'?: string; 'aria-invalid'?: boolean }) => ReactNode;
}) {
  const id = useId();
  const note = error ?? hint;
  return (
    <div className={cn('grid gap-1.5', className)}>
      <label htmlFor={id} className="text-sm font-semibold">{label}</label>
      {children({ id, 'aria-describedby': note ? `${id}-note` : undefined, 'aria-invalid': error ? true : undefined })}
      {note && <p id={`${id}-note`} className={cn('text-[13px]', error ? 'text-bad' : 'text-soft')}>{note}</p>}
    </div>
  );
}
