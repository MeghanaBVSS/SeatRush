import { cva, type VariantProps } from 'class-variance-authority';
import type { ComponentProps } from 'react';
import { cn } from '@/lib/utils';

const badge = cva('inline-flex items-center gap-1.5 rounded-sm px-2 py-0.5 text-xs font-semibold [&_svg]:size-3', {
  variants: {
    tone: {
      neutral: 'bg-sand text-ink', accent: 'bg-accent-wash text-accent-text', good: 'bg-good-wash text-good',
      warn: 'bg-warn-wash text-warn', bad: 'bg-bad-wash text-bad',
    },
  },
  defaultVariants: { tone: 'neutral' },
});

export function Badge({ className, tone, ...props }: ComponentProps<'span'> & VariantProps<typeof badge>) {
  return <span className={cn(badge({ tone }), className)} {...props} />;
}
