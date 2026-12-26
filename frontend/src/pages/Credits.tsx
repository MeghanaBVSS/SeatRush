import { EventImage } from '@/components/event';
import credits from '@/lib/credits.json';
import { useTitle } from '@/lib/useTitle';

export default function Credits() {
  useTitle('Photo credits');
  return (
    <div className="shell pt-10">
      <h1 className="text-4xl font-extrabold sm:text-6xl">Photo credits</h1>
      <p className="mt-4 max-w-2xl text-lg text-soft">These photographs are used under the <a className="font-semibold text-violet-deep underline underline-offset-4" href="https://creativecommons.org/licenses/by/2.0/">CC BY 2.0 licence</a>, resized and cropped. The photographers and the people and places shown have no connection with SeatRush or its fictional events.</p>
      <ul className="mt-10 grid grid-cols-2 gap-x-5 gap-y-8 md:grid-cols-4">
        {credits.map((c) => (
          <li key={c.image}><EventImage image={c.image} className="aspect-[4/3] w-full rounded-md" /><p className="mt-2 text-sm font-semibold break-words">{c.title || 'Untitled'}</p><p className="text-sm text-soft"><a href={c.source} rel="noreferrer" className="underline underline-offset-4 hover:text-ink">{c.author}</a></p></li>
        ))}
      </ul>
    </div>
  );
}
