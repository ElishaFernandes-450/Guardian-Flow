import { redirect } from 'next/navigation';
import { Logo } from '@/components/logo';
import { ThemeToggle } from '@/components/theme-toggle';
import { getContext } from '@/lib/session';

export default async function SetupLayout({ children }: { children: React.ReactNode }) {
  const ctx = await getContext();
  if (!ctx) redirect('/login');
  if (ctx.is_anonymous || ctx.role === 'child') redirect('/login?error=child_account');
  if (!ctx.email_verified) redirect('/verify-email');
  return (
    <div className="flex min-h-dvh flex-col items-center justify-center px-5 py-10">
      <div className="absolute right-4 top-4"><ThemeToggle /></div>
      <div className="mb-8 flex items-center gap-3"><Logo /><span className="text-lg font-semibold tracking-tight">Guardian Flow</span></div>
      <div className="w-full max-w-md animate-fade-up">{children}</div>
    </div>
  );
}
