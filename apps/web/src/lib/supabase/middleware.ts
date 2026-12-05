import { createServerClient, type CookieOptions } from '@supabase/ssr';
import { NextResponse, type NextRequest } from 'next/server';
import { isSupabaseConfigured } from '@/lib/env';

const PUBLIC_PATHS = ['/login', '/register', '/forgot-password', '/verify-email', '/auth', '/join'];
const isPublic = (path: string) => PUBLIC_PATHS.some((p) => path === p || path.startsWith(p + '/'));

export async function updateSession(request: NextRequest) {
  if (!isSupabaseConfigured()) {
    return new NextResponse('Guardian Flow is not configured: set NEXT_PUBLIC_SUPABASE_URL and NEXT_PUBLIC_SUPABASE_ANON_KEY.', { status: 500 });
  }
  let response = NextResponse.next({ request });
  const supabase = createServerClient(process.env.NEXT_PUBLIC_SUPABASE_URL!, process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY!, {
    cookies: {
      getAll: () => request.cookies.getAll(),
      setAll(list: { name: string; value: string; options: CookieOptions }[]) {
        list.forEach(({ name, value }) => request.cookies.set(name, value));
        response = NextResponse.next({ request });
        list.forEach(({ name, value, options }) => response.cookies.set(name, value, options));
      },
    },
  });

  // getUser() re-validates the JWT with the Auth server (getSession() alone is not trustworthy on the server).
  const { data: { user } } = await supabase.auth.getUser();
  const path = request.nextUrl.pathname;

  const redirect = (to: string) => {
    const url = request.nextUrl.clone();
    url.pathname = to;
    url.search = '';
    const res = NextResponse.redirect(url);
    response.cookies.getAll().forEach((c) => res.cookies.set(c));
    return res;
  };

  if (!user && !isPublic(path)) {
    if (path === '/') return redirect('/login');
    const url = request.nextUrl.clone();
    const next = path + request.nextUrl.search;
    url.pathname = '/login';
    url.search = next && next !== '/dashboard' ? `?next=${encodeURIComponent(next)}` : '';
    const res = NextResponse.redirect(url);
    response.cookies.getAll().forEach((c) => res.cookies.set(c));
    return res;
  }
  if (user && ['/login', '/register', '/forgot-password', '/'].includes(path)) return redirect('/dashboard');
  return response;
}
