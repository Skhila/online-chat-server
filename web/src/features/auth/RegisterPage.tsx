import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { apiFetch, ApiError } from '../../lib/api';
import { TextField } from './TextField';
import { validateRegistration, type RegistrationErrors } from './validation';

export function RegisterPage() {
  const navigate = useNavigate();
  const [values, setValues] = useState({ email: '', username: '', password: '', confirm: '' });
  const [errors, setErrors] = useState<RegistrationErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const set = (k: keyof typeof values) => (e: React.ChangeEvent<HTMLInputElement>) =>
    setValues((v) => ({ ...v, [k]: e.target.value }));

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setFormError(null);
    const found = validateRegistration(values);
    setErrors(found);
    if (Object.keys(found).length > 0) return;
    setBusy(true);
    try {
      await apiFetch('/api/auth/register', {
        method: 'POST',
        json: { email: values.email, username: values.username, password: values.password },
      });
      navigate('/sign-in', { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.field && ['email', 'username', 'password'].includes(err.field)) {
        setErrors({ [err.field]: err.message });
      } else {
        setFormError(err instanceof ApiError ? err.message : 'Something went wrong. Please try again.');
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-page">
      <h1>Register</h1>
      <form onSubmit={onSubmit} noValidate>
        <TextField label="Email" type="email" autoComplete="email" value={values.email} onChange={set('email')} error={errors.email} />
        <TextField label="Username" autoComplete="username" value={values.username} onChange={set('username')} error={errors.username} />
        <TextField label="Password" type="password" autoComplete="new-password" value={values.password} onChange={set('password')} error={errors.password} />
        <TextField label="Confirm password" type="password" autoComplete="new-password" value={values.confirm} onChange={set('confirm')} error={errors.confirm} />
        {formError && <p className="error" role="alert">{formError}</p>}
        <button type="submit" disabled={busy}>Register</button>
      </form>
      <p>Already registered? <Link to="/sign-in">Sign in</Link></p>
    </div>
  );
}