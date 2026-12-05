import 'server-only';
import { cache } from 'react';
import { redirect } from 'next/navigation';
import { createClient } from '@/lib/supabase/server';
import type { MyContext } from '@/lib/types';

/** One round-trip: who is signed in, with which role, in which family (cached per request). */
export const getContext = cache(async (): Promise<MyContext | null> => {
  const supabase = await createClient();
  const { data: { user } } = await supabase.auth.getUser();
  if (!user) return null;
  const { data } = await supabase.rpc('get_my_context');
  return (data as MyContext | null) ?? null;
});

/** For pages and actions that require a verified adult (admin or parent) in a family. */
export async function requireStaff() {
  const ctx = await getContext();
  if (!ctx) redirect('/login');
  if (ctx.is_anonymous || ctx.role === 'child') redirect('/login?error=child_account');
  if (!ctx.email_verified) redirect('/verify-email');
  if (!ctx.family_id) redirect('/welcome');
  return { ctx: ctx as MyContext & { family_id: string; role: 'admin' | 'parent' } };
}
