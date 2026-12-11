import { useCallback, useEffect, useState } from 'react';
import { Shell } from '../../app/Shell';
import { apiFetch, ApiError } from '../../lib/api';

type SessionInfo = {
  id: string;
  browser: string;
  os: string;
  ip: string;
  createdAt: string;
  lastSeenAt: string;
  current: boolean;
};

const fmt = (iso: string) => new Date(iso).toLocaleString();
const message = (e: unknown) => (e instanceof ApiError ? e.message : 'Something went wrong. Please try again.');

export function SessionsPage() {
  const [sessions, setSessions] = useState<SessionInfo[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      setSessions(await apiFetch<SessionInfo[]>('/api/me/sessions'));
    } catch (e) {
      setError(message(e));
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function revoke(id: string) {
    setError(null);
    try {
      await apiFetch(`/api/me/sessions/${id}`, { method: 'DELETE' });
      setSessions((list) => (list ?? []).filter((s) => s.id !== id));
    } catch (e) {
      setError(message(e));
    }
  }

  async function revokeOthers() {
    setError(null);
    try {
      await apiFetch('/api/me/sessions?except=current', { method: 'DELETE' });
      await load();
    } catch (e) {
      setError(message(e));
    }
  }

  return (
    <Shell>
      <h1>Sessions</h1>
      {error && <p className="error" role="alert">{error}</p>}
      {sessions === null ? (
        !error && <p>Loading…</p>
      ) : (
        <>
          <ul className="sessions">
            {sessions.map((s) => (
              <li key={s.id}>
                <strong>{s.browser} · {s.os}</strong>
                {s.current && <span className="badge">This device</span>}
                <div>{s.ip}</div>
                <div>Created {fmt(s.createdAt)}</div>
                <div>Last seen {fmt(s.lastSeenAt)}</div>
                {!s.current && <button type="button" onClick={() => revoke(s.id)}>Revoke</button>}
              </li>
            ))}
          </ul>
          <button type="button" onClick={revokeOthers}>Sign out all other sessions</button>
        </>
      )}
    </Shell>
  );
}
