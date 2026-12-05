'use client';
import { useEffect, useState } from 'react';

/** Renders a timestamp in the viewer's own time zone (avoids server/client hydration mismatches). */
export function LocalTime({ iso, mode = 'datetime' }: { iso: string; mode?: 'datetime' | 'relative' }) {
  const [text, setText] = useState('');
  useEffect(() => {
    const d = new Date(iso);
    if (mode === 'relative') {
      const diff = (Date.now() - d.getTime()) / 1000;
      setText(diff < 45 ? 'Just now' : diff < 3600 ? `${Math.round(diff / 60)} min ago` : diff < 86400 ? `${Math.round(diff / 3600)} h ago` : d.toLocaleDateString(undefined, { day: 'numeric', month: 'short' }));
    } else setText(d.toLocaleString(undefined, { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }));
  }, [iso, mode]);
  return <time dateTime={iso} suppressHydrationWarning>{text || ' '}</time>;
}
