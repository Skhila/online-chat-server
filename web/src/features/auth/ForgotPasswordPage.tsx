import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { apiFetch } from '../../lib/api';
import { TextField } from './TextField';

export const FORGOT_CONFIRMATION = "If an account exists for that email, we've sent a reset link.";

export function ForgotPasswordPage() {
  const [email, setEmail] = useState('');
  const [sent, setSent] = useState(false);
  const [busy, setBusy] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    try {
      await apiFetch('/api/auth/password/reset-request', { method: 'POST', json: { email } });
    } catch {
      // Stay neutral: never reveal whether the address exists or the request failed.
    } finally {
      setBusy(false);
      setSent(true);
    }
  }

  return (
    <div className="auth-page">
      <h1>Forgot password</h1>
      {sent ? (
        <p>{FORGOT_CONFIRMATION}</p>
      ) : (
        <form onSubmit={onSubmit}>
          <TextField label="Email" type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
          <button type="submit" disabled={busy}>Send reset link</button>
        </form>
      )}
      <p><Link to="/sign-in">Back to sign in</Link></p>
    </div>
  );
}