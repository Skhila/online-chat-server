export type RegistrationValues = { email: string; username: string; password: string; confirm: string };
export type RegistrationErrors = Partial<Record<'email' | 'username' | 'password' | 'confirm', string>>;

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const USERNAME = /^[a-zA-Z0-9_.-]{3,32}$/;

const MISMATCH = 'Passwords do not match.';

/** At least 8 characters and at most 72 UTF-8 bytes; checks confirm too when given. */
export function validatePassword(password: string, confirm?: string): string | undefined {
  if (password.length < 8) return 'Password must be at least 8 characters.';
  if (new TextEncoder().encode(password).length > 72) return 'Password must be at most 72 bytes.';
  if (confirm !== undefined && confirm !== password) return MISMATCH;
  return undefined;
}

export function validateRegistration(v: RegistrationValues): RegistrationErrors {
  const errors: RegistrationErrors = {};
  if (!EMAIL.test(v.email)) errors.email = 'Enter a valid email address.';
  if (!USERNAME.test(v.username)) {
    errors.username = 'Username must be 3-32 characters: letters, digits, underscore, dot or hyphen.';
  }
  const passwordError = validatePassword(v.password);
  if (passwordError) errors.password = passwordError;
  if (v.confirm !== v.password) errors.confirm = MISMATCH;
  return errors;
}