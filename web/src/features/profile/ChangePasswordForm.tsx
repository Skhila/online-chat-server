import { useState, type FormEvent } from 'react';
import { apiFetch, ApiError } from '../../lib/api';
import { TextField } from '../auth/TextField';
import { validatePassword } from '../auth/validation';

type Errors = Partial<Record<'currentPassword' | 'newPassword' | 'confirm', string>>;

export function ChangePasswordForm() {
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setFormError(null);
    setDone(false);
    const newError = validatePassword(next);
    const found: Errors = {
      newPassword: newError,
      confirm: newError ? undefined : validatePassword(next, confirm),
    };
    setErrors(found);
    if (found.newPassword || found.confirm) return;
    setBusy(true);
    try {
      await apiFetch('/api/auth/password/change', {
        method: 'POST',
        json: { currentPassword: current, newPassword: next },
      });
      setCurrent('');
      setNext('');
      setConfirm('');
      setDone(true);
    } catch (err) {
      if (err instanceof ApiError && (err.field === 'currentPassword' || err.field === 'newPassword')) {
        setErrors({ [err.field]: err.message });
      } else {
        setFormError(err instanceof ApiError ? err.message : 'Something went wrong. Please try again.');
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <h2>Change password</h2>
      <TextField label="Current password" type="password" autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)} error={errors.currentPassword} />
      <TextField label="New password" type="password" autoComplete="new-password" value={next} onChange={(e) => setNext(e.target.value)} error={errors.newPassword} />
      <TextField label="Confirm new password" type="password" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} error={errors.confirm} />
      {formError && <p className="error" role="alert">{formError}</p>}
      {done && <p role="status">Password changed.</p>}
      <button type="submit" disabled={busy}>Change password</button>
    </form>
  );
}
