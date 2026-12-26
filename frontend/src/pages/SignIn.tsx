import { useMutation } from '@tanstack/react-query';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { useState } from 'react';
import { EventImage } from '@/components/event';
import { InlineError } from '@/components/states';
import { Button } from '@/components/ui/button';
import { Field, Input } from '@/components/ui/field';
import { api } from '@/lib/api';
import { useSession } from '@/lib/session';
import { useTitle } from '@/lib/useTitle';

/** Only paths on this site are followed after signing in, so a crafted link cannot send people elsewhere. */
export function safeNext(next: string | null) {
  if (!next) return '/';
  const url = new URL(next, window.location.origin);
  return url.origin === window.location.origin && next.startsWith('/') && !next.startsWith('//') ? url.pathname + url.search : '/';
}

export default function SignIn({ mode }: { mode: 'login' | 'register' }) {
  const login = mode === 'login';
  useTitle(login ? 'Sign in' : 'Create account');
  const { account, ready } = useSession();
  const [params] = useSearchParams();
  const next = safeNext(params.get('next'));
  const navigate = useNavigate();
  const [form, setForm] = useState({ email: '', password: '', fullName: '' });
  const submit = useMutation({
    mutationFn: () => (login ? api.login(form.email, form.password) : api.register(form)),
    onSuccess: () => navigate(next, { replace: true }),
  });
  if (ready && account && !submit.isPending && !submit.isSuccess) return <Navigate to={next} replace />;
  const bind = (key: keyof typeof form) => ({ value: form[key], onChange: (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [key]: e.target.value }) });
  const other = `${login ? '/register' : '/login'}${params.get('next') ? `?next=${encodeURIComponent(next)}` : ''}`;

  return (
    <div className="shell grid gap-12 pt-10 lg:grid-cols-2 lg:pt-14">
      <div className="mx-auto w-full max-w-md lg:mx-0 lg:py-8">
        <h1 className="text-4xl font-extrabold sm:text-5xl">{login ? 'Welcome back' : 'Create your account'}</h1>
        <p className="mt-3 text-soft">{params.get('next') ? 'Sign in to choose and hold your seats.' : login ? 'Your tickets are waiting.' : 'You only need this once. Tickets stay in your account.'}</p>
        <form className="mt-8 grid gap-5" onSubmit={(e) => { e.preventDefault(); submit.mutate(); }}>
          {!login && <Field label="Name">{(p) => <Input {...p} {...bind('fullName')} required maxLength={80} autoComplete="name" />}</Field>}
          <Field label="Email">{(p) => <Input {...p} {...bind('email')} type="email" required maxLength={254} autoComplete="email" />}</Field>
          <Field label="Password" hint={login ? undefined : 'At least 10 characters. A short sentence works well.'}>
            {(p) => <Input {...p} {...bind('password')} type="password" required minLength={login ? undefined : 10} maxLength={72} autoComplete={login ? 'current-password' : 'new-password'} />}
          </Field>
          {submit.error && <InlineError>{submit.error.message}</InlineError>}
          <Button type="submit" size="lg" busy={submit.isPending}>{login ? 'Sign in' : 'Create account'}</Button>
        </form>
        <p className="mt-6 text-soft">{login ? 'New here?' : 'Already have an account?'} <Link to={other} className="font-semibold text-violet-deep underline-offset-4 hover:underline">{login ? 'Create an account' : 'Sign in'}</Link></p>
      </div>
      <EventImage image={login ? 'blue-stage' : 'confetti-lights'} large className="hidden aspect-[4/5] max-h-[680px] w-full rounded-lg lg:block" />
    </div>
  );
}
