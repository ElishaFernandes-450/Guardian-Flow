'use client';
import { AppWindow, BarChart3, Bell, CalendarClock, CreditCard, Globe, LayoutDashboard, LogOut, MapPin, Menu, UserCog, Users, UsersRound, X } from 'lucide-react';
import Link from 'next/link';
import { usePathname, useRouter } from 'next/navigation';
import { useEffect, useState } from 'react';
import { signOutAction } from '@/actions/auth';
import { Logo } from '@/components/logo';
import { NotificationBell } from '@/components/notification-bell';
import { ThemeToggle } from '@/components/theme-toggle';
import { Avatar } from '@/components/ui';
import { useAction } from '@/lib/use-action';
import { cn } from '@/lib/utils';

type NavItem = { href: string; label: string; icon: React.ComponentType<{ className?: string }>; badge?: boolean };
const NAV: { group: string; items: NavItem[] }[] = [
  { group: 'Overview', items: [{ href: '/dashboard', label: 'Dashboard', icon: LayoutDashboard }] },
  { group: 'Manage', items: [
    { href: '/children', label: 'Children & devices', icon: Users },
    { href: '/analytics', label: 'Screen time', icon: BarChart3 },
    { href: '/apps', label: 'Apps', icon: AppWindow },
    { href: '/web-filter', label: 'Website filter', icon: Globe },
    { href: '/schedules', label: 'Schedules', icon: CalendarClock },
    { href: '/location', label: 'Location', icon: MapPin },
  ] },
  { group: 'Account', items: [
    { href: '/notifications', label: 'Notifications', icon: Bell, badge: true },
    { href: '/family', label: 'Family', icon: UsersRound },
    { href: '/subscription', label: 'Subscription', icon: CreditCard },
    { href: '/account', label: 'Account', icon: UserCog },
  ] },
];

export function AppShell({ children, user, familyId, familyName, role, unread }: {
  children: React.ReactNode; user: { name: string; email: string }; familyId: string; familyName: string; role: 'admin' | 'parent'; unread: number;
}) {
  const pathname = usePathname();
  const router = useRouter();
  const [open, setOpen] = useState(false);
  useEffect(() => setOpen(false), [pathname]);
  const { run: signOut, pending } = useAction(signOutAction, { refresh: false, silent: true, onSuccess: () => router.replace('/login') });
  const current = NAV.flatMap((g) => g.items).find((i) => pathname === i.href || pathname.startsWith(i.href + '/'));

  const sidebar = (
    <div className="flex h-full flex-col bg-navy text-white" style={{ backgroundImage: 'radial-gradient(500px 260px at 100% 0%, rgba(34,211,238,.16), transparent 60%), radial-gradient(400px 300px at 0% 100%, rgba(20,184,166,.16), transparent 60%)' }}>
      <div className="flex h-16 shrink-0 items-center gap-3 px-5"><Logo className="h-9 w-9" /><div className="leading-tight"><p className="font-semibold tracking-tight">Guardian Flow</p><p className="max-w-[150px] truncate text-[11px] text-white/55">{familyName}</p></div></div>
      <nav className="flex-1 space-y-6 overflow-y-auto px-3 py-4" aria-label="Main">
        {NAV.map((g) => (
          <div key={g.group}>
            <p className="mb-2 px-3 text-[11px] font-semibold uppercase tracking-wider text-white/40">{g.group}</p>
            <ul className="space-y-0.5">
              {g.items.map((it) => {
                const active = pathname === it.href || pathname.startsWith(it.href + '/');
                const Icon = it.icon;
                const badge = it.badge && unread > 0;
                return (
                  <li key={it.href}>
                    <Link href={it.href} aria-current={active ? 'page' : undefined}
                      className={cn('group relative flex items-center gap-3 rounded-xl px-3 py-2.5 text-sm font-medium transition-all', active ? 'bg-white/12 text-white shadow-inner' : 'text-white/70 hover:bg-white/8 hover:text-white')}>
                      {active && <span className="absolute left-0 top-1/2 h-5 w-1 -translate-y-1/2 rounded-r-full bg-gradient-to-b from-teal-300 to-cyan-300" />}
                      <Icon className={cn('h-[18px] w-[18px] transition-transform group-hover:scale-110', active && 'text-cyan-300')} />
                      <span className="flex-1">{it.label}</span>
                      {badge && <span className="rounded-full bg-cyan-400 px-1.5 text-[11px] font-bold text-navy">{unread > 99 ? '99+' : unread}</span>}
                    </Link>
                  </li>
                );
              })}
            </ul>
          </div>
        ))}
      </nav>
      <div className="shrink-0 border-t border-white/10 p-3">
        <div className="flex items-center gap-3 rounded-xl bg-white/6 p-2.5">
          <Avatar name={user.name} size={36} />
          <div className="min-w-0 flex-1 leading-tight"><p className="truncate text-sm font-medium">{user.name}</p><p className="truncate text-[11px] text-white/55">{role === 'admin' ? 'Family administrator' : 'Parent'}</p></div>
          <button onClick={() => signOut('local')} disabled={pending} aria-label="Sign out" className="rounded-lg p-2 text-white/60 transition hover:bg-white/10 hover:text-white"><LogOut className="h-4 w-4" /></button>
        </div>
      </div>
    </div>
  );

  return (
    <div className="min-h-dvh lg:pl-[272px]">
      <aside className="fixed inset-y-0 left-0 z-30 hidden w-[272px] lg:block">{sidebar}</aside>
      {/* mobile drawer */}
      <div className={cn('fixed inset-0 z-40 lg:hidden', open ? 'pointer-events-auto' : 'pointer-events-none')} aria-hidden={!open}>
        <div className={cn('absolute inset-0 bg-navy/60 backdrop-blur-sm transition-opacity duration-300', open ? 'opacity-100' : 'opacity-0')} onClick={() => setOpen(false)} />
        <div className={cn('absolute inset-y-0 left-0 w-[280px] max-w-[85%] shadow-2xl transition-transform duration-300 ease-out', open ? 'translate-x-0' : '-translate-x-full')}>
          <button onClick={() => setOpen(false)} aria-label="Close menu" className="absolute right-3 top-4 z-10 rounded-lg p-1.5 text-white/70 hover:text-white"><X className="h-5 w-5" /></button>
          {sidebar}
        </div>
      </div>

      <header className="sticky top-0 z-20 flex h-16 items-center gap-3 border-b border-border/70 bg-bg/80 px-4 backdrop-blur-xl sm:px-6 lg:px-8">
        <button onClick={() => setOpen(true)} aria-label="Open menu" className="rounded-xl p-2 text-muted hover:bg-surface-2 lg:hidden"><Menu className="h-5 w-5" /></button>
        <p className="flex-1 truncate text-sm font-medium text-muted">{current?.label ?? 'Guardian Flow'}</p>
        <NotificationBell familyId={familyId} unread={unread} />
        <ThemeToggle />
      </header>
      <main className="mx-auto w-full max-w-[1240px] px-4 py-6 sm:px-6 lg:px-8 lg:py-8">{children}</main>
    </div>
  );
}
