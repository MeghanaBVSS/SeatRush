import type { BookingSummary } from '@/lib/types';
import { Badge } from './ui/badge';

export function BookingStatus({ status }: { status: BookingSummary['status'] }) {
  if (status === 'CONFIRMED') return <Badge tone="good">Confirmed</Badge>;
  if (status === 'REFUNDED') return <Badge>Cancelled, refunded</Badge>;
  return <Badge tone="warn">Cancelled, refund pending</Badge>;
}
