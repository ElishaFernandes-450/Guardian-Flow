'use client';
import { Button, EmptyState } from '@/components/ui';
import { AlertTriangle } from 'lucide-react';

export default function Error({ reset }: { error: Error; reset: () => void }) {
  return <EmptyState icon={AlertTriangle} title="Something went wrong" description="We couldn’t load this page. Check your connection and try again." action={<Button onClick={reset}>Try again</Button>} />;
}
