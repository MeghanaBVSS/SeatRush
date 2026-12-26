import type { EventStatus } from '@/lib/types';
import { Badge } from './ui/badge';

export function EventStatusBadge({ status, startsAt }: { status: EventStatus; startsAt: string }) {
  if (status === 'CANCELLED') return <Badge tone="bad">Cancelled</Badge>;
  if (new Date(startsAt) <= new Date()) return <Badge>Past</Badge>;
  return { DRAFT: <Badge tone="warn">Draft</Badge>, ON_SALE: <Badge tone="good">On sale</Badge>, PAUSED: <Badge tone="warn">Paused</Badge> }[status];
}
