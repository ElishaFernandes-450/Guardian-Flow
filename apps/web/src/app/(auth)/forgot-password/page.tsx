import { ForgotForm } from '@/components/auth/forgot-form';

export const metadata = { title: 'Reset password' };

export default function ForgotPasswordPage() {
  return (
    <>
      <h1 className="text-2xl font-semibold tracking-tight">Forgot your password?</h1>
      <p className="mb-7 mt-1.5 text-sm text-muted">Enter your e-mail and we’ll send you a link to choose a new one.</p>
      <ForgotForm />
    </>
  );
}
