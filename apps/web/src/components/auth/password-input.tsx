'use client';
import { Eye, EyeOff } from 'lucide-react';
import { useState } from 'react';
import { Input } from '@/components/ui';
import { cn } from '@/lib/utils';

export function passwordScore(pw: string) {
  let s = 0;
  if (pw.length >= 12) s++;
  if (/[a-z]/.test(pw) && /[A-Z]/.test(pw)) s++;
  if (/[0-9]/.test(pw)) s++;
  if (/[^A-Za-z0-9]/.test(pw) || pw.length >= 16) s++;
  return s;
}

export function PasswordInput({ id, value, onChange, autoComplete, placeholder, showMeter, invalid }: {
  id: string; value: string; onChange: (v: string) => void; autoComplete: 'current-password' | 'new-password'; placeholder?: string; showMeter?: boolean; invalid?: boolean;
}) {
  const [show, setShow] = useState(false);
  const score = passwordScore(value);
  const labels = ['Too short', 'Weak', 'Fair', 'Good', 'Strong'];
  return (
    <div>
      <div className="relative">
        <Input id={id} name={id} type={show ? 'text' : 'password'} value={value} onChange={(e) => onChange(e.target.value)} autoComplete={autoComplete}
          placeholder={placeholder} className={cn('pr-11', invalid && 'border-danger')} aria-invalid={invalid} required />
        <button type="button" onClick={() => setShow((s) => !s)} aria-label={show ? 'Hide password' : 'Show password'}
          className="absolute right-2 top-1/2 -translate-y-1/2 rounded-lg p-1.5 text-muted transition hover:text-fg">
          {show ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
        </button>
      </div>
      {showMeter && value && (
        <div className="mt-2 flex items-center gap-2" aria-live="polite">
          <div className="flex flex-1 gap-1">
            {[0, 1, 2, 3].map((i) => <span key={i} className={cn('h-1.5 flex-1 rounded-full transition-colors', i < score ? (score <= 1 ? 'bg-danger' : score === 2 ? 'bg-warning' : 'bg-success') : 'bg-border')} />)}
          </div>
          <span className="w-16 text-right text-xs text-muted">{labels[score]}</span>
        </div>
      )}
    </div>
  );
}
