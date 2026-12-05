import type { Config } from 'tailwindcss';

const v = (name: string) => `rgb(var(--${name}) / <alpha-value>)`;

const config: Config = {
  darkMode: 'class',
  content: ['./src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        bg: v('bg'),
        surface: v('surface'),
        'surface-2': v('surface-2'),
        fg: v('fg'),
        muted: v('muted'),
        border: v('border'),
        navy: { DEFAULT: v('navy'), 900: '#061428', 800: '#0A1F3C', 700: '#102B4F', 600: '#173863' },
        primary: { DEFAULT: v('primary'), fg: v('primary-fg') },
        accent: v('accent'),
        danger: v('danger'),
        warning: v('warning'),
        success: v('success'),
      },
      fontFamily: { sans: ['var(--font-sans)', 'ui-sans-serif', 'system-ui', 'sans-serif'] },
      boxShadow: {
        card: '0 1px 2px rgb(var(--shadow) / 0.06), 0 8px 24px -12px rgb(var(--shadow) / 0.18)',
        glow: '0 0 0 1px rgb(var(--primary) / 0.25), 0 10px 30px -10px rgb(var(--primary) / 0.45)',
      },
      keyframes: {
        'fade-up': { '0%': { opacity: '0', transform: 'translateY(8px)' }, '100%': { opacity: '1', transform: 'none' } },
        'fade-in': { '0%': { opacity: '0' }, '100%': { opacity: '1' } },
        'scale-in': { '0%': { opacity: '0', transform: 'scale(.97)' }, '100%': { opacity: '1', transform: 'none' } },
        shimmer: { '100%': { transform: 'translateX(100%)' } },
      },
      animation: {
        'fade-up': 'fade-up .45s cubic-bezier(.2,.7,.2,1) both',
        'fade-in': 'fade-in .3s ease both',
        'scale-in': 'scale-in .18s ease both',
      },
    },
  },
  plugins: [],
};
export default config;
