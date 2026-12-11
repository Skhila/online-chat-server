import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useAuth } from '../../app/AuthProvider';
import { apiFetch, ApiError } from '../../lib/api';
import { TextField } from './TextField';
import { validatePassword } from './validation';

export function ResetPasswordPage() {
  const [params] = useSearchParams();
  const token = params.get('token') ?? '';
  const { refresh } = useAuth();
  const navigate = useNavigate();
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<{ password?: string; confirm?: string }>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setFormError(null);
    const passwordError = validatePassword(password);
    const next = { password: passwordError, confirm: passwordError ? undefined : validatePassword(password, confirm) };
    setErrors(next);
    if (next.password || next.confirm) return;
    setBusy(true);
    try {
      await apiFetch('/api/auth/password/reset', { method: 'POST', json: { token, newPassword: password } });
      await refresh();
      navigate('/', { replace: true });
    } catch (err) {
      setFormError(err instanceof ApiError ? err.message : 'Something went wrong. Please try again.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-page">
      <h1>Reset password</h1>
      <form onSubmit={onSubmit} noValidate>
        <TextField label="New password" type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} error={errors.password} />
        <TextField label="Confirm new password" type="password" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} error={errors.confirm} />
        {formError && <p className="error" role="alert">{formError}</p>}
        <button type="submit" disabled={busy}>Reset password</button>
      </form>
      <p><Link to="/forgot-password">Request a new link</Link></p>
    </div>
  );
}