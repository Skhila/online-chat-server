import { useEffect, useState, type FormEvent } from 'react';
import { apiFetch, ApiError } from '../../lib/api';
import { TextField } from '../auth/TextField';

type Props = { username: string; ownedRooms: string[]; onDeleted(): void; onCancel(): void };

export function DeleteAccountDialog({ username, ownedRooms, onDeleted, onCancel }: Props) {
  const [password, setPassword] = useState('');
  const [confirmation, setConfirmation] = useState('');
  const [errors, setErrors] = useState<Partial<Record<'password' | 'confirmation', string>>>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  // Escape closes the dialog like Cancel (not while the delete request is in flight).
  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === 'Escape' && !busy) onCancel();
    }
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [busy, onCancel]);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (confirmation !== username) return;
    setFormError(null);
    setErrors({});
    setBusy(true);
    try {
      await apiFetch('/api/me', { method: 'DELETE', json: { password, confirmation } });
      onDeleted();
    } catch (err) {
      if (err instanceof ApiError && (err.field === 'password' || err.field === 'confirmation')) {
        setErrors({ [err.field]: err.message });
      } else {
        setFormError(err instanceof ApiError ? err.message : 'Something went wrong. Please try again.');
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <div role="dialog" aria-modal="true" aria-labelledby="delete-account-title" className="dialog">
      <form onSubmit={onSubmit} noValidate>
        <h2 id="delete-account-title">Delete account</h2>
        {ownedRooms.length > 0 ? (
          <>
            <p>The following rooms you own will be destroyed, with all their messages and files:</p>
            <ul>{ownedRooms.map((r) => <li key={r}>{r}</li>)}</ul>
          </>
        ) : (
          <p>Your account owns no rooms.</p>
        )}
        <TextField label="Password" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} error={errors.password} />
        <TextField label={`Type your username (${username}) to confirm`} autoComplete="off" value={confirmation} onChange={(e) => setConfirmation(e.target.value)} error={errors.confirmation} />
        {formError && <p className="error" role="alert">{formError}</p>}
        <button type="submit" disabled={busy || confirmation !== username || password === ''}>Delete my account</button>
        <button type="button" onClick={onCancel} disabled={busy}>Cancel</button>
      </form>
    </div>
  );
}
