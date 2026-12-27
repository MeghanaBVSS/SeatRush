import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Copy, Download, ExternalLink, Send, Undo2 } from 'lucide-react';
import { QRCodeSVG } from 'qrcode.react';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { toast } from 'sonner';
import { api } from '@/lib/api';
import type { Occasion, Ticket, TransferOffer } from '@/lib/types';
import { cn, copy, dateShort, stamp, time } from '@/lib/utils';
import { EventImage } from './event';
import { InlineError } from './states';
import { Button } from './ui/button';
import { Dialog } from './ui/dialog';
import { Field, Input } from './ui/field';

/** The code sits behind the #, so it never reaches a web server's log. */
export const ticketLink = (code: string) => `${window.location.origin}/t#${code}`;

const LOCAL = ['localhost', '127.0.0.1', '[::1]'].includes(window.location.hostname);

/** A phone cannot open an address that only exists on this computer, so say it before somebody tries. */
export function LocalNote() {
  if (!LOCAL) return null;
  return (
    <p className="no-print rounded-md border border-line bg-surface px-4 py-3 text-sm text-soft">
      This copy of SeatRush runs only on this computer, so a phone cannot open the QR. Use Open ticket page, or restart with the phone option from the README to scan it over Wi-Fi.
    </p>
  );
}

const STATE: Record<Ticket['state'], string | null> = { VALID: null, USED: 'Used', TRANSFERRED: 'Passed on', CANCELLED: 'Not valid' };

/** A printed object on a dark page, so it always uses the ivory theme. */
export function TicketCard({ ticket: t, event: e, label }: { ticket: Ticket; event: Occasion; label: string }) {
  const [sending, setSending] = useState(false);
  const queries = useQueryClient();
  const refresh = () => Promise.all([queries.invalidateQueries({ queryKey: ['booking'] }), queries.invalidateQueries({ queryKey: ['ticket'] })]);
  const withdraw = useMutation({ mutationFn: () => api.withdrawTransfer(t.id), onSuccess: async () => { await refresh(); toast.success('The link no longer works. The ticket is still yours.'); }, onError: (x) => toast.error(x.message) });
  const pdf = useMutation({ mutationFn: () => api.downloadTicket(t.id, e.reference), onError: (x) => toast.error(x.message) });
  const usable = t.state === 'VALID' && !!t.code;
  const open = usable && new Date(e.startsAt) > new Date();

  return (
    <article aria-label={label} data-theme="ivory" className={cn('break-inside-avoid overflow-hidden rounded-lg bg-surface', !usable && 'opacity-70 grayscale')}>
      <div className="grid sm:grid-cols-[1fr_auto]">
        <div className="flex min-w-0 flex-col">
          <EventImage image={e.imageKey} className="h-24 w-full sm:h-32" />
          <div className="grid grid-cols-3 gap-4 p-5 sm:p-6">
            <div className="col-span-3"><p className="text-sm text-soft">Section</p><p className="font-display text-3xl leading-tight">{t.section}</p></div>
            <div><p className="text-sm text-soft">Row</p><p className="tnum font-display text-4xl">{t.row}</p></div>
            <div><p className="text-sm text-soft">Seat</p><p className="tnum font-display text-4xl">{t.number}</p></div>
            <div><p className="text-sm text-soft">Doors</p><p className="mt-2 font-semibold">{time(e.doorsAt, e.timeZone)}</p></div>
          </div>
        </div>
        <div className="flex items-center gap-5 border-t-2 border-dashed border-line p-5 sm:flex-col sm:justify-center sm:border-t-0 sm:border-l-2 sm:p-6">
          {usable ? (
            <QRCodeSVG value={ticketLink(t.code!)} size={164} level="M" marginSize={0} bgColor="#fffdf7" fgColor="#0b0c0a" title={`Entry code for row ${t.row} seat ${t.number}`} className="size-36 sm:size-[164px]" />
          ) : <div className="grid size-36 place-items-center rounded-md bg-sand text-sm font-semibold text-soft sm:size-[164px]">{STATE[t.state] ?? 'Not valid'}</div>}
          <div className="sm:text-center"><p className="tnum font-semibold">{e.reference}</p><p className="text-sm text-soft">{dateShort(e.startsAt, e.timeZone)}</p></div>
        </div>
      </div>
      {usable && (
        <div className="no-print flex flex-wrap items-center gap-1 border-t border-line px-3 py-2">
          <Button asChild variant="ghost" size="sm"><a href={ticketLink(t.code!)} target="_blank" rel="noreferrer"><ExternalLink aria-hidden />Open ticket page</a></Button>
          <Button variant="ghost" size="sm" busy={pdf.isPending} onClick={() => pdf.mutate()}><Download aria-hidden />PDF</Button>
          {open && (t.transferTo
            ? <Button variant="ghost" size="sm" busy={withdraw.isPending} onClick={() => withdraw.mutate()}><Undo2 aria-hidden />Withdraw transfer</Button>
            : <Button variant="ghost" size="sm" onClick={() => setSending(true)}><Send aria-hidden />Send to someone</Button>)}
          {t.transferTo && <p className="w-full px-3.5 pb-1 text-sm text-soft">Waiting for {t.transferTo} to accept. Until then the ticket is yours.</p>}
        </div>
      )}
      {t.state === 'TRANSFERRED' && <p className="border-t border-line px-6 py-3 text-sm text-soft">{t.transferTo ? `${t.transferTo} has this ticket now.` : 'Somebody else has this ticket now.'}</p>}
      {t.state === 'USED' && t.checkedInAt && <p className="border-t border-line px-6 py-3 text-sm text-soft">Admitted {stamp(t.checkedInAt)}.</p>}
      <TransferDialog ticket={t} open={sending} onClose={() => { setSending(false); void refresh(); }} />
    </article>
  );
}

function TransferDialog({ ticket, open, onClose }: { ticket: Ticket; open: boolean; onClose: () => void }) {
  const [email, setEmail] = useState('');
  const [offer, setOffer] = useState<TransferOffer | null>(null);
  const send = useMutation({ mutationFn: () => api.offerTransfer(ticket.id, email), onSuccess: setOffer });
  const link = offer && `${window.location.origin}/tickets/accept#${offer.token}`;
  const close = () => { setOffer(null); setEmail(''); send.reset(); onClose(); };
  return (
    <Dialog
      open={open}
      onOpenChange={(o) => !o && close()}
      title={offer ? 'Send them this link' : 'Send this ticket'}
      description={offer
        ? <>Only {offer.toEmail} can use it, once, until {stamp(offer.expiresAt)}. We show it now and never again.</>
        : <>Row {ticket.row}, seat {ticket.number}. Your QR stops working once they accept, and you can no longer cancel this booking for a refund.</>}
    >
      {link ? (
        <div className="grid gap-3">
          <Input readOnly value={link} aria-label="Transfer link" onFocus={(e) => e.target.select()} />
          <div className="flex justify-end gap-2">
            <Button variant="ghost" onClick={close}>Done</Button>
            <Button onClick={() => void copy(link).then((ok) => (ok ? toast.success('Link copied') : toast.error('Copy the link from the box instead.')))}><Copy aria-hidden />Copy link</Button>
          </div>
        </div>
      ) : (
        <form className="grid gap-4" onSubmit={(e) => { e.preventDefault(); send.mutate(); }}>
          <Field label="Their email" hint="They sign in with this address, or create an account with it.">{(p) => <Input {...p} type="email" required maxLength={254} autoComplete="off" value={email} onChange={(e) => setEmail(e.target.value)} />}</Field>
          {send.error && <InlineError>{send.error.message}</InlineError>}
          <div className="flex justify-end gap-2"><Button variant="ghost" onClick={close}>Keep ticket</Button><Button type="submit" busy={send.isPending}>Create link</Button></div>
        </form>
      )}
    </Dialog>
  );
}

export const BackToTickets = ({ children }: { children: string }) => (
  <Link to="/account" className="no-print text-[15px] font-semibold text-soft hover:text-ink">{children}</Link>
);
