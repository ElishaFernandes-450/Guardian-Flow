import Link from 'next/link';
export default function NotFound() {
  return (<div className="flex min-h-dvh flex-col items-center justify-center gap-3 px-6 text-center"><h1 className="text-3xl font-semibold">Page not found</h1><p className="text-muted">That page doesn’t exist.</p><Link href="/dashboard" className="font-medium text-primary hover:underline">Back to the dashboard</Link></div>);
}
