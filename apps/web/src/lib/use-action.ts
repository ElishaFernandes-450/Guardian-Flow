'use client';
import { useRouter } from 'next/navigation';
import { useCallback, useTransition } from 'react';
import { toast } from 'sonner';
import type { ActionResult } from '@/lib/action-result';

/** Runs a Server Action, shows a toast with the outcome, and refreshes server data on success. */
export function useAction<A extends unknown[], T>(
  action: (...args: A) => Promise<ActionResult<T>>,
  opts: { success?: string; onSuccess?: (data: T | undefined) => void; onError?: (error: string, fields?: Record<string, string>) => void; silent?: boolean; refresh?: boolean } = {},
) {
  const [pending, start] = useTransition();
  const router = useRouter();
  const run = useCallback(
    (...args: A) =>
      start(async () => {
        try {
          const res = await action(...args);
          if (res.ok) {
            const msg = res.message ?? opts.success;
            if (msg && !opts.silent) toast.success(msg);
            if (opts.refresh !== false) router.refresh();
            opts.onSuccess?.(res.data);
          } else {
            if (!opts.silent || !res.fieldErrors) toast.error(res.error);
            opts.onError?.(res.error, res.fieldErrors);
          }
        } catch {
          toast.error('Network error. Please try again.');
        }
      }),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [action, router],
  );
  return { run, pending };
}
