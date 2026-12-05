import { createBrowserClient } from '@supabase/ssr';

/** Browser client: anon key + the signed-in user's JWT. Every query is filtered by Row Level Security. */
export function createClient() {
  return createBrowserClient(process.env.NEXT_PUBLIC_SUPABASE_URL!, process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY!);
}
