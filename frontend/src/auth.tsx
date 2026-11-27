import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { api, loadSession, saveSession, setUnauthorizedHandler, type StoredSession } from './api';
import type { LoginResult } from './types';

interface AuthState {
  session: StoredSession | null;
  login: (loginId: string, password: string, admin?: boolean) => Promise<StoredSession>;
  loginStaff: (email: string, password: string) => Promise<StoredSession>;
  staffCan: (permission: string) => boolean;
  logout: () => Promise<void>;
  can: (permission: string) => boolean;
  notice: string | null;
  clearNotice: () => void;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<StoredSession | null>(() => loadSession());
  const [notice, setNotice] = useState<string | null>(null);
  const navigate = useNavigate();

  useEffect(() => {
    setUnauthorizedHandler((code) => {
      const role = loadSession()?.role;
      saveSession(null);
      setSession(null);
      setNotice(code === 'SESSION_EXPIRED' ? 'Your session expired after inactivity. Please log in again.' : 'Please log in again.');
      navigate(role === 'ADMIN' ? '/admin/login' : role === 'STAFF' ? '/staff/login' : '/login');
    });
  }, [navigate]);

  const login = useCallback(async (loginId: string, password: string, admin = false) => {
    const r = await api.post<LoginResult>(admin ? '/api/admin/auth/login' : '/api/auth/login', { loginId, password });
    const s: StoredSession = { token: r.token, role: r.role, name: r.name, neid: r.neid, permissions: r.permissions ?? [], expiresAt: r.expiresAt };
    saveSession(s);
    setSession(s);
    setNotice(null);
    return s;
  }, []);

  const loginStaff = useCallback(async (email: string, password: string) => {
    const r = await api.post<{ token: string; expiresAt: string; name: string; staffCode: string; staffStatus: string; permissions: string[] }>(
      '/api/staff/auth/login', { email, password });
    const s: StoredSession = { token: r.token, role: 'STAFF', name: r.name, staffCode: r.staffCode, staffStatus: r.staffStatus,
      permissions: r.permissions ?? [], expiresAt: r.expiresAt };
    saveSession(s);
    setSession(s);
    setNotice(null);
    return s;
  }, []);

  const logout = useCallback(async () => {
    try {
      await api.post('/api/auth/logout');
    } catch {
      /* session may already be gone */
    }
    saveSession(null);
    setSession(null);
  }, []);

  const value = useMemo<AuthState>(() => ({
    session, login, loginStaff, logout, notice, clearNotice: () => setNotice(null),
    staffCan: (p: string) => session?.role === 'STAFF' && session.permissions.includes('PERM_SA2_' + p),
    can: (p: string) => session?.role === 'ADMIN' && session.permissions.includes(p),
  }), [session, login, loginStaff, logout, notice]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth outside AuthProvider');
  return ctx;
}

const HOME: Record<string, string> = { ADMIN: '/admin', STAFF: '/staff', CANDIDATE: '/dashboard' };
const LOGIN: Record<string, string> = { ADMIN: '/admin/login', STAFF: '/staff/login', CANDIDATE: '/login' };

export function RequireRole({ role, children }: { role: 'CANDIDATE' | 'ADMIN' | 'STAFF'; children: ReactNode }) {
  const { session } = useAuth();
  const location = useLocation();
  if (!session) return <Navigate to={LOGIN[role]} state={{ from: location.pathname + location.search }} replace />;
  if (session.role !== role) return <Navigate to={HOME[session.role]} replace />;
  return <>{children}</>;
}
