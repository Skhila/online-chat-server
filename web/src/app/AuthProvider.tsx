import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { apiFetch, ApiError, onUnauthorized, type Me } from '../lib/api';

export type AuthState = {
  me: Me | null;
  loading: boolean;
  refresh(): Promise<void>;
  signOut(): Promise<void>;
  /** Clears local auth state without calling the server. */
  clearLocal(): void;
};

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [me, setMe] = useState<Me | null>(null);
  const [loading, setLoading] = useState(true);

  const refresh = useCallback(async () => {
    try {
      setMe(await apiFetch<Me>('/api/me'));
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) setMe(null);
      else throw e;
    } finally {
      setLoading(false);
    }
  }, []);

  const signOut = useCallback(async () => {
    try {
      await apiFetch('/api/auth/logout', { method: 'POST' });
    } finally {
      setMe(null);
    }
  }, []);

  useEffect(() => {
    refresh().catch(() => setLoading(false));
  }, [refresh]);

  const clearLocal = useCallback(() => setMe(null), []);

  // A 401 mid-session (revoked elsewhere, expired) drops local auth; RequireAuth then redirects to /sign-in.
  useEffect(() => onUnauthorized(clearLocal), [clearLocal]);

  const value = useMemo(() => ({ me, loading, refresh, signOut, clearLocal }), [me, loading, refresh, signOut, clearLocal]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used within AuthProvider');
  return ctx;
}