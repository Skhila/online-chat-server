export type RegistrationValues = { email: string; username: string; password: string; confirm: string };
export type RegistrationErrors = Partial<Record<'email' | 'username' | 'password' | 'confirm', string>>;

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const USERNAME = /^[a-zA-Z0-9_.-]{3,32}$/;

export function validateRegistration(v: RegistrationValues): RegistrationErrors {
  const errors: RegistrationErrors = {};
  if (!EMAIL.test(v.email)) errors.email = 'Enter a valid email address.';
  if (!USERNAME.test(v.username)) {
    errors.username = 'Username must be 3-32 characters: letters, digits, underscore, dot or hyphen.';
  }
  if (v.password.length < 8) errors.password = 'Password must be at least 8 characters.';
  else if (new TextEncoder().encode(v.password).length > 72) errors.password = 'Password must be at most 72 bytes.';
  if (v.confirm !== v.password) errors.confirm = 'Passwords do not match.';
  return errors;
}