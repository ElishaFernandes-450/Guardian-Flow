export function Logo({ className = 'h-9 w-9' }: { className?: string }) {
  return (
    <svg viewBox="0 0 40 40" className={className} aria-hidden>
      <defs><linearGradient id="gf-g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stopColor="#14b8a6" /><stop offset="1" stopColor="#22d3ee" /></linearGradient></defs>
      <rect width="40" height="40" rx="11" fill="#0a1f3c" />
      <path d="M20 7 9 11.5v8.2c0 7 4.6 11.6 11 13.8 6.4-2.2 11-6.8 11-13.8v-8.2L20 7Z" fill="url(#gf-g)" />
      <path d="M14.5 20.5c2.6 0 3.4-4 5.5-4s2.9 6 5.5 6" fill="none" stroke="#0a1f3c" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}
