import 'server-only';
import { createClient } from '@/lib/supabase/server';
import { getContext } from '@/lib/session';
import type { MyContext } from '@/lib/types';

export type StaffCtx = { supabase: Awaited<ReturnType<typeof createClient>>; ctx: MyContext & { family_id: string; role: 'admin' | 'parent' } };

/** Resolves the caller for a Server Action. Returns null unless a verified adult in a family. RLS is the real gate. */
export async function actionStaff(opts: { adminOnly?: boolean } = {}): Promise<StaffCtx | null> {
  const ctx = await getContext();
  if (!ctx || ctx.is_anonymous || !ctx.email_verified || !ctx.family_id) return null;
  if (ctx.role !== 'admin' && ctx.role !== 'parent') return null;
  if (opts.adminOnly && ctx.role !== 'admin') return null;
  return { supabase: await createClient(), ctx: ctx as StaffCtx['ctx'] };
}
export const NOT_ALLOWED = 'You don’t have permission to do that.';
