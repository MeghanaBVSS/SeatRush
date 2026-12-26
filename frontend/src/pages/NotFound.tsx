import { Link } from 'react-router-dom';
import { Button } from '@/components/ui/button';
import { useTitle } from '@/lib/useTitle';

export default function NotFound() {
  useTitle('Page not found');
  return (
    <div className="shell py-24">
      <h1 className="text-5xl font-extrabold sm:text-7xl">No seat here</h1>
      <p className="mt-4 max-w-md text-lg text-soft">This page does not exist or has moved.</p>
      <Button asChild size="lg" className="mt-8"><Link to="/events">Browse events</Link></Button>
    </div>
  );
}
