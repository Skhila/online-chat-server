import type { ReactNode } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from './AuthProvider';

export function Shell({ children }: { children: ReactNode }) {
  const { me, signOut } = useAuth();
  const navigate = useNavigate();

  async function onSignOut() {
    await signOut();
    navigate('/sign-in', { replace: true });
  }

  return (
    <div className="shell">
      <header className="topbar">
        <Link to="/" className="brand">Chat</Link>
        <nav>
          <Link to="/sessions">Sessions</Link>
          <Link to="/profile">Profile{me ? ` (${me.username})` : ''}</Link>
          <button type="button" onClick={onSignOut}>Sign out</button>
        </nav>
      </header>
      <main>{children}</main>
    </div>
  );
}