import { Lock, MapPin, ShieldCheck, Timer } from 'lucide-react';
import { Logo } from '@/components/logo';
import { ThemeToggle } from '@/components/theme-toggle';

const POINTS = [
  { icon: Timer, text: 'Screen-time limits and daily schedules' },
  { icon: ShieldCheck, text: 'App and website controls you decide' },
  { icon: MapPin, text: 'Location sharing only when you switch it on' },
  { icon: Lock, text: 'Private by design — every record is locked to your family' },
];

export default function AuthLayout({ children }: { children: React.ReactNode }) {
  return (
    <div className="grid min-h-dvh lg:grid-cols-[1.05fr_1fr]">
      <aside className="relative hidden overflow-hidden bg-navy p-12 text-white lg:flex lg:flex-col lg:justify-between" style={{ backgroundImage: 'radial-gradient(700px 400px at 90% 0%, rgba(34,211,238,.28), transparent 60%), radial-gradient(600px 400px at 0% 100%, rgba(20,184,166,.28), transparent 60%)' }}>
        <div className="flex items-center gap-3"><Logo className="h-10 w-10" /><span className="text-xl font-semibold tracking-tight">Guardian Flow</span></div>
        <div className="max-w-md animate-fade-up">
          <h2 className="text-4xl font-semibold leading-tight tracking-tight">Calm, clear oversight for your family’s digital life.</h2>
          <ul className="mt-8 space-y-4">
            {POINTS.map(({ icon: Icon, text }) => (
              <li key={text} className="flex items-center gap-3 text-white/85"><span className="inline-flex h-9 w-9 items-center justify-center rounded-xl bg-white/10 text-cyan-300"><Icon className="h-[18px] w-[18px]" /></span>{text}</li>
            ))}
          </ul>
        </div>
        <p className="text-xs text-white/50">© Guardian Flow</p>
      </aside>
      <main className="relative flex items-center justify-center px-5 py-10 sm:px-10">
        <div className="absolute right-4 top-4"><ThemeToggle /></div>
        <div className="w-full max-w-[420px] animate-fade-up">
          <div className="mb-8 flex items-center gap-3 lg:hidden"><Logo /><span className="text-lg font-semibold tracking-tight">Guardian Flow</span></div>
          {children}
        </div>
      </main>
    </div>
  );
}
