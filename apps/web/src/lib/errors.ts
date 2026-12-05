/** Maps database / auth error codes to messages a parent can act on. */
const MESSAGES: Record<string, string> = {
  child_limit_reached: 'Your plan’s child limit has been reached. Upgrade to add more children.',
  device_limit_reached: 'Your plan’s device limit has been reached. Remove a device or upgrade.',
  adult_limit_reached: 'Your plan’s limit for parents/guardians has been reached.',
  last_admin: 'A family must always have at least one administrator. Promote someone else first.',
  transfer_admin_first: 'You are the only administrator. Promote another member to administrator first, or remove the other adults.',
  use_leave_family: 'Use “Leave family” to remove yourself.',
  member_not_found: 'That member could not be found.',
  already_member: 'That person is already in your family.',
  already_in_family: 'You already belong to a family. Leave it first before joining another.',
  invalid_or_expired_invite: 'This invitation is invalid, expired or already used.',
  invite_email_mismatch: 'This invitation was sent to a different e-mail address. Sign in with the invited address.',
  email_not_verified: 'Please verify your e-mail address first.',
  invalid_email: 'Enter a valid e-mail address.',
  invalid_role: 'Invalid role.',
  confirmation_mismatch: 'The confirmation text did not match.',
  exceeds_free_limits: 'Your family currently exceeds the Free plan limits. Remove children, devices or guardians first.',
  birth_date_in_future: 'Birth date cannot be in the future.',
  forbidden: 'You don’t have permission to do that.',
  forbidden_column_change: 'You don’t have permission to change that.',
  not_authenticated: 'Please sign in again.',
  package_protected: 'That app is a protected system or Guardian Flow app and can never be blocked or limited, so the phone can always make emergency calls and Guardian Flow keeps working.',
};

export function friendlyError(err: { message?: string; code?: string } | null | undefined): string {
  if (!err) return 'Something went wrong. Please try again.';
  const msg = err.message ?? '';
  for (const key of Object.keys(MESSAGES)) if (msg.includes(key)) return MESSAGES[key]!;
  if (err.code === '42501' || /row-level security|permission denied/i.test(msg)) return 'You don’t have permission to do that.';
  if (err.code === '23505') return 'That already exists.';
  if (err.code === '23514' || err.code === '22023') return 'One of the values is not valid.';
  if (err.code === '23503') return 'That item is linked to something that no longer exists.';
  return 'Something went wrong. Please try again.';
}
