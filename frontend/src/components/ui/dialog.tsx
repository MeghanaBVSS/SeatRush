import { X } from 'lucide-react';
import { Dialog as Primitive } from 'radix-ui';
import type { ReactNode } from 'react';

export function Dialog({ open, onOpenChange, title, description, children }: {
  open: boolean; onOpenChange: (open: boolean) => void; title: string; description?: ReactNode; children: ReactNode;
}) {
  return (
    <Primitive.Root open={open} onOpenChange={onOpenChange}>
      <Primitive.Portal>
        <Primitive.Overlay className="fixed inset-0 z-50 animate-fade bg-black/70" />
        <Primitive.Content aria-describedby={description ? undefined : ''} className="fixed top-1/2 left-1/2 z-50 max-h-[90dvh] w-[calc(100%-2rem)] max-w-md -translate-1/2 animate-fade overflow-y-auto rounded-lg border border-line bg-surface text-ink p-6 shadow-2xl">
          <Primitive.Title className="pr-8 text-2xl">{title}</Primitive.Title>
          {description && <Primitive.Description className="mt-2 text-[15px] text-soft">{description}</Primitive.Description>}
          <div className="mt-5">{children}</div>
          <Primitive.Close className="absolute top-4 right-4 grid size-9 place-items-center rounded-md text-soft hover:bg-sand hover:text-ink" aria-label="Close">
            <X className="size-4" />
          </Primitive.Close>
        </Primitive.Content>
      </Primitive.Portal>
    </Primitive.Root>
  );
}
