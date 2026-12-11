import type { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { useAuth } from './AuthProvider';

export function RedirectIfAuthenticated({ children }: { children: ReactNode }) {
  const { me, loading } = useAuth();
  if (loading) return <p className="muted">Loading…</p>;
  if (me) return <Navigate to="/" replace />;
  return <>{children}</>;
}