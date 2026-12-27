import { Elements, PaymentElement, useElements, useStripe } from '@stripe/react-stripe-js';
import { loadStripe } from '@stripe/stripe-js';
import { useMemo, useState, type FormEvent } from 'react';
import { money } from '@/lib/utils';
import { InlineError } from './states';
import { Button } from './ui/button';

/** Stripe's own iframe collects the card, so card data never passes through SeatRush code. */
export default function StripeForm({ publishableKey, clientSecret, amount, onDone }: { publishableKey: string; clientSecret: string; amount: number; onDone: () => void }) {
  const stripe = useMemo(() => loadStripe(publishableKey), [publishableKey]);
  return (
    <Elements stripe={stripe} options={{ clientSecret, appearance: { theme: 'night', variables: { colorPrimary: '#c6ff3d', colorBackground: '#141511', colorText: '#f4f1e8', borderRadius: '6px' } } }}>
      <Form amount={amount} onDone={onDone} />
    </Elements>
  );
}

function Form({ amount, onDone }: { amount: number; onDone: () => void }) {
  const stripe = useStripe();
  const elements = useElements();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!stripe || !elements) return;
    setBusy(true);
    setError(null);
    const result = await stripe.confirmPayment({ elements, redirect: 'if_required' });
    setBusy(false);
    // The booking itself is made by the verified webhook, not by this response.
    if (result.error) setError(result.error.message ?? 'The payment did not go through.');
    else onDone();
  };

  return (
    <form onSubmit={submit}>
      <p className="mb-5 text-[15px] text-soft">Stripe test mode. Use a Stripe test card; real cards are not charged.</p>
      <PaymentElement />
      {error && <div className="mt-5"><InlineError>{error}</InlineError></div>}
      <Button type="submit" size="lg" className="mt-6 w-full sm:w-auto sm:min-w-64" disabled={!stripe} busy={busy}>Pay {money(amount)}</Button>
    </form>
  );
}
